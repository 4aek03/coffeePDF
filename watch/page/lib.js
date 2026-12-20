// Хранилище на часах и синхронизация с телефоном. Удалять что-либо с самих часов нельзя:
// всем управляет телефон, часы только повторяют присланный список.
import { LocalStorage } from '@zos/storage'
import { setTimeout } from '@zos/timer'
import { openSync, readSync, writeSync, closeSync, statSync, rmSync, mkdirSync, O_RDONLY, O_WRONLY, O_CREAT, O_TRUNC } from '@zos/fs'
import { SOURCE, M_SYNC, M_CHUNK, zoom4Parts } from '../shared/proto'
import { fromBase64 } from '../shared/b64'
import { utf8Decode } from '../shared/text'
import { readBundleHead } from '../shared/bundle'

const ENTRIES_KEY = 'wp.entries' // список с телефона: [{ id, parentId, name, isFolder, type, size, hash }]
// что реально лежит на часах: { [id]: { hash, kind: 'text'|'pdf', parts: { имя: путь }, count, info, pos, page } }
// у текста одна часть text; у PDF — info (раскладка страниц) и count картинок
const FILES_KEY = 'wp.files'
const SYNC_KEY = 'wp.syncedAt'
const store = new LocalStorage()

function readJson(key, def) {
  try {
    const v = JSON.parse(store.getItem(key, '') || '')
    return v == null ? def : v
  } catch (e) {
    return def
  }
}

export const loadEntries = () => readJson(ENTRIES_KEY, [])
export const loadFiles = () => readJson(FILES_KEY, {})
export const syncedAt = () => readJson(SYNC_KEY, 0)
const saveFiles = (f) => store.setItem(FILES_KEY, JSON.stringify(f))

// Плитки ×4 учитываются отдельно от списка файлов: их сотни, и если писать каждую в общий список,
// он разрастается и часы падают с нехваткой памяти JS. Здесь на документ одна короткая строка
// из 0 и 1 (по плитке в порядке zoom4Parts), а путь к плитке вычисляется из её имени.
// wp.z4.<id> = { hash, dir: 'data://download/', got: '0101…', alt: { плитка: путь } }
const Z4_KEY = 'wp.z4.'
const z4Re = /^p(\d+)_z(\d+)_(\d+)$/
export const isZ4 = (part) => z4Re.test(part || '')
function z4Name(id, part) {
  return 'wp_' + id + '_' + part + '.png'
}
function z4Index(info, part) {
  const m = z4Re.exec(part)
  if (!m || !info || !info.pages) return -1
  const page = +m[1], r = +m[2], c = +m[3]
  const pages = info.pages
  if (page >= pages.length) return -1
  const p = pages[page]
  if (r >= (p.rows4 || 0) || c >= (p.cols4 || 0)) return -1
  let off = 0
  for (let i = 0; i < page; i++) off += (pages[i].rows4 || 0) * (pages[i].cols4 || 0)
  return off + r * p.cols4 + c
}
export function loadZ4(id, f) {
  const z = readJson(Z4_KEY + id, null)
  return z && f && z.hash === f.hash ? z : null
}
/** Путь к плитке ×4, если она уже на часах. */
export function z4Path(id, f, part, z) {
  z = z || loadZ4(id, f)
  if (!z) return null
  const i = z4Index(f.info, part)
  if (i < 0 || z.got.charAt(i) !== '1') return null
  return (z.alt && z.alt[part]) || z.dir + z4Name(id, part)
}
/** Сколько плиток ×4 уже есть и сколько всего. */
export function z4Count(id, f) {
  const total = f && f.info ? zoom4Parts(f.info).length : 0
  const z = loadZ4(id, f)
  let got = 0
  if (z) for (let i = 0; i < z.got.length; i++) if (z.got.charAt(i) === '1') got++
  return { got, total }
}
/** Недостающие плитки ×4 документа. */
export function z4Missing(id, f) {
  const z = loadZ4(id, f)
  return zoom4Parts(f.info).filter((k, i) => !z || z.got.charAt(i) !== '1')
}
function storeZ4(p, path) {
  const f = loadFiles()[p.id]
  if (!f || f.hash !== p.hash || !f.info) {
    removeQuiet(path) // документ поменялся или удалён — плитка не нужна
    return false
  }
  const total = zoom4Parts(f.info).length
  const i = z4Index(f.info, p.part)
  if (i < 0) return false
  let z = loadZ4(p.id, f)
  const slash = String(path).lastIndexOf('/')
  if (!z) z = { hash: f.hash, dir: String(path).slice(0, slash + 1), got: '', alt: {} }
  while (z.got.length < total) z.got += '0'
  z.got = z.got.slice(0, i) + '1' + z.got.slice(i + 1)
  if (path !== z.dir + z4Name(p.id, p.part)) z.alt[p.part] = path
  store.setItem(Z4_KEY + p.id, JSON.stringify(z))
  return true
}
/** Раскладывает пачку картинок по отдельным файлам. Возвращает записанные части: [{ part, complete }]. */
function unpackBundle(p, path) {
  const done = []
  try {
    const size = fileSize(path)
    const bytes = size > 0 ? readBytes(path, 0, size) : null
    if (!bytes) return done
    try {
      mkdirSync({ path: 'download' })
    } catch (e) {
      /* уже есть */
    }
    for (const t of readBundleHead(bytes)) {
      if (!/^p\d+_(fit|[tz]\d+_\d+)$/.test(t.name)) continue
      const rel = 'download/' + z4Name(p.id, t.name)
      const fd = openSync({ path: rel, flag: O_WRONLY | O_CREAT | O_TRUNC })
      if (fd === undefined || fd < 0) continue
      writeSync({ fd, buffer: bytes.buffer.slice(bytes.byteOffset + t.start, bytes.byteOffset + t.start + t.length) })
      closeSync({ fd })
      const q = Object.assign({}, p, { part: t.name, bundle: 0 })
      if (isZ4(t.name)) {
        if (storeZ4(q, 'data://' + rel)) done.push({ part: t.name, complete: false })
      } else done.push({ part: t.name, complete: storePart(q, 'data://' + rel) })
    }
  } catch (e) {
    /* пачка битая — плитки попросим ещё раз при следующей докачке */
  } finally {
    removeQuiet(path)
  }
  return done
}

