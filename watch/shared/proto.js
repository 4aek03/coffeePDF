// Договорённости между часами, side service (внутри Zepp на телефоне) и Android-приложением coffeePDF.

export const SOURCE = 'watchpdf'

// Android-приложение coffeePDF поднимает на телефоне маленький HTTP-сервер.
// GET /manifest        -> { version, createdAt, entries: [{ id, parentId, name, isFolder, type, size, hash }] }
// GET /file/<id>       -> содержимое файла как есть (TXT, MD)
// GET /pages/<id>      -> PDF: { screenW, zoom, tileH, pages: [{ w, h, cols, rows }] }
// GET /img/<id>/<name> -> картинка страницы (PNG): p<N>_fit (во всю ширину) или p<N>_t<R>_<C> (плитка увеличения)
// POST /status         <- { have: { id: hash }, at } — что уже лежит на часах (для статусов на телефоне)
export const PHONE_URL = 'http://127.0.0.1:8765'

// Версия картинок страниц: поменялась — часы заново получат все PDF.
export const RENDER = 'img11'

/** Под каким «хэшем» файл хранится на часах: для PDF к хэшу добавляется версия картинок. */
export function watchHash(e) {
  return e.type === 'PDF' ? e.hash + '#' + RENDER : e.hash
}
export function phoneHash(h) {
  return String(h || '').split('#')[0]
}

/** Части файла на часах: у текста одна — text; у PDF — info (раскладка) и картинки страниц. */
/** Все плитки ×4 документа (они не входят в обязательные части и досылаются в фоне). */
export function zoom4Parts(info) {
  const out = []
  ;(info.pages || []).forEach((p, i) => {
    for (let r = 0; r < (p.rows4 || 0); r++) for (let c = 0; c < (p.cols4 || 0); c++) out.push('p' + i + '_z' + r + '_' + c)
  })
  return out
}

export function pdfParts(info) {
  const out = []
  ;(info.pages || []).forEach((p, i) => {
    out.push('p' + i + '_fit')
    for (let r = 0; r < p.rows; r++) for (let c = 0; c < p.cols; c++) out.push('p' + i + '_t' + r + '_' + c)
  })
  return out
}

// Сообщения часы -> side service
export const M_LOG = 'wp.log' // часы -> side service: { msg } — строка в logcat телефона (отладка)
export const M_TILE = 'wp.tile' // часы -> side service: { id, hash, part } — прислать плитку ×4 (по запросу)
export const M_FILL = 'wp.fill' // часы -> side service: { id, hash, parts } — дослать плитки ×4 в фоне (чтобы ×4 работал без телефона)
export const M_SYNC = 'wp.sync' // params: { have: { id: hash } } -> { entries, deletes: [id], incoming: [id] }
// Запасной путь, если передача файлом (TransferFile) не работает — так в симуляторе:
export const M_PULL = 'wp.pull' // side service -> часы: { id, hash, part, kind, size } — «забери часть кусками»
export const M_CHUNK = 'wp.chunk' // часы -> side service: { key, from } -> { b64, next, total }

/** Где side service держит часть перед отправкой. */
export function sidePath(id, part, ext) {
  return 'data://download/wp_' + id + '_' + part + (ext || '')
}
