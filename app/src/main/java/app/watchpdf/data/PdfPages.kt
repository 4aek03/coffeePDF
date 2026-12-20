package app.watchpdf.data

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import kotlinx.serialization.Serializable
import java.io.File

/** Одна страница PDF для часов: обзор во всю ширину экрана и плитки увеличенного вида. */
@Serializable
data class PageInfo(val w: Int, val h: Int, val cols: Int, val rows: Int, val cols4: Int = 0, val rows4: Int = 0)

@Serializable
data class PagesInfo(
    val version: Int = RENDER_VERSION,
    val screenW: Int,
    val zoom: Int,
    val tileH: Int,
    val stepX: Int = SCREEN_W_STEP,
    val stepY: Int = TILE_H_STEP,
    val stepX4: Int = STEP4_X,
    val stepY4: Int = STEP4_Y,
    val zoom4: Int = ZOOM4,
    val pages: List<PageInfo>,
)

const val RENDER_VERSION = 11
const val ZOOM4 = 4 // второе увеличение: плитки рисуются и отправляются только по запросу часов
// Плитки увеличения идут встык (последняя в ряду прижата к краю страницы). Часы сами складывают
// экран из 2–4 соседних плиток, поэтому двигать окно можно на любой шаг, а передавать нечего лишнего.
const val SCREEN_W_STEP = 390
const val TILE_H_STEP = 450
const val STEP4_X = 390
const val STEP4_Y = 450

/**
 * Рисует страницы PDF в картинки для часов (часы сами PDF не открывают).
 *  - p<N>_fit.png — страница во всю ширину экрана часов, листается вниз;
 *  - p<N>_t<R>_<C>.png — увеличенная в [zoom] раз страница, нарезанная на плитки размером с экран
 *    внахлёст: соседние плитки сдвинуты на полэкрана, так слово на стыке целиком видно хотя бы на одной;
 *  - p<N>_z<R>_<C>.png — то же для увеличения ×4. Их много, поэтому рисуются при первом запросе.
 * Готовые картинки лежат в pages/<id>/ и пересобираются, только если поменялся файл.
 */
class PdfPages(private val root: File) {
    private val lock = Any()

    fun dir(id: String) = File(root, id)

    fun info(id: String, pdf: File, hash: String): PagesInfo = synchronized(lock) {
        val dir = dir(id)
        val stamp = File(dir, "stamp")
        val infoFile = File(dir, "pages.json")
        val key = "$hash:$RENDER_VERSION:$SCREEN_W:$ZOOM:$TILE_H:$SCREEN_W_STEP:$TILE_H_STEP:$STEP4_X:$STEP4_Y"
        if (stamp.exists() && stamp.readText() == key && infoFile.exists()) {
            runCatching { return linkJson.decodeFromString<PagesInfo>(infoFile.readText()) }
        }
        dir.deleteRecursively()
        dir.mkdirs()
        File(dir, "src").writeText(pdf.absolutePath)
        val info = render(pdf, dir)
        infoFile.writeText(linkJson.encodeToString(info))
        stamp.writeText(key)
        // Плитки ×4 дорисовываем заранее в фоне, чтобы первый запрос часов не ждал отрисовки.
        Thread {
            for (i in info.pages.indices) runCatching { renderZoom4(id, i) }
        }.apply { isDaemon = true; priority = Thread.MIN_PRIORITY }.start()
        info
    }

    fun image(id: String, name: String): File? {
        if (!NAME.matches(name)) return null
        val f = File(dir(id), "$name.png")
        if (!f.exists()) Z4.matchEntire(name)?.let { renderZoom4(id, it.groupValues[1].toInt()) }
        return f.takeIf { it.exists() }
    }

