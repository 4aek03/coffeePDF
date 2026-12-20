// Список: корень или папка. Папки и файлы «полосками», сверху вниз. Только просмотр.
import { push } from '@zos/router'
import { px } from '@zos/utils'
import ui from '@zos/ui'
import { setInterval, clearInterval } from '@zos/timer'
import { setPageBrightTime, resetPageBrightTime, pauseDropWristScreenOff, setWakeUpRelaunch } from '@zos/display'
import { BasePage } from '@zeppos/zml/base-page'
import { loadEntries, loadFiles, children, countFiles, syncWithPhone, handleIncomingFile, pullPart, syncedAt, isComplete, z4Count, z4Missing } from './lib'
import { M_PULL, M_FILL, watchHash } from '../shared/proto'
import { Widgets, header, strip, note, formatSize, C, H, W } from './ui'

function filesWord(n) {
  const a = n % 10
  const b = n % 100
  if (a === 1 && b !== 11) return n + ' файл'
  if (a >= 2 && a <= 4 && (b < 12 || b > 14)) return n + ' файла'
  return n + ' файлов'
}

function timeText(ms) {
  if (!ms) return ''
  const d = new Date(ms)
  const p = (x) => (x < 10 ? '0' + x : '' + x)
  return p(d.getHours()) + ':' + p(d.getMinutes())
}

