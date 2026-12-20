// Просмотр PDF картинками страниц, которые нарисовал телефон.
//  - Обычный вид: страница во всю ширину, листается пальцем вниз; под ней «‹», «лупа», «›».
//  - Обычный вид: свайп влево/вправо — следующая/предыдущая страница.
//  - Увеличение (×2): страница нарезана телефоном на плитки размером с экран, встык; экран
//    складывается из 2–4 соседних плиток, поэтому свайп сдвигает окно на треть экрана.
//    Касание возвращает к обычному виду. Долгое нажатие — ×4 (если ×4 загружен на часы —
//    выбирается в меню телефона), в ×4 долгое нажатие возвращает в ×2.
//    Нажатие в обычном виде увеличивает то место, куда нажали.
import ui from '@zos/ui'
import { px } from '@zos/utils'
import { setTimeout } from '@zos/timer'
import { scrollTo, setScrollLock, getScrollTop } from '@zos/page'
import { setPageBrightTime, resetPageBrightTime } from '@zos/display'
import { onGesture, offGesture, GESTURE_UP, GESTURE_DOWN, GESTURE_LEFT, GESTURE_RIGHT } from '@zos/interaction'
import { BasePage } from '@zeppos/zml/base-page'
import { loadEntries, loadFiles, setPage, handleIncomingFile, partPath, isComplete, z4Path, loadZ4, isZ4 } from './lib'
import { Widgets, W, H, C, note } from './ui'
import { M_LOG } from '../shared/proto'

const MOVE_X = Math.round(W / 3) // шаг свайпа в увеличении
const MOVE_Y = Math.round(H / 3)
const LONG_MS = 700 // столько держать палец для ×4
const BAR = px(44) // полоска с номером страницы над картинкой

/** Путь для IMG: файлы приложения лежат в data://, виджету нужен путь с этой приставкой. */
function imgSrc(path) {
  if (!path) return ''
  path = String(path)
  if (path.indexOf('://') > 0) return path
  return 'data://' + path.replace(/^\/?(data\/)?/, '')
}

