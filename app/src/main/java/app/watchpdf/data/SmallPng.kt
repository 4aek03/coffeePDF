package app.watchpdf.data

import android.graphics.Bitmap
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.util.zip.CRC32
import java.util.zip.Deflater

/**
 * Маленькие PNG для часов: по Bluetooth каждый килобайт — время.
 * Серые страницы (текст, сканы без цвета) пишутся в 16 оттенках серого, 4 бита на точку —
 * в 4–5 раз меньше обычного PNG, а на экране часов разницы не видно.
 * Цветные (фото, сканы с оттенком бумаги) — с палитрой на 128 самых частых цветов, 8 бит на точку:
 * тоже в несколько раз меньше обычного PNG.
 */
object SmallPng {
    /**
     * [gray] — всегда в 16 оттенках серого, даже цветную: для кусков ×4, где важен текст, а не цвет.
     */
    fun write(bmp: Bitmap, f: File, gray: Boolean = false) {
        val w = bmp.width
        val h = bmp.height
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        if (gray) return writeGray(px, w, h, f, 4)
        if (!isGray(px)) return writePalette(px, w, h, f)
        writeGray(px, w, h, f, 4)
    }

    /** Оттенки серого по [bits] бит на точку (4 — 16 оттенков, 2 — 4 оттенка). */
    private fun writeGray(px: IntArray, w: Int, h: Int, f: File, bits: Int) {
        val per = 8 / bits
        val max = (1 shl bits) - 1
        val stride = (w + per - 1) / per
        val raw = ByteArray((stride + 1) * h)
        var o = 0
        for (y in 0 until h) {
            raw[o++] = 0 // фильтр строки
            var x = 0
            while (x < w) {
                var b = 0
                for (k in 0 until per) {
                    val v = if (x + k < w) (luma(px[y * w + x + k]) * max + 127) / 255 else max
                    b = (b shl bits) or v
                }
                raw[o++] = b.toByte()
                x += per
            }
        }
        save(f, w, h, bits, 0, null, raw)
    }

    private fun writePalette(px: IntArray, w: Int, h: Int, f: File) {
        // частоты цветов по 5 бит на канал
        val hist = IntArray(32768)
        for (c in px) hist[key(c)]++
        val top = (0 until 32768).filter { hist[it] > 0 }.sortedByDescending { hist[it] }.take(128)
        val pr = IntArray(top.size) { ((top[it] shr 10) and 31) * 255 / 31 }
        val pg = IntArray(top.size) { ((top[it] shr 5) and 31) * 255 / 31 }
        val pb = IntArray(top.size) { (top[it] and 31) * 255 / 31 }
        // для каждой корзины — ближайший цвет палитры (считаем один раз на корзину)
        val map = IntArray(32768) { -1 }
        val raw = ByteArray((w + 1) * h)
        var o = 0
        for (y in 0 until h) {
            raw[o++] = 0
            for (x in 0 until w) {
                val k = key(px[y * w + x])
                var idx = map[k]
                if (idx < 0) {
                    val r = ((k shr 10) and 31) * 255 / 31
                    val g = ((k shr 5) and 31) * 255 / 31
                    val b = (k and 31) * 255 / 31
                    var best = 0
                    var bestD = Int.MAX_VALUE
                    for (i in pr.indices) {
                        val dr = r - pr[i]
                        val dg = g - pg[i]
                        val db = b - pb[i]
                        val d = dr * dr * 3 + dg * dg * 4 + db * db * 2
                        if (d < bestD) {
                            bestD = d
                            best = i
                        }
                    }
                    idx = best
                    map[k] = idx
                }
                raw[o++] = idx.toByte()
            }
        }
        val plte = ByteArray(top.size * 3)
        for (i in top.indices) {
            plte[i * 3] = pr[i].toByte()
            plte[i * 3 + 1] = pg[i].toByte()
            plte[i * 3 + 2] = pb[i].toByte()
        }
        save(f, w, h, 8, 3, plte, raw)
    }

    private fun key(c: Int) = (((c shr 19) and 31) shl 10) or (((c shr 11) and 31) shl 5) or ((c shr 3) and 31)

    private fun save(f: File, w: Int, h: Int, depth: Int, type: Int, plte: ByteArray?, raw: ByteArray) {
        val z = Deflater(9)
        z.setInput(raw)
        z.finish()
        val packed = ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        while (!z.finished()) packed.write(buf, 0, z.deflate(buf))
        z.end()

        DataOutputStream(f.outputStream().buffered()).use { out ->
            out.write(byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 13, 10, 26, 10))
            val ihdr = ByteArrayOutputStream()
            DataOutputStream(ihdr).apply {
                writeInt(w)
                writeInt(h)
                writeByte(depth) // бит на точку
                writeByte(type) // 0 — оттенки серого, 3 — палитра
                writeByte(0)
                writeByte(0)
                writeByte(0)
            }
            chunk(out, "IHDR", ihdr.toByteArray())
            if (plte != null) chunk(out, "PLTE", plte)
            chunk(out, "IDAT", packed.toByteArray())
            chunk(out, "IEND", ByteArray(0))
        }
    }

    /** Яркость 0..255. */
    private fun luma(c: Int): Int {
        val r = (c shr 16) and 0xff
        val g = (c shr 8) and 0xff
        val b = c and 0xff
        return (r * 299 + g * 587 + b * 114) / 1000
    }

    /** Серая — если заметно цветных точек меньше 1/500 (печати и подписи считаются цветом). */
    private fun isGray(px: IntArray): Boolean {
        var colored = 0
        val limit = px.size / 500
        for (c in px) {
            val r = (c shr 16) and 0xff
            val g = (c shr 8) and 0xff
            val b = c and 0xff
            if (maxOf(r, g, b) - minOf(r, g, b) > 40 && ++colored > limit) return false
        }
        return true
    }

    private fun chunk(out: DataOutputStream, type: String, data: ByteArray) {
        val t = type.toByteArray(Charsets.US_ASCII)
        out.writeInt(data.size)
        out.write(t)
        out.write(data)
        val crc = CRC32()
        crc.update(t)
        crc.update(data)
        out.writeInt(crc.value.toInt())
    }
}