Page(
  BasePage({
    state: { status: '', waiting: 0 },
    onInit(params) {
      let folder = null
      try {
        folder = JSON.parse(params || '{}').folder || null
      } catch (e) {
        folder = null
      }
      this.folder = folder
      this.ws = new Widgets()
      this.statusBar(false) // без системной полоски «coffeePDF 12:22» — весь экран под список
      if (!folder) {
        // Пока идёт передача, экран не гаснет: при погасшем экране часы закрывают приложение,
        // и передача обрывается. Если всё же погас — при включении экрана приложение откроется снова.
        try {
          setWakeUpRelaunch({ relaunch: true })
        } catch (e) {
          /* старая прошивка */
        }
        this.keepAwake(true)
        this.sync() // синхронизация при открытии приложения
        // и потом сама раз в 30 с, пока приложение открыто: не нужно выходить и заходить заново
        this.timer = setInterval(() => {
          if (!this.syncing && !this.state.waiting) this.sync()
        }, 30000)
      }
    },
    build() {
      this.render()
    },
    // Пока сверху открыт другой экран, список не рисуем: иначе синхронизация, закончившись,
    // рисует его поверх PDF (виджеты появляются на текущем экране).
    onPause() {
      this.away = true
    },
    onResume() {
      this.away = false
      this.statusBar(false)
      this.render()
    },
    open(url, params) {
      this.away = true
      push({ url, params: JSON.stringify(params) })
    },
    statusBar(visible) {
      try {
        if (ui.setStatusBarVisible) ui.setStatusBarVisible(visible)
        else if (typeof hmUI !== 'undefined') hmUI.setStatusBarVisible(visible)
      } catch (e) {
        /* старая прошивка */
      }
    },
    keepAwake(on) {
      try {
        if (on) {
          setPageBrightTime({ brightTime: 10 * 60 * 1000 })
          pauseDropWristScreenOff({ duration: 10 * 60 * 1000 })
        } else resetPageBrightTime()
      } catch (e) {
        /* необязательно */
      }
    },
    sync() {
      if (this.syncing) return
      this.syncing = true
      console.log('wp: sync start')
      this.state.status = 'Синхронизация…'
      this.render()
      syncWithPhone(this)
        .then(({ incoming }) => {
          console.log('wp: sync ok, incoming ' + incoming)
          this.state.waiting = incoming
          this.state.status = incoming ? 'Получаю: ' + filesWord(incoming) : 'Синхронизировано ' + timeText(Date.now())
          this.render()
          if (!incoming) this.fillZoom4()
        })
        .finally(() => {
          this.syncing = false
        })
        .catch((e) => {
          console.log('wp: sync failed ' + (e && e.message))
          const t = syncedAt()
          this.state.status = 'Телефон не на связи' + (t ? ' · синхр. ' + timeText(t) : '')
          this.render()
        })
    },
    /** Side service не смог передать файл целиком — забираем части кусками, по одной. */
    onCall(req) {
      if (!req || req.method !== M_PULL || !req.params) return
      const p = req.params
      const e = loadEntries().find((x) => x.id === p.id)
      const name = (e && e.name) || 'файл'
      this.pulls = (this.pulls || Promise.resolve()).then(() =>
        pullPart(this, p)
          .then((done) => {
            if (done) this.fileArrived()
            else {
              const f = loadFiles()[p.id]
              const got = f && f.parts ? Object.keys(f.parts).length - 1 : 0
              this.state.status = 'Получаю ' + name + (f && f.count ? ' · ' + Math.floor((got * 100) / f.count) + '%' : '')
              this.render()
            }
          })
          .catch((err) => {
            console.log('wp: pull failed ' + name + ' ' + (err && err.message))
            this.state.status = 'Не получен: ' + name
            this.render()
          }),
      )
    },
    fileArrived() {
      if (this.state.waiting > 0) this.state.waiting--
      this.state.status = this.state.waiting ? 'Получаю: ' + filesWord(this.state.waiting) : 'Синхронизировано ' + timeText(Date.now())
      this.render()
      if (!this.state.waiting) this.fillZoom4()
    },
    /**
     * Когда основное получено, просим телефон дослать в фоне плитки ×4 всех PDF,
     * которых ещё нет на часах: тогда ×4 работает и без телефона.
     */
    fillZoom4() {
      const files = loadFiles()
      for (const id in files) {
        const f = files[id]
        if (f.kind !== 'pdf' || !isComplete(f) || !f.info) continue // ×4 загружается для всех PDF
        const missing = z4Missing(id, f)
        for (let i = 0; i < missing.length; i += 150) {
          try {
            this.request({ method: M_FILL, params: { id, hash: f.hash, parts: missing.slice(i, i + 150) } }, { timeout: 10000 }).catch(() => {})
          } catch (e) {
            /* нет связи */
          }
        }
      }
    },
    onReceivedFile(file) {
      handleIncomingFile(file, (p) => {
        if (!/_z\d/.test(p.part)) return this.fileArrived()
        // плитки ×4 приходят в фоне и не считаются файлами; проценты в списке обновляем не чаще раза в 3 с
        const now = Date.now()
        if (!this.z4Drawn || now - this.z4Drawn > 3000) {
          this.z4Drawn = now
          this.render()
        }
      })
    },
    render() {
      if (!this.ws || this.away) return
      this.ws.clear()
      const entries = loadEntries()
      const files = loadFiles()
      const here = children(entries, this.folder)
      const me = this.folder ? entries.find((e) => e.id === this.folder) : null
      let y = header(this.ws, me ? me.name : 'coffeePDF', this.folder ? filesWord(countFiles(entries, this.folder)) : this.state.status)
      if (!this.folder) {
        // ⟳ в углу — синхронизировать сейчас (то же, что выйти и зайти заново)
        this.ws.add(ui.widget.BUTTON, {
          x: W - px(76), y: px(8), w: px(68), h: px(68), radius: px(34),
          text: '⟳', text_size: px(34), color: C.text, normal_color: C.strip, press_color: C.stripPress,
          click_func: () => this.sync(),
        })
      }

      if (!here.length) {
        y = note(this.ws, y + px(40), this.folder ? 'Папка пуста' : 'Здесь пока ничего нет.\nДобавьте файлы в coffeePDF на телефоне и нажмите ⟳', px(140), C.text)
      }
      for (const e of here) {
        if (e.isFolder) {
          y = strip(this.ws, y, {
            icon: '▣', iconColor: C.folder, title: e.name, sub: filesWord(countFiles(entries, e.id)),
            onClick: () => this.open('page/index', { folder: e.id }),
          })
        } else {
          const have = files[e.id]
          const ready = isComplete(have)
          const fresh = ready && have.hash === watchHash(e)
          const pdf = e.type === 'PDF'
          let sub = (e.type || '') + ' · '
          if (pdf && ready && have.info) {
            sub += have.info.pages.length + ' стр.'
            const z4 = z4Count(e.id, have)
            if (z4.total) sub += z4.got >= z4.total ? ' · ×4' : ' · ×4 ' + Math.floor((z4.got * 100) / z4.total) + '%'
          }
          else sub += formatSize(e.size || 0)
          if (!fresh) sub += ready ? ' · обновляется…' : ' · загружается…'
          y = strip(this.ws, y, {
            icon: pdf ? 'P' : e.type === 'MD' ? 'M' : 'T',
            title: e.name,
            sub,
            onClick: ready ? () => this.open(pdf ? 'page/pdf' : 'page/reader', { id: e.id }) : null,
          })
        }
      }
      // запас внизу, чтобы последнюю полоску можно было прокрутить к центру экрана
      note(this.ws, Math.max(y, H - px(20)), '', px(60))
    },
    onDestroy() {
      if (!this.folder) this.keepAwake(false)
      if (this.timer) clearInterval(this.timer)
      if (this.ws) this.ws.clear()
    },
  }),
)