/** ×4 выключили на телефоне — убираем плитки с часов, чтобы не занимали место. */
export function dropZ4(id) {
  removeZ4(id)
}

function removeZ4(id) {
  if (!id) return
  const z = readJson(Z4_KEY + id, null)
  if (z && z.got) {
    const f = loadFiles()[id]
    const names = f && f.info ? zoom4Parts(f.info) : []
    for (let i = 0; i < names.length; i++) if (z.got.charAt(i) === '1') removeQuiet((z.alt && z.alt[names[i]]) || z.dir + z4Name(id, names[i]))
  }
  try {
    store.removeItem(Z4_KEY + id)
  } catch (e) {
    /* нет записи */
  }
}

export function setPos(id, pos) {
  const f = loadFiles()
  if (f[id]) {
    f[id].pos = pos
    saveFiles(f)
  }
}

export function setPage(id, page) {
  const f = loadFiles()
  if (f[id]) {
    f[id].page = page
    saveFiles(f)
  }
}

/** Содержимое папки: сначала папки, потом файлы, по алфавиту (как на телефоне). */
export function children(entries, parentId) {
  const list = entries.filter((e) => (e.parentId || null) === (parentId || null))
  list.sort((a, b) => {
    if (a.isFolder !== b.isFolder) return a.isFolder ? -1 : 1
    const x = a.name.toLowerCase()
    const y = b.name.toLowerCase()
    return x < y ? -1 : x > y ? 1 : 0
  })
  return list
}

export function countFiles(entries, folderId) {
  let n = 0
  for (const e of entries) {
    if ((e.parentId || null) !== folderId) continue
    n += e.isFolder ? countFiles(entries, e.id) : 1
  }
  return n
}

function altPath(p) {
  return p.indexOf('data://') === 0 ? p.slice(7) : 'data://' + p
}

function removeQuiet(path) {
  if (!path) return
  for (const p of [path, altPath(path)]) {
    try {
      if (rmSync({ path: p }) === 0) return
    } catch (e) {
      /* пробуем другой вид пути */
    }
  }
}

export function fileSize(path) {
  for (const p of [path, altPath(path)]) {
    try {
      const st = statSync({ path: p })
      if (st) return st.size
    } catch (e) {
      /* нет файла */
    }
  }
  return -1
}

export function readBytes(path, position, length) {
  let fd = -1
  for (const p of [path, altPath(path)]) {
    try {
      fd = openSync({ path: p, flag: O_RDONLY })
    } catch (e) {
      fd = -1
    }
    if (fd !== undefined && fd >= 0) break
  }
  if (fd === undefined || fd < 0) return null
  const buf = new ArrayBuffer(length)
  const n = readSync({ fd, buffer: buf, options: { position, length } })
  closeSync({ fd })
  return new Uint8Array(buf, 0, Math.max(0, n || 0))
}

/** Файл получен целиком и его можно открыть. */
export function isComplete(f) {
  if (!f || !f.parts) return false
  if (f.kind === 'pdf') return !!f.info && f.count > 0 && Object.keys(f.parts).length - 1 >= f.count
  return !!f.parts.text
}

/** Путь части файла (для текста — сам текст). */
export function partPath(f, part) {
  return f && f.parts ? f.parts[part] : null
}

function removeRecord(f, id) {
  removeZ4(id)
  if (f && f.path) removeQuiet(f.path) // файл из старой версии (один путь)
  if (!f || !f.parts) return
  for (const k in f.parts) removeQuiet(f.parts[k])
}

