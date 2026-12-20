package app.watchpdf.data

import kotlinx.serialization.Serializable

/** Какие файлы поддерживаются. PDF часы показывают картинками страниц, TXT и MD — текстом. */
@Serializable
enum class FileType(val label: String, val ext: String) {
    PDF("PDF", "pdf"),
    TXT("TXT", "txt"),
    MD("MD", "md");

    companion object {
        fun detect(name: String?, mime: String?): FileType? {
            val ext = name?.substringAfterLast('.', "")?.lowercase()
            return when {
                mime == "application/pdf" || ext == "pdf" -> PDF
                ext == "md" || ext == "markdown" || mime == "text/markdown" -> MD
                mime == "text/plain" || ext == "txt" -> TXT
                else -> null
            }
        }
    }
}

/**
 * Элемент библиотеки: папка, созданная в приложении, или файл.
 * При добавлении файл сразу копируется внутрь приложения ([localPath]) и удалится вместе с приложением.
 * [hash] — SHA-256 копии: по нему часы понимают, что файл уже есть и не изменился.
 * [sourceUri] остаётся только у старых записей, которые ещё не скопированы.
 */
@Serializable
data class Node(
    val id: String,
    val parentId: String? = null,
    val name: String,
    val isFolder: Boolean,
    val type: FileType? = null,
    val size: Long = 0,
    val sourceUri: String? = null,
    val localPath: String? = null,
    val hash: String? = null,
    val addedAt: Long,
    /** Для PDF: заранее загружать на часы увеличение ×4 (иначе ×4 приходит только по запросу, пока телефон рядом). */
    val zoom4: Boolean = false,
)

enum class ThemeMode(val label: String) { LIGHT("Светлая"), DARK("Тёмная"), SYSTEM("Системная") }