    /** Плитки ×4 одной страницы — по первому запросу. */
    private fun renderZoom4(id: String, index: Int) = synchronized(lock) {
        val dir = dir(id)
        val pdf = File(File(dir, "src").takeIf { it.exists() }?.readText() ?: return@synchronized)
        if (!pdf.exists() || File(dir, "p${index}_z0_0.png").exists()) return@synchronized
        ParcelFileDescriptor.open(pdf, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { r ->
                if (index >= r.pageCount) return@use
                r.openPage(index).use { page -> tiles(page, fitHeight(page), ZOOM4, STEP4_X, STEP4_Y, dir, "p${index}_z") }
            }
        }
    }

    private fun fitHeight(page: PdfRenderer.Page) =
        (SCREEN_W.toLong() * page.height / page.width).toInt().coerceIn(1, SCREEN_W * 4)

    /** Рисует страницу в [zoom] раз крупнее и режет на плитки экрана внахлёст. Возвращает (столбцы, строки). */
    private fun tiles(page: PdfRenderer.Page, fitH: Int, zoom: Int, sx: Int, sy: Int, dir: File, prefix: String): Pair<Int, Int> {
        val zw = SCREEN_W * zoom
        val zh = fitH * zoom
        val big = draw(page, zw, zh)
        val cols = steps(zw, SCREEN_W, sx)
        val rows = steps(zh, TILE_H, sy)
        for (row in 0 until rows) for (col in 0 until cols) {
            // последняя плитка прижата к краю страницы, чтобы все были полного размера
            val y = minOf(row * sy, maxOf(0, zh - TILE_H))
            val x = minOf(col * sx, maxOf(0, zw - SCREEN_W))
            val tile = Bitmap.createBitmap(big, x, y, minOf(SCREEN_W, zw), minOf(TILE_H, zh))
            save(tile, File(dir, "$prefix${row}_$col.png"), grayZoom = zoom == ZOOM4)
        }
        big.recycle()
        return cols to rows
    }

    fun delete(id: String) = synchronized(lock) { dir(id).deleteRecursively() }

    private fun render(pdf: File, dir: File): PagesInfo {
        val pages = mutableListOf<PageInfo>()
        ParcelFileDescriptor.open(pdf, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { r ->
                for (i in 0 until minOf(r.pageCount, MAX_PAGES)) {
                    r.openPage(i).use { page ->
                        val fitH = fitHeight(page)
                        save(draw(page, SCREEN_W, fitH), File(dir, "p${i}_fit.png"))
                        val (cols, rows) = tiles(page, fitH, ZOOM, SCREEN_W_STEP, TILE_H_STEP, dir, "p${i}_t")
                        val cols4 = steps(SCREEN_W * ZOOM4, SCREEN_W, STEP4_X)
                        val rows4 = steps(fitH * ZOOM4, TILE_H, STEP4_Y)
                        pages += PageInfo(SCREEN_W, fitH, cols, rows, cols4, rows4)
                    }
                }
            }
        }
        return PagesInfo(screenW = SCREEN_W, zoom = ZOOM, tileH = TILE_H, pages = pages)
    }

    private fun draw(page: PdfRenderer.Page, w: Int, h: Int): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(bmp).drawColor(Color.WHITE) // у PDF прозрачный фон, на чёрном экране часов было бы не видно текста
        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
        return bmp
    }

    /** Сколько окон размера [win] со сдвигом [step] нужно, чтобы покрыть [len]. */
    private fun steps(len: Int, win: Int, step: Int) =
        if (len <= win) 1 else (len - win + step - 1) / step + 1

    /** PNG для часов: серые страницы — 16 оттенков (см. SmallPng), часы показывают их из папки данных. */
    private fun save(bmp: Bitmap, f: File, grayZoom: Boolean = false) {
        SmallPng.write(bmp, f, grayZoom)
        bmp.recycle()
    }

    companion object {
        const val SCREEN_W = 390 // ширина экрана Active 2 Square
        const val ZOOM = 2
        const val TILE_H = 450 // высота экрана
        const val MAX_PAGES = 300
        private val NAME = Regex("p\\d+_(fit|[tz]\\d+_\\d+)")
        private val Z4 = Regex("p(\\d+)_z\\d+_\\d+")
    }
}
