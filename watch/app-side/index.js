// Side service: работает внутри приложения Zepp на телефоне.
// Берёт список и файлы у Android-приложения coffeePDF (локальный HTTP-сервер на телефоне),
// сравнивает со списком часов и отправляет недостающее по Bluetooth:
//  - TXT/MD — текстом (UTF-8);
//  - PDF — картинками страниц, которые нарисовал телефон: обзор во всю ширину и плитки увеличения.
//    Картинки — обычный PNG: часы показывают его из своей папки данных (data://), переводить
//    ничего не нужно (встроенный image.convert в Zepp всё равно не отвечает).
import { BaseSideService } from '@zeppos/zml/base-side'
import { packBundle } from '../shared/bundle'
import { decodeTextFile, markdownToText, normalizeText, utf8Encode } from '../shared/text'
import { fromBase64, toBase64 } from '../shared/b64'
import { SOURCE, PHONE_URL, M_LOG, M_TILE, M_FILL, M_SYNC, M_PULL, M_CHUNK, sidePath, watchHash, phoneHash, pdfParts } from '../shared/proto'

const BUNDLE = 12 // картинок в одной передаче
const BUNDLE_BYTES = 120 * 1024 // и не больше стольких байт: пачку часы читают целиком в память

const CHUNK_BYTES = 2400 // байт на кусок в запасном пути (в base64 это ~3,2 КБ)

function toBytes(data) {
  if (data instanceof Uint8Array) return data
  if (data instanceof ArrayBuffer) return new Uint8Array(data)
  if (data && data.buffer instanceof ArrayBuffer) return new Uint8Array(data.buffer, data.byteOffset || 0, data.byteLength)
  throw new Error('не удалось прочитать файл')
}

function parseBody(body) {
  if (typeof body === 'string') return JSON.parse(body)
  return body
}

// Отладка на настоящем телефоне: всё, что пишет side service, уходит ещё и в logcat телефона
// (POST /log -> тег coffeePDF-side), иначе этих сообщений нигде не видно.
const origLog = console.log
console.log = function (...a) {
  try {
    origLog.apply(console, a)
  } catch (e) {
    /* нет консоли */
  }
}

