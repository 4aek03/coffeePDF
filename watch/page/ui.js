// Тёмная тема и «полоски» списка для экрана часов.
import ui from '@zos/ui'
import { getDeviceInfo } from '@zos/device'
import { px } from '@zos/utils'

export const { width: W, height: H } = getDeviceInfo()
export const ROUND = Math.abs(W - H) < 10
// На квадратном экране Active 2 Square углы скруглены, поля небольшие; на круглом — шире.
export const MARGIN = ROUND ? px(48) : px(16)

export const C = {
  bg: 0x000000,
  text: 0xffffff,
  dim: 0x8e8e93,
  accent: 0x8ab4f8,
  strip: 0x1c1c1e,
  stripPress: 0x3a3a3c,
  folder: 0xffd60a,
}

// Собирает созданные виджеты, чтобы страницу можно было перерисовать целиком.
export class Widgets {
  constructor() {
    this.list = []
  }
  add(type, props) {
    const w = ui.createWidget(type, props)
    this.list.push(w)
    return w
  }
  clear() {
    for (const w of this.list) {
      try {
        ui.deleteWidget(w)
      } catch (e) {
        /* уже удалён */
      }
    }
    this.list = []
  }
}

export function header(ws, text, sub) {
  ws.add(ui.widget.TEXT, {
    x: MARGIN, y: px(ROUND ? 40 : 14), w: W - 2 * MARGIN, h: px(44),
    text, text_size: px(30), color: C.text,
    align_h: ui.align.CENTER_H, align_v: ui.align.CENTER_V, text_style: ui.text_style.ELLIPSIS,
  })
  if (sub) {
    ws.add(ui.widget.TEXT, {
      x: MARGIN, y: px(ROUND ? 84 : 58), w: W - 2 * MARGIN, h: px(30),
      text: sub, text_size: px(20), color: C.dim,
      align_h: ui.align.CENTER_H, align_v: ui.align.CENTER_V, text_style: ui.text_style.ELLIPSIS,
    })
  }
  return px(ROUND ? 124 : 96)
}

export const STRIP_H = px(76)
export const STRIP_GAP = px(8)

// Полоска списка: значок, название, подпись. onClick = null — неактивная (файл ещё в пути).
export function strip(ws, y, { icon, iconColor, title, sub, onClick }) {
  const x = MARGIN
  const w = W - 2 * MARGIN
  const bg = ws.add(ui.widget.FILL_RECT, { x, y, w, h: STRIP_H, radius: px(16), color: C.strip })
  const parts = [bg]
  parts.push(
    ws.add(ui.widget.TEXT, {
      x: x + px(12), y, w: px(36), h: STRIP_H, text: icon, text_size: px(26),
      color: iconColor || C.accent, align_h: ui.align.CENTER_H, align_v: ui.align.CENTER_V,
    }),
  )
  parts.push(
    ws.add(ui.widget.TEXT, {
      x: x + px(56), y: y + px(8), w: w - px(68), h: px(36), text: title, text_size: px(24),
      color: onClick ? C.text : C.dim, align_v: ui.align.CENTER_V, text_style: ui.text_style.ELLIPSIS,
    }),
  )
  parts.push(
    ws.add(ui.widget.TEXT, {
      x: x + px(56), y: y + px(42), w: w - px(68), h: px(26), text: sub, text_size: px(18),
      color: C.dim, align_v: ui.align.CENTER_V, text_style: ui.text_style.ELLIPSIS,
    }),
  )
  if (onClick) {
    const down = () => bg.setProperty(ui.prop.COLOR, C.stripPress)
    const up = () => {
      bg.setProperty(ui.prop.COLOR, C.strip)
      onClick()
    }
    for (const p of parts) {
      p.addEventListener(ui.event.CLICK_DOWN, down)
      p.addEventListener(ui.event.CLICK_UP, up)
    }
  }
  return y + STRIP_H + STRIP_GAP
}

export function note(ws, y, text, h = px(60), color = C.dim) {
  ws.add(ui.widget.TEXT, {
    x: MARGIN, y, w: W - 2 * MARGIN, h, text, text_size: px(22), color,
    align_h: ui.align.CENTER_H, align_v: ui.align.CENTER_V, text_style: ui.text_style.WRAP,
  })
  return y + h
}

export function formatSize(n) {
  if (n < 1024) return n + ' Б'
  if (n < 1024 * 1024) return Math.round(n / 1024) + ' КБ'
  return (n / 1024 / 1024).toFixed(1) + ' МБ'
}