Page(
  BasePage({
    onInit(params) {
      try {
        this.init(params)
      } catch (e) {
        this.fail('init', e)
      }
    },
    fail(where, e) {
      const msg = where + ': ' + ((e && e.message) || e) + ' ' + ((e && e.stack) || '')
      try {
        this.log('ERROR ' + msg)
      } catch (x) {
        /* нет связи */
      }
      try {
        ui.createWidget(ui.widget.TEXT, {
          x: px(20), y: px(60), w: W - px(40), h: H - px(120), text: 'Ошибка: ' + msg,
          text_size: px(20), color: 0xff453a, text_style: ui.text_style.WRAP,
        })
      } catch (x) {
        /* совсем плохо */
      }
    },
    init(params) {
      let id = ''
      try {
        id = JSON.parse(params || '{}').id
      } catch (e) {
        id = ''
      }
      const e = loadEntries().find((x) => x.id === id)
      const f = loadFiles()[id]
      this.id = id
      this.name = e ? e.name : ''
      this.z4on = !!(e && e.z4) // ×4 загружается на часы (отмечено в меню телефона)
      this.file = isComplete(f) ? f : null
      this.info = this.file ? this.file.info : null
      this.page = this.file ? Math.min(this.file.page || 0, this.info.pages.length - 1) : 0
      this.zoom = null // { z, x, y } в увеличении: z — 2 или 4, x/y — левый верхний угол экрана на увеличенной странице
      this.ws = new Widgets()
      this.statusBar(false) // системная полоска «coffeePDF 12:22» закрывала верх страницы
      try {
        setPageBrightTime({ brightTime: 60000 })
      } catch (x) {
        /* необязательно */
      }
      try {
        onGesture({ callback: (g) => this.gesture(g) })
      } catch (e) {
        this.log('onGesture: ' + ((e && e.message) || e))
      }
    },
    build() {
      try {
        this.log('pdf: ' + this.name + ' стр. ' + (this.page + 1) + ' src=' + imgSrc(partPath(this.file, 'p' + this.page + '_fit')))
        this.show()
      } catch (e) {
        this.fail('build', e)
      }
    },

    log(msg) {
      try {
        this.request({ method: M_LOG, params: { msg } }, { timeout: 5000 }).catch(() => {})
      } catch (e) {
        /* нет связи */
      }
    },

    onReceivedFile(file) {
      handleIncomingFile(file, (p) => {
        if (p.id !== this.id) return
        this.file = loadFiles()[this.id] || this.file
        // пришла плитка ×4, которой не хватало на экране
        if (this.zoom && this.zoom.z === 4 && this.missing && this.missing[p.part]) this.show()
      })
    },

    /** Плитки: имя, сетка, размер увеличенной страницы и где лежит плитка на ней. */
    tileName(z, r, c) {
      return 'p' + this.page + (z === 4 ? '_z' : '_t') + r + '_' + c
    },
    grid(z) {
      const p = this.info.pages[this.page]
      return z === 4 ? { cols: p.cols4 || 0, rows: p.rows4 || 0 } : { cols: p.cols, rows: p.rows }
    },
    zoomLevel(z) {
      return z === 4 ? this.info.zoom4 || 4 : this.info.zoom || 2
    },
    size(z) {
      const k = this.zoomLevel(z)
      return { w: W * k, h: this.info.pages[this.page].h * k }
    },
    origin(z, r, c) {
      const s = this.size(z)
      return { x: Math.min(c * W, Math.max(0, s.w - W)), y: Math.min(r * H, Math.max(0, s.h - H)) }
    },
    tilePath(z, r, c) {
      const name = this.tileName(z, r, c)
      return z === 4 ? z4Path(this.id, this.file, name) : partPath(this.file, name)
    },
    /** Окно не выходит за края увеличенной страницы. */
    clampView(v) {
      const s = this.size(v.z)
      return { z: v.z, x: Math.max(0, Math.min(Math.max(0, s.w - W), Math.round(v.x))), y: Math.max(0, Math.min(Math.max(0, s.h - H), Math.round(v.y))) }
    },
    /** Окно увеличения z, в середине которого точка (fx, fy) страницы (в пикселях обычного вида). */
    viewAt(z, fx, fy) {
      const k = this.zoomLevel(z)
      return this.clampView({ z, x: fx * k - W / 2, y: fy * k - H / 2 })
    },
    centerOf(v) {
      const k = this.zoomLevel(v.z)
      return { x: (v.x + W / 2) / k, y: (v.y + H / 2) / k }
    },
    canZoom4() {
      return this.grid(4).rows > 0 // ×4 загружается для всех PDF
    },
    /** Долгое нажатие: ×2 → ×4 и обратно, на том же месте страницы. */
    toggle4() {
      if (!this.zoom) return
      if (this.zoom.z === 2 && !this.canZoom4()) return this.flash('×4 для этого файла недоступен.')
      const pt = this.centerOf(this.zoom)
      this.zoom = this.viewAt(this.zoom.z === 4 ? 2 : 4, pt.x, pt.y)
      this.show()
    },
    /** Подсказка поверх экрана на пару секунд. */
    flash(text) {
      this.hint = text
      this.show()
      this.hint = null
    },

    pages() {
      return this.info.pages.length
    },

    /**
     * Касания по виджету: короткое нажатие — onTap(x, y), ведение пальцем — onSwipe(жест).
     * Свой разбор нужен, потому что CLICK_UP приходит и в конце свайпа, и раньше любой свайп
     * по картинке считался нажатием.
     */
    touch(widget, onTap, onSwipe, onLong) {
      try {
        widget.addEventListener(ui.event.CLICK_DOWN, (e) => {
          this.down = { x: e.x, y: e.y, at: Date.now() }
        })
        widget.addEventListener(ui.event.CLICK_UP, (e) => {
          const d = this.down
          this.down = null
          if (!d) return
          const dx = e.x - d.x, dy = e.y - d.y
          const far = px(40)
          if (Math.abs(dx) < far && Math.abs(dy) < far) {
            if (onLong && Date.now() - d.at >= LONG_MS) return onLong(d.x, d.y)
            return onTap && onTap(d.x, d.y)
          }
          if (!onSwipe) return
          const g = Math.abs(dx) > Math.abs(dy) ? (dx < 0 ? GESTURE_LEFT : GESTURE_RIGHT) : dy < 0 ? GESTURE_UP : GESTURE_DOWN
          onSwipe(g)
        })
      } catch (e) {
        this.log('touch: ' + ((e && e.message) || e))
      }
    },

    /** Нажатие на страницу в обычном виде: увеличиваем именно то место, куда нажали. */
    zoomAt(x, y, z) {
      const p = this.info.pages[this.page]
      let top = 0
      try {
        top = getScrollTop() || 0
      } catch (e) {
        /* старая прошивка */
      }
      const yImg = Math.max(0, Math.min(p.h, y + top - BAR))
      // окно увеличения ставим так, чтобы место нажатия оказалось посередине экрана
      if (z === 4 && !this.canZoom4()) {
        this.zoom = this.viewAt(2, x, yImg)
        return this.flash('×4 для этого файла недоступен.')
      }
      this.zoom = this.viewAt(z || 2, x, yImg)
      this.show()
    },
    statusBar(visible) {
      try {
        if (ui.setStatusBarVisible) ui.setStatusBarVisible(visible)
        else if (typeof hmUI !== 'undefined') hmUI.setStatusBarVisible(visible)
      } catch (e) {
        this.log('statusBar: ' + ((e && e.message) || e))
      }
    },

    lockScroll(lock) {
      try {
        setScrollLock({ lock })
      } catch (x) {
        /* старая прошивка */
      }
    },

    show() {
      this.ws.clear()
      if (!this.file) {
        note(this.ws, px(160), 'Файл ещё не на часах.\nОткройте coffeePDF на часах ещё раз, когда телефон рядом.', px(160), C.text)
        return
      }
      setPage(this.id, this.page)
      if (this.zoom) this.showZoom()
      else this.showFit()
    },

    showFit() {
      this.lockScroll(false)
      const p = this.info.pages[this.page]
      this.ws.add(ui.widget.TEXT, {
        x: px(16), y: 0, w: W - px(32), h: BAR,
        text: (this.page + 1) + ' / ' + this.pages() + '  ·  ' + this.name,
        text_size: px(20), color: C.dim, align_h: ui.align.CENTER_H, align_v: ui.align.CENTER_V,
        text_style: ui.text_style.ELLIPSIS,
      })
      const img = this.ws.add(ui.widget.IMG, {
        x: 0, y: BAR, w: p.w, h: p.h, auto_scale: true,
        src: imgSrc(partPath(this.file, 'p' + this.page + '_fit')),
      })
      this.touch(img, (x, y) => this.zoomAt(x, y, 2), null, (x, y) => this.zoomAt(x, y, 4))
      const by = BAR + p.h + px(12)
      const bw = Math.floor((W - px(16) * 4) / 3)
      const btn = (i, text, on, fn) =>
        this.ws.add(ui.widget.BUTTON, {
          x: px(16) + i * (bw + px(16)), y: by, w: bw, h: px(76), radius: px(20),
          text, text_size: px(30), color: on ? C.text : C.dim,
          normal_color: C.strip, press_color: C.stripPress, click_func: on ? fn : () => {},
        })
      btn(0, '‹', this.page > 0, () => this.go(this.page - 1))
      btn(1, '2×', true, () => this.enterZoom())
      btn(2, '›', this.page < this.pages() - 1, () => this.go(this.page + 1))
      // запас, чтобы кнопки можно было прокрутить повыше
      this.ws.add(ui.widget.FILL_RECT, { x: 0, y: by + px(76), w: W, h: px(120), color: C.bg })
      try {
        scrollTo({ y: 0 })
      } catch (x) {
        /* старая прошивка */
      }
      this.showHint()
    },

    showZoom() {
      const v = this.zoom
      const s = this.size(v.z)
      // Сначала прокрутка в начало и замок: экран увеличения не должен ездить вместе с пальцем,
      // иначе из-под картинки выглядывает то, что было ниже, а свайпы уходят в прокрутку.
      try {
        scrollTo({ y: 0 })
      } catch (x) {
        /* старая прошивка */
      }
      this.lockScroll(true)
      // ×2: касание — назад к странице. ×4: касание ничего не делает, назад в ×2 — долгим нажатием.
      const tap = v.z === 4 ? null : () => this.exitZoom()
      const swipe = (d) => this.move(d, 'touch')
      const long = () => this.toggle4()
      // Сплошной чёрный фон на весь экран: увеличенная страница бывает ниже экрана.
      const bg = this.ws.add(ui.widget.FILL_RECT, { x: 0, y: 0, w: W, h: H, color: 0x000000 })
      this.touch(bg, tap, swipe, long)
      // экран из тех плиток, что в него попадают (обычно 2–4)
      const g = this.grid(v.z)
      this.missing = {}
      let lacking = 0
      for (let r = 0; r < g.rows; r++)
        for (let c = 0; c < g.cols; c++) {
          const o = this.origin(v.z, r, c)
          if (o.x >= v.x + W || o.x + W <= v.x || o.y >= v.y + H || o.y + H <= v.y) continue
          const path = this.tilePath(v.z, r, c)
          if (!path) {
            this.missing[this.tileName(v.z, r, c)] = true
            lacking++
            continue
          }
          const img = this.ws.add(ui.widget.IMG, { x: o.x - v.x, y: o.y - v.y, src: imgSrc(path) })
          this.touch(img, tap, swipe, long)
        }
      if (lacking) {
        this.ws.add(ui.widget.TEXT, {
          x: 0, y: H - px(90), w: W, h: px(60), text: v.z === 4 ? '×4 ещё загружается…' : 'Часть страницы не загружена',
          text_size: px(22), color: C.dim, align_h: ui.align.CENTER_H, align_v: ui.align.CENTER_V,
        })
      }
      // где мы: увеличение, номер страницы и положение на ней
      const pct = s.h > H ? Math.round(((v.y + H) / s.h) * 100) : 100
      this.ws.add(ui.widget.FILL_RECT, { x: W - px(172), y: px(8), w: px(164), h: px(34), radius: px(17), color: 0x000000, alpha: 170 })
      this.ws.add(ui.widget.TEXT, {
        x: W - px(172), y: px(8), w: px(164), h: px(34),
        text: '×' + v.z + ' · ' + (this.page + 1) + '/' + this.pages() + ' · ' + pct + '%',
        text_size: px(18), color: C.text, align_h: ui.align.CENTER_H, align_v: ui.align.CENTER_V,
      })
      this.showHint()
    },

    showHint() {
      if (!this.hint) return
      const box = this.ws.add(ui.widget.FILL_RECT, { x: px(20), y: H / 2 - px(70), w: W - px(40), h: px(140), radius: px(20), color: 0x2c2c2e })
      const t = this.ws.add(ui.widget.TEXT, {
        x: px(32), y: H / 2 - px(66), w: W - px(64), h: px(132), text: this.hint,
        text_size: px(20), color: C.text, align_h: ui.align.CENTER_H, align_v: ui.align.CENTER_V, text_style: ui.text_style.WRAP,
      })
      // убрать через 3 с
      setTimeout(() => {
        try {
          box.setProperty(ui.prop.VISIBLE, false)
          t.setProperty(ui.prop.VISIBLE, false)
        } catch (e) {
          /* экран уже другой */
        }
      }, 3000)
    },

    go(page) {
      if (page < 0 || page >= this.pages()) return
      this.page = page
      this.show()
    },
    enterZoom() {
      this.zoom = this.clampView({ z: 2, x: 0, y: 0 })
      this.show()
    },
    exitZoom() {
      this.zoom = null
      this.show()
    },

    /**
     * Свайпы. Обычный вид: влево — следующая страница, вправо — предыдущая (с первой — назад к списку).
     * Увеличение: свайпы двигают окно по странице на полэкрана и упираются в её края, страницу
     * не меняют — чтобы случайно не перелистнуть. Чтобы перейти дальше, выйдите из увеличения касанием.
     */
    gesture(g) {
      if (!this.info) return false
      if (g !== GESTURE_LEFT && g !== GESTURE_RIGHT && g !== GESTURE_UP && g !== GESTURE_DOWN) return false
      if (!this.zoom) {
        if (g === GESTURE_LEFT && this.page < this.pages() - 1) {
          this.go(this.page + 1)
          return true
        }
        if (g === GESTURE_RIGHT && this.page > 0) {
          this.go(this.page - 1)
          return true
        }
        return false // вверх-вниз — прокрутка страницы, вправо с первой — назад к списку
      }
      this.move(g, 'gesture')
      return true
    },

    /** Один свайп приходит и жестом системы, и нашим разбором касаний — выполняем только первый. */
    move(g, from) {
      const now = Date.now()
      if (this.lastMove && this.lastMove.from !== from && now - this.lastMove.at < 600) return true
      this.lastMove = { from, at: now }
      if (!this.zoom || !this.info) return false
      const v = this.zoom
      let { x, y } = v
      if (g === GESTURE_LEFT) x += MOVE_X
      else if (g === GESTURE_RIGHT) x -= MOVE_X
      else if (g === GESTURE_UP) y += MOVE_Y
      else if (g === GESTURE_DOWN) y -= MOVE_Y
      else return false
      const n = this.clampView({ z: v.z, x, y })
      if (n.x === v.x && n.y === v.y) return true // край страницы
      this.zoom = n
      this.show()
      return true
    },

    onDestroy() {
      this.lockScroll(false)
      try {
        offGesture()
      } catch (x) {
        /* нет жестов */
      }
      this.ws.clear()
      try {
        resetPageBrightTime()
      } catch (x) {
        /* необязательно */
      }
    },
  }),
)