AppSideService(
  BaseSideService({
    onInit() {
      const self = this
      console.log = function (...a) {
        const msg = a.map((x) => (typeof x === 'string' ? x : JSON.stringify(x))).join(' ')
        try {
          origLog.call(console, msg)
        } catch (e) {
          /* нет консоли */
        }
        self.fetch({ url: PHONE_URL + '/log', method: 'POST', headers: { 'Content-Type': 'text/plain' }, body: msg }).catch(() => {})
      }
      console.log('wp side: запущен')
      this.queue = []
      this.sending = false
      this.noTransfer = false // передача файлом не работает (симулятор) — сразу запасной путь
      this.pullable = {} // key -> { bytes, id, part }: части, которые часы заберут кусками
      this.pullWaiters = {} // key -> resolve: ждём, пока часы заберут часть
    },

    onRequest(req, res) {
      if (req && req.method === M_CHUNK) return this.answerChunk(req.params || {}, res)
      if (req && req.method === M_FILL) {
        this.addFill(req.params || {})
        return res(null, { ok: true })
      }
      if (req && req.method === M_TILE) {
        this.sendTile(req.params || {})
        return res(null, { ok: true })
      }
      if (req && req.method === M_LOG) {
        console.log('wp watch: ' + ((req.params && req.params.msg) || ''))
        return res(null, { ok: true })
      }
      if (!req || req.method !== M_SYNC) return // чужие методы оставляем плагинам ZML
      this.handleSync((req.params && req.params.have) || {})
        .then((r) => res(null, r))
        .catch((e) => {
          console.log('wp side: sync error ' + ((e && e.message) || e))
          res(null, { error: (e && e.message) || String(e) })
        })
    },

    async handleSync(have) {
      const r = await this.fetch({ url: PHONE_URL + '/manifest', method: 'GET', timeout: 10000 })
      if (!r || r.status < 200 || r.status >= 300) throw new Error('coffeePDF на телефоне не отвечает')
      const manifest = parseBody(r.body) || {}
      const entries = (manifest.entries || []).map((e) => ({
        id: e.id, parentId: e.parentId || null, name: e.name, isFolder: !!e.isFolder,
        type: e.type || null, size: e.size || 0, hash: e.hash || null,
      }))
      const files = entries.filter((e) => !e.isFolder)
      const ids = new Set(files.map((e) => e.id))
      const deletes = Object.keys(have).filter((id) => !ids.has(id))
      const incoming = files.filter((e) => have[e.id] !== watchHash(e))
      this.queue = incoming.slice()
      if (this.isSim === undefined && incoming.length) await this.probeSim()
      setTimeout(() => this.sendNext(), 300)
      this.lastHave = {}
      for (const id in have) if (ids.has(id)) this.lastHave[id] = have[id]
      this.report()
      return { entries, deletes, incoming: incoming.map((e) => e.id) }
    },

    /** Симулятор не умеет download и передачу файлом: узнаём заранее, чтобы сразу выбрать запасной путь. */
    async probeSim() {
      this.isSim = false
      try {
        await new Promise((resolve, reject) => {
          const task = this.download(PHONE_URL + '/', { filePath: 'wp_probe', timeout: 10000 })
          task.onSuccess = () => resolve()
          task.onFail = (r) => reject(new Error((r && r.message) || 'download failed'))
        })
        this.removeQuiet('wp_probe')
      } catch (err) {
        if (/simulator/i.test(String((err && err.message) || err))) {
          this.isSim = true
          this.noDownload = true
          this.noTransfer = true
        }
      }
      console.log('wp side: ' + (this.isSim ? 'симулятор' : 'телефон') + ', передача ' + (this.noTransfer ? 'кусками' : 'файлами'))
    },

    /** Сообщает телефону, что сейчас на часах: так coffeePDF покажет «на часах». */
    report() {
      const now = {}
      for (const id in this.lastHave || {}) now[id] = phoneHash(this.lastHave[id])
      this.fetch({
        url: PHONE_URL + '/status', method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ have: now, at: Date.now() }),
      }).catch(() => {})
    },

    async sendNext() {
      if (this.sending) return
      const e = this.queue.shift()
      if (!e) return
      this.sending = true
      try {
        if (e.type === 'PDF') await this.sendPdf(e)
        else await this.sendText(e)
        this.lastHave = Object.assign({}, this.lastHave, { [e.id]: watchHash(e) })
        this.report()
      } catch (err) {
        console.log('wp side: не отправлен ' + e.name + ': ' + ((err && err.message) || err))
      } finally {
        this.sending = false
        setTimeout(() => this.sendNext(), 200)
      }
    },

    async sendText(e) {
      const bytes = await this.getBytes('/file/' + e.id, '/file64/' + e.id, sidePath(e.id, 'src'))
      let text = decodeTextFile(bytes)
      if (e.type === 'MD') text = markdownToText(text)
      text = normalizeText(text)
      if (!text.trim()) text = '(Файл пустой.)'
      await this.sendPart(e, 'text', utf8Encode(text), '.txt')
    },

    async sendPdf(e) {
      const r = await this.fetch({ url: PHONE_URL + '/pages/' + e.id, method: 'GET', timeout: 180000 })
      if (!r || r.status < 200 || r.status >= 300) throw new Error('телефон не нарисовал страницы: HTTP ' + (r && r.status))
      const info = parseBody(r.body)
      const parts = pdfParts(info)
      console.log('wp side: ' + e.name + ': страниц ' + info.pages.length + ', картинок ' + parts.length)
      // Сначала раскладка: часы узнают, сколько частей ждать.
      await this.sendPart(e, 'info', utf8Encode(JSON.stringify(info)), '.json', { count: parts.length })
      await this.sendBundled(e, parts, { count: parts.length })
    },

    /**
     * Картинки пачками: у каждой передачи по Bluetooth постоянная задержка около секунды,
     * поэтому много маленьких файлов по одному идут гораздо дольше, чем те же байты одним файлом.
     * Пачка — до BUNDLE_BYTES или BUNDLE штук; часы раскладывают её по файлам сами.
     */
    async sendBundled(e, names, extra) {
      let batch = [], imgs = [], size = 0
      const flush = async () => {
        if (!batch.length) return
        if (batch.length === 1) await this.sendPart(e, batch[0], imgs[0], '.png', extra)
        else {
          const pack = packBundle(batch, imgs)
          const name = 'zb' + (this.bundleN = (this.bundleN || 0) + 1)
          await this.sendPart(e, name, pack, '.bin', Object.assign({}, extra, { bundle: 1 }))
        }
        console.log('wp side: ' + e.name + ': отправлено ' + batch.length + ' шт. (' + size + ' байт)')
        batch = []
        imgs = []
        size = 0
      }
      for (const name of names) {
        let img
        try {
          img = await this.getBytes('/img/' + e.id + '/' + name + '.png', '/img64/' + e.id + '/' + name, sidePath(e.id, name, '.png'))
        } catch (err) {
          throw new Error(name + ' (картинка): ' + ((err && err.message) || err))
        }
        if (batch.length && (size + img.length > BUNDLE_BYTES || batch.length >= BUNDLE)) await flush()
        batch.push(name)
        imgs.push(img)
        size += img.length
      }
      await flush()
    },

    /**
     * Плитки ×4. Часы сообщают, где сейчас окно (страница, строка, столбец) и какие плитки у них уже есть.
     * Отсюда по одной шлём недостающие: сначала ту, на которой окно, потом соседние по удалённости.
     * Новое положение сразу меняет очередь — то, что нужно сейчас, не ждёт старые запросы.
     */
    sendTile(p) {
      if (!p.id || typeof p.r !== 'number' || typeof p.c !== 'number') return
      const key = p.id + '#' + p.hash + '#' + p.page
      if (!this.z4 || this.z4.key !== key) this.z4 = { key, sent: {} }
      Object.assign(this.z4, { id: p.id, hash: p.hash, page: p.page, r: p.r, c: p.c, rows: p.rows, cols: p.cols })
      for (const k of p.have || []) this.z4.sent[k] = true
      if (!this.z4Busy) this.pumpTiles()
    },
    /** Фоновая досылка ×4: в очередь после плиток вокруг текущего окна. */
    addFill(p) {
      if (!p.id || !Array.isArray(p.parts)) return
      this.fill = this.fill || []
      this.fillSeen = this.fillSeen || {}
      let added = 0
      for (const part of p.parts) {
        const key = p.id + '/' + part
        if (this.fillSeen[key] || !/^p\d+_z\d+_\d+$/.test(part)) continue
        this.fillSeen[key] = true
        this.fill.push({ id: p.id, hash: p.hash, part, n: this.fillN = (this.fillN || 0) + 1 })
        added++
      }
      if (added) console.log('wp side: ×4 в фоне: +' + added + ', в очереди ' + this.fill.length)
      if (!this.z4Busy) this.pumpTiles()
    },
    /** Следующая плитка: сначала вокруг окна ×4, потом фоновая очередь. */
    nextJob() {
      // По кругу между документами: по плитке от каждого, а не один файл до конца, потом другой.
      while (this.fill && this.fill.length) {
        const ids = []
        for (const j of this.fill) if (ids.indexOf(j.id) < 0) ids.push(j.id)
        const pos = ids.indexOf(this.fillLast)
        const nextId = ids[(pos + 1) % ids.length]
        const k = this.fill.findIndex((j) => j.id === nextId)
        const j = this.fill.splice(k, 1)[0]
        this.fillLast = j.id
        return j
      }
      return null
    },
    nextTile() {
      const z = this.z4
      if (!z) return null
      let best = null
      let bestD = 1e9
      const R = 3 // дальше трёх шагов от окна не шлём: столько точно успеешь пролистать
      for (let r = Math.max(0, z.r - R); r <= Math.min(z.rows - 1, z.r + R); r++)
        for (let c = Math.max(0, z.c - R); c <= Math.min(z.cols - 1, z.c + R); c++) {
          const part = 'p' + z.page + '_z' + r + '_' + c
          if (z.sent[part]) continue
          const d = Math.max(Math.abs(r - z.r), Math.abs(c - z.c)) * 10 + Math.abs(r - z.r) + Math.abs(c - z.c)
          if (d < bestD) {
            bestD = d
            best = part
          }
        }
      return best
    },
    async pumpTiles() {
      this.z4Busy = true
      try {
        for (;;) {
          const job = this.nextJob()
          if (!job) break
          const jobs = [job]
          for (let i = 0; i < this.fill.length && jobs.length < BUNDLE * 2; ) {
            if (this.fill[i].id === job.id) jobs.push(this.fill.splice(i, 1)[0])
            else i++
          }
          try {
            await this.sendBundled({ id: job.id, type: 'PDF', name: '×4' }, jobs.map((j) => j.part), { hash: job.hash })
            this.tileFails = 0
          } catch (err) {
            console.log('wp side: ×4 не отправлен: ' + ((err && err.message) || err))
            // не теряем: в конец очереди и пауза; после 5 сбоев подряд ждём, пока часы снова попросят
            for (const j of jobs) this.fill.push(j)
            this.tileFails = (this.tileFails || 0) + 1
            if (this.tileFails >= 5) {
              this.tileFails = 0
              this.fillSeen = {}
              this.fill = []
              break
            }
            await new Promise((ok) => setTimeout(ok, 3000))
          }
        }
      } finally {
        this.z4Busy = false
      }
    },

    async removeQuiet(path) {
      try {
        await fs.removeFile(path)
      } catch (x) {
        /* нет файла */
      }
    },

    /** Байты с телефона: обычно через download, а где его нет (симулятор) — base64 через fetch. */
    async getBytes(url, url64, tmp) {
      if (!this.noDownload) {
        try {
          const path = await new Promise((resolve, reject) => {
            const task = this.download(PHONE_URL + url, { filePath: tmp, timeout: 60000 })
            task.onSuccess = (r) => (r && r.statusCode >= 200 && r.statusCode < 300 ? resolve(r.filePath || r.tempFilePath) : reject(new Error('HTTP ' + (r && r.statusCode))))
            task.onFail = (r) => reject(new Error((r && r.message) || 'download failed'))
          })
          try {
            return toBytes(await fs.readFile(path))
          } finally {
            try {
              await fs.removeFile(path)
            } catch (x) {
              /* уже удалён */
            }
          }
        } catch (err) {
          console.log('wp side: download недоступен (' + ((err && err.message) || err) + '), дальше через fetch')
          this.noDownload = true
          if (/simulator/i.test(String((err && err.message) || err))) this.isSim = true
        }
      }
      const r = await this.fetch({ url: PHONE_URL + url64, method: 'GET', timeout: 60000 })
      if (!r || r.status < 200 || r.status >= 300) throw new Error('файл не получен: HTTP ' + (r && r.status))
      return fromBase64(r.body)
    },

    /** Одна часть файла на часы: файлом (TransferFile), а если не вышло — кусками через сообщения. */
    async sendPart(e, part, bytes, ext, extra) {
      const params = Object.assign({ source: SOURCE, id: e.id, hash: watchHash(e), part, kind: e.type === 'PDF' ? 'pdf' : 'text' }, extra || {})
      // Передача файлом. Сбой бывает разовым (часы перезапустили приложение, связь моргнула) —
      // повторяем. На запасной путь кусками уходим только в симуляторе, где передачи файлом нет вовсе.
      if (!this.noTransfer) {
        const path = sidePath(e.id, part, ext)
        let lastErr = null
        for (let attempt = 1; attempt <= 4; attempt++) {
          try {
            await fs.writeFile(path, bytes.buffer.slice(bytes.byteOffset, bytes.byteOffset + bytes.byteLength))
            await this.transfer(path, params)
            return
          } catch (err) {
            lastErr = err
            console.log('wp side: ' + part + ': попытка ' + attempt + ' не вышла (' + err.message + ')')
            if (this.isSim) break
            await new Promise((ok) => setTimeout(ok, 1500 * attempt))
          }
        }
        if (!this.isSim) throw lastErr
        console.log('wp side: симулятор — дальше кусками')
        this.noTransfer = true
      }
      await this.offerPull(params, bytes)
    },

    transfer(path, params) {
      return new Promise((resolve, reject) => {
        const task = this.sendFile(path, params)
        const onChange = (ev) => {
          const state = (ev && ev.data && ev.data.readyState) || task.readyState
          console.log('wp side: передача ' + params.part + ' → ' + state)
          if (state === 'transferred') done(null)
          else if (state === 'error' || state === 'canceled') done(new Error('передача: ' + state))
        }
        const done = (err) => {
          task.off && task.off('change', onChange)
          Promise.resolve().then(() => fs.removeFile(path)).catch(() => {})
          err ? reject(err) : resolve()
        }
        task.on('change', onChange)
      })
    },

    /** Запасной путь: предлагаем часам забрать часть кусками и ждём, пока заберут. */
    offerPull(params, bytes) {
      const key = params.id + '/' + params.part
      const entry = { bytes, touched: Date.now() }
      this.pullable[key] = entry
      return new Promise((resolve, reject) => {
        // Ждём, пока часы забирают куски; сдаёмся, только если они замолчали на минуту.
        const timer = setInterval(() => {
          if (Date.now() - entry.touched < 60000) return
          clearInterval(timer)
          delete this.pullWaiters[key]
          delete this.pullable[key]
          reject(new Error('часы не забрали ' + key))
        }, 5000)
        this.pullWaiters[key] = () => {
          clearInterval(timer)
          resolve()
        }
        this.call({ method: M_PULL, params: Object.assign({ key, size: bytes.length }, params) })
      })
    },

    answerChunk({ key, from }, res) {
      const p = this.pullable[key]
      if (!p) return res(null, { error: 'нет такой части' })
      p.touched = Date.now()
      const start = from || 0
      const next = Math.min(p.bytes.length, start + CHUNK_BYTES)
      res(null, { b64: toBase64(p.bytes.subarray(start, next)), next, total: p.bytes.length })
      if (next >= p.bytes.length) {
        delete this.pullable[key]
        const w = this.pullWaiters[key]
        delete this.pullWaiters[key]
        w && w()
      }
    },
  }),
)
