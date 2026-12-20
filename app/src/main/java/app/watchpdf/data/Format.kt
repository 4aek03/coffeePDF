package app.watchpdf.data

import java.util.Locale

fun formatSize(bytes: Long): String {
    val kb = 1024.0
    return when {
        bytes < kb -> "$bytes Б"
        bytes < kb * kb -> String.format(Locale("ru"), "%.0f КБ", bytes / kb)
        bytes < kb * kb * kb -> String.format(Locale("ru"), "%.1f МБ", bytes / kb / kb)
        else -> String.format(Locale("ru"), "%.2f ГБ", bytes / kb / kb / kb)
    }
}

/** 1 файл, 2 файла, 5 файлов. */
fun filesWord(n: Int): String {
    val m10 = n % 10
    val m100 = n % 100
    val w = when {
        m10 == 1 && m100 != 11 -> "файл"
        m10 in 2..4 && m100 !in 12..14 -> "файла"
        else -> "файлов"
    }
    return "$n $w"
}