/**
 * Спрашивает у телефона актуальный список. Телефон отвечает списком, тем, что удалить, и тем,
 * что он сейчас пришлёт. `page` — страница ZML (есть this.request).
 */
export function syncWithPhone(page) {
  const files = loadFiles()
  const have = {}
  for (const id in files) if (isComplete(files[id])) have[id] = files[id].hash
  return page.request({ method: M_SYNC, params: { have } }, { timeout: 20000 }).then((r) => {
    if (!r || r.error) throw new Error((r && r.error) || 'нет ответа')
    const f = loadFiles()
    for (const id of r.deletes || []) {
      removeRecord(f[id], id)
      delete f[id]
    }
    saveFiles(f)
    store.setItem(ENTRIES_KEY, JSON.stringify(r.entries || []))
    store.setItem(SYNC_KEY, JSON.stringify(Date.now()))
    return { incoming: (r.incoming || []).length, deleted: (r.deletes || []).length }
  })
}

/** Записывает пришедшую часть. Возвращает true, когда файл собран целиком. */
function storePart(p, path) {
  const f = loadFiles()
  let rec = f[p.id]
  if (!rec || rec.hash !== p.hash || rec.kind !== p.kind) {
    removeRecord(rec, p.id)
    rec = { hash: p.hash, kind: p.kind, parts: {}, count: p.count || 0, pos: 0, page: 0 }
  }
  if (rec.parts[p.part] && rec.parts[p.part] !== path) removeQuiet(rec.parts[p.part])
  rec.parts[p.part] = path
  if (p.count) rec.count = p.count
  if (p.part === 'info') {
    try {
      const size = fileSize(path)
      rec.info = JSON.parse(utf8Decode(readBytes(path, 0, size) || new Uint8Array(0)))
    } catch (e) {
      rec.info = null
    }
  }
  f[p.id] = rec
  saveFiles(f)
  return isComplete(rec)
}

/** Вызывать из onReceivedFile каждой страницы. onDone(params) — когда файл собран целиком. */
export function handleIncomingFile(file, onDone) {
  const p = file && file.params
  if (!p || p.source !== SOURCE) return
  const finish = (state) => {
    if (state !== 'transferred' || file.__wpDone) return
    file.__wpDone = true
    const path = file.filePath || 'data://download/' + file.fileName
    if (p.bundle) {
      // для ×4 — о каждой плитке; для основных картинок — только когда файл собран целиком
      for (const d of unpackBundle(p, path)) if (isZ4(d.part) || d.complete) onDone && onDone(Object.assign({}, p, { part: d.part, bundle: 0 }))
    } else if (isZ4(p.part)) {
      if (storeZ4(p, path)) onDone && onDone(p)
    } else if (storePart(p, path)) onDone && onDone(p)
  }
  file.on('change', (event) => finish((event && event.data && event.data.readyState) || file.readyState))
  finish(file.readyState)
}

/**
 * Запасной путь: забирает часть у side service кусками через сообщения и пишет её на часы.
 * Медленнее передачи файлом, но работает и там, где она недоступна (симулятор).
 * Возвращает true, когда файл собран целиком.
 */
export function pullPart(page, p, onProgress) {
  const path = 'wp_' + p.id + '_' + p.part + (p.kind === 'pdf' && p.part !== 'info' ? '.png' : '')
  const fd = openSync({ path, flag: O_WRONLY | O_CREAT | O_TRUNC })
  if (fd === undefined || fd < 0) return Promise.reject(new Error('не открыть файл на часах'))
  let pos = 0
  let fails = 0
  const ask = (from) =>
    // Прямо через messaging приложения, а не page.request: page.request на этой прошивке
    // ломается примерно после сотни запросов с одной страницы (каждый занимает новое имя события).
    (page.messaging && page.messaging.request
      ? page.messaging.request({ method: M_CHUNK, params: { key: p.key, from } }, { timeout: 15000 })
      : page.request({ method: M_CHUNK, params: { key: p.key, from } }, { timeout: 15000 })
    ).catch((e) => {
      // Сообщения иногда теряются: повторяем тот же кусок, но не бесконечно.
      if (++fails > 5) throw e
      console.log('wp: повтор куска ' + from + ' (' + (e && e.message) + ')')
      return new Promise((ok) => setTimeout(ok, 500 * fails)).then(() => ask(from))
    })
  const step = (from) =>
    ask(from).then((r) => {
      fails = 0
      if (!r || r.error) throw new Error((r && r.error) || 'нет ответа')
      const bytes = fromBase64(r.b64 || '')
      if (bytes.length) {
        writeSync({ fd, buffer: bytes.buffer, options: { offset: bytes.byteOffset, length: bytes.length, position: pos } })
        pos += bytes.length
      }
      onProgress && onProgress(r.next, r.total)
      if (r.next < r.total) return step(r.next)
    })
  return step(0).then(
    () => {
      closeSync({ fd })
      return storePart(p, path)
    },
    (e) => {
      closeSync({ fd })
      removeQuiet(path)
      throw e
    },
  )
}
