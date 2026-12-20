// Читалка: текст прокручивается пальцем, внизу «‹ назад» и «дальше ›» к следующему куску. Помнит место.
import ui, { getTextLayout } from '@zos/ui'
import { px } from '@zos/utils'
import { scrollTo } from '@zos/page'
import { setPageBrightTime, resetPageBrightTime } from '@zos/display'
import { BasePage } from '@zeppos/zml/base-page'
import { loadEntries, loadFiles, setPos, readBytes, fileSize, handleIncomingFile, partPath } from './lib'
import { utf8Decode } from '../shared/text'
import { Widgets, W, MARGIN, C, note } from './ui'

const CHUNK = 2400 // байт на кусок (~1300 русских букв), дальше листается кнопкой
const FONT = px(28)

// end offset of a page that starts at `start`: whole UTF-8 chars, prefer a break at whitespace
function pageEnd(bytes, start, total) {
  let end = Math.min(bytes.length, CHUNK)
  if (start + end >= total) return end
  while (end > 0 && (bytes[end] & 0xc0) === 0x80) end-- // don't split a character
  const min = Math.floor(end * 0.75)
  for (let i = end - 1; i > min; i--) {
    if (bytes[i] === 10) return i + 1
  }
  for (let i = end - 1; i > min; i--) {
    if (bytes[i] === 32) return i + 1
  }
  return end
}

Page(
  BasePage({
    onInit(params) {
      let id = ''
      try {
        id = JSON.parse(params || '{}').id
      } catch (e) {
        id = ''
      }
      const e = loadEntries().find((x) => x.id === id)
      const f = loadFiles()[id]
      const path = partPath(f, 'text')
      this.entry = e && path ? { id, name: e.name, path, pos: f.pos || 0 } : null
      this.ws = new Widgets()
      this.history = []
      this.pos = (this.entry && this.entry.pos) || 0
      this.total = this.entry ? fileSize(this.entry.path) : -1
      try {
        setPageBrightTime({ brightTime: 60000 })
      } catch (e) {
        /* optional */
      }
    },
    build() {
      this.show()
    },
    onReceivedFile(file) {
      handleIncomingFile(file)
    },
    show() {
      this.ws.clear()
      if (!this.entry || this.total < 0) {
        note(this.ws, px(160), 'Файл ещё не на часах.\nОткройте coffeePDF на часах ещё раз, когда телефон рядом.', px(160), C.text)
        return
      }
      if (this.pos >= this.total) this.pos = 0
      const bytes = readBytes(this.entry.path, this.pos, CHUNK + 4) || new Uint8Array(0)
      const end = pageEnd(bytes, this.pos, this.total)
      this.next = this.pos + end
      const text = utf8Decode(bytes.subarray(0, end)) || ' '
      const textW = W - 2 * MARGIN
      const top = px(64)
      const layout = getTextLayout(text, { text_size: FONT, text_width: textW, wrapped: 1 })
      const textH = Math.max(layout.height + px(10), px(120))

      const pct = this.total ? Math.min(100, Math.round((this.next / this.total) * 100)) : 100
      this.ws.add(ui.widget.TEXT, {
        x: MARGIN,
        y: px(22),
        w: textW,
        h: px(40),
        text: this.entry.name + ' · ' + pct + '%',
        text_size: px(22),
        color: C.dim,
        align_h: ui.align.CENTER_H,
        text_style: ui.text_style.ELLIPSIS,
      })
      this.ws.add(ui.widget.TEXT, {
        x: MARGIN,
        y: top,
        w: textW,
        h: textH,
        text,
        text_size: FONT,
        color: C.text,
        text_style: ui.text_style.WRAP,
      })
      const by = top + textH + px(16)
      const bw = Math.floor((textW - px(16)) / 2)
      this.ws.add(ui.widget.BUTTON, {
        x: MARGIN,
        y: by,
        w: bw,
        h: px(80),
        text: '‹ назад',
        text_size: px(26),
        color: this.pos > 0 ? C.text : C.dim,
        normal_color: C.strip,
        press_color: C.stripPress,
        radius: px(20),
        click_func: () => this.prev(),
      })
      this.ws.add(ui.widget.BUTTON, {
        x: MARGIN + bw + px(16),
        y: by,
        w: bw,
        h: px(80),
        text: this.next < this.total ? 'дальше ›' : 'в начало',
        text_size: px(26),
        color: C.text,
        normal_color: 0x1f3a5f,
        press_color: C.stripPress,
        radius: px(20),
        click_func: () => this.forward(),
      })
      // запас, чтобы кнопки можно было прокрутить к центру экрана
      this.ws.add(ui.widget.FILL_RECT, { x: 0, y: by + px(80), w: W, h: px(100), color: C.bg })
      try {
        scrollTo({ y: 0 })
      } catch (e) {
        /* older firmware */
      }
      setPos(this.entry.id, this.pos)
    },
    forward() {
      if (this.next >= this.total) {
        this.history = []
        this.pos = 0
      } else {
        this.history.push(this.pos)
        this.pos = this.next
      }
      this.show()
    },
    prev() {
      if (this.pos <= 0) return
      if (this.history.length) this.pos = this.history.pop()
      else {
        // opened in the middle: step back roughly one page, then align to a character start
        let p = Math.max(0, this.pos - CHUNK)
        if (p > 0) {
          const b = readBytes(this.entry.path, p, 8) || new Uint8Array(0)
          let k = 0
          while (k < b.length && (b[k] & 0xc0) === 0x80) k++
          p += k
        }
        this.pos = p
      }
      this.show()
    },
    onDestroy() {
      this.ws.clear()
      try {
        resetPageBrightTime()
      } catch (e) {
        /* optional */
      }
    },
  }),
)
