// Проверка side service без часов и без Zepp: запускает app-side/index.js в Node с заглушками
// Zepp API и прогоняет синхронизацию против настоящего Android-приложения coffeePDF
// (на эмуляторе: adb forward tcp:8765 tcp:8765). «Часы» — папка во временном каталоге.
//   node tools/side-harness.mjs            — синхронизация
//   node tools/side-harness.mjs --twice    — синхронизация, затем повторная (должна быть пустой)
import { mkdtempSync, readFileSync, writeFileSync, rmSync, existsSync, mkdirSync, copyFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join, dirname } from 'node:path'
import { fileURLToPath, pathToFileURL } from 'node:url'

const root = join(dirname(fileURLToPath(import.meta.url)), '..')
const work = mkdtempSync(join(tmpdir(), 'wp-side-'))
const phoneDir = join(work, 'phone')
const watchDir = join(work, 'watch')
mkdirSync(join(phoneDir, 'download'), { recursive: true })
mkdirSync(watchDir)
const real = (p) => join(phoneDir, p.replace(/^data:\/\//, ''))

// --- копия side service с заглушкой ZML ---
const stub = join(work, 'base-side.mjs')
writeFileSync(stub, 'export const BaseSideService = (o) => o\n')
const side = join(work, 'side')
mkdirSync(join(side, 'app-side'), { recursive: true })
mkdirSync(join(side, 'shared'), { recursive: true })
for (const f of ['app-side/pdf-text.js', 'shared/text.js', 'shared/proto.js']) copyFileSync(join(root, f), join(side, f))
writeFileSync(
  join(side, 'app-side/index.js'),
  readFileSync(join(root, 'app-side/index.js'), 'utf8').replace("'@zeppos/zml/base-side'", JSON.stringify(pathToFileURL(stub).href)),
)
// pako для pdf-text.js
mkdirSync(join(side, 'node_modules'), { recursive: true })
const pakoSrc = join(root, 'node_modules/pako')
if (existsSync(pakoSrc)) {
  const { cpSync } = await import('node:fs')
  cpSync(pakoSrc, join(side, 'node_modules/pako'), { recursive: true })
}
for (const f of ['app-side/index.js', 'app-side/pdf-text.js', 'shared/text.js', 'shared/proto.js']) {
  const p = join(side, f)
  writeFileSync(p.replace(/\.js$/, '.mjs'), readFileSync(p, 'utf8').replace(/from '(\.\.?\/[^']+)'/g, "from '$1.mjs'"))
}

globalThis.fs = {
  readFile: async (p) => readFileSync(real(p)),
  writeFile: async (p, buf) => writeFileSync(real(p), Buffer.from(buf)),
  removeFile: async (p) => rmSync(real(p), { force: true }),
}
let svc
globalThis.AppSideService = (o) => (svc = o)
await import(pathToFileURL(join(side, 'app-side/index.mjs')).href)

const watchFiles = {} // id -> hash
const done = []
Object.assign(svc, {
  log: console.log,
  error: (...a) => console.error('  ОШИБКА', ...a),
  async fetch({ url, method = 'GET', headers, body, timeout }) {
    const r = await fetch(url, { method, headers, body })
    const text = await r.text()
    return { status: r.status, body: text }
  },
  download(url, { filePath }) {
    const task = {}
    fetch(url)
      .then(async (r) => {
        const out = 'data://download/' + filePath
        writeFileSync(real(out), Buffer.from(await r.arrayBuffer()))
        task.onSuccess && task.onSuccess({ statusCode: r.status, filePath: out })
      })
      .catch((e) => task.onFail && task.onFail(e))
    return task
  },
  sendFile(path, params) {
    const handlers = []
    const task = { readyState: 'pending', on: (_, f) => handlers.push(f), off() {} }
    setTimeout(() => {
      const bytes = readFileSync(real(path))
      writeFileSync(join(watchDir, params.id + '.txt'), bytes)
      watchFiles[params.id] = params.hash
      done.push(params.name + ' (' + bytes.length + ' байт текста)')
      task.readyState = 'transferred'
      handlers.forEach((f) => f({ data: { readyState: 'transferred' } }))
    }, 20)
    return task
  },
})
svc.onInit()

async function syncOnce(label) {
  const reply = await new Promise((res) => svc.onRequest({ method: 'wp.sync', params: { have: { ...watchFiles } } }, (e, r) => res(r)))
  if (reply.error) throw new Error(reply.error)
  for (const id of reply.deletes) delete watchFiles[id]
  console.log(`${label}: в списке ${reply.entries.length}, удалить ${reply.deletes.length}, получить ${reply.incoming.length}`)
  const want = reply.incoming.length
  const t0 = Date.now()
  while (done.length < want && Date.now() - t0 < 60000) await new Promise((r) => setTimeout(r, 100))
  done.splice(0).forEach((d) => console.log('  получено:', d))
  await new Promise((r) => setTimeout(r, 500)) // дать уйти POST /status
}

await syncOnce('Синхронизация')
if (process.argv.includes('--twice')) await syncOnce('Повторно')
console.log('Папка «часов»:', watchDir)
