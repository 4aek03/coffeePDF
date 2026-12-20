// Прошивка Active 2 (Zepp OS 5) не разбирает поле класса с именем `set` (`class { set = new Set() }`):
// приложение падает при запуске с «SyntaxError: invalid property name». В @zeppos/zml 0.0.50 такое
// поле есть в модуле сообщений часов. Заменяем его на присваивание в конструкторе.
// Запускается автоматически после npm install (postinstall).
import { readFileSync, writeFileSync, readdirSync, statSync } from 'node:fs'
import { join, dirname } from 'node:path'
import { fileURLToPath } from 'node:url'

const dist = join(dirname(fileURLToPath(import.meta.url)), '..', 'node_modules', '@zeppos', 'zml', 'dist')
const FROM = '{set=/* @__PURE__ */ new Set;'
const TO = '{constructor(){this.set=new Set}'
let patched = 0
function walk(dir) {
  for (const name of readdirSync(dir)) {
    const p = join(dir, name)
    if (statSync(p).isDirectory()) walk(p)
    else if (p.endsWith('.js')) {
      const s = readFileSync(p, 'utf8')
      if (s.includes(FROM)) {
        writeFileSync(p, s.split(FROM).join(TO))
        patched++
      }
    }
  }
}
walk(dist)
console.log('patch-zml: исправлено файлов: ' + patched)
