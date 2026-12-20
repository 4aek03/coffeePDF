package app.watchpdf.data

import kotlinx.serialization.Serializable

/**
 * Список того, что должно быть на часах. Телефон отправляет его часам при синхронизации,
 * часы сравнивают со своим списком: чего нет — докачивают, чего нет в списке — удаляют.
 * Переименование и перемещение передаются самим списком, файлы заново не качаются.
 */
@Serializable
data class Manifest(
    val version: Int = 1,
    val createdAt: Long = 0,
    val entries: List<ManifestEntry> = emptyList(),
    /** Метка «отправить всё заново» (кнопка «Выгрузить»), 0 — только разница. */
    val resend: Long = 0,
)

@Serializable
data class ManifestEntry(
    val id: String,
    val parentId: String? = null,
    val name: String,
    val isFolder: Boolean,
    val type: FileType? = null,
    val size: Long = 0,
    val hash: String? = null,
    /** Загружать ×4 на часы заранее (выбирается в меню телефона). */
    val z4: Boolean = false,
)

fun Node.toEntry() = ManifestEntry(id, parentId, name, isFolder, type, size, hash, zoom4)

/** Что сделать, чтобы на часах стало как в [target]. */
data class SyncPlan(
    val target: Manifest,
    val toSend: List<ManifestEntry>,
    val toDelete: List<ManifestEntry>,
    val unchanged: Int,
    /** Изменились только названия или папки — файлы гнать не нужно, хватит нового списка. */
    val metaChanged: Boolean,
) {
    val bytes: Long get() = toSend.sumOf { it.size }
    val isEmpty: Boolean get() = toSend.isEmpty() && toDelete.isEmpty() && !metaChanged
}

/** Сравнение списков. [full] = true — «Выгрузить»: отправить все файлы заново. */
fun planSync(phone: Manifest, watch: Manifest, full: Boolean = false): SyncPlan {
    val onWatch = watch.entries.filter { !it.isFolder }.associateBy { it.id }
    val phoneFiles = phone.entries.filter { !it.isFolder }
    val toSend = phoneFiles.filter { full || onWatch[it.id]?.hash != it.hash }
    val phoneIds = phoneFiles.map { it.id }.toSet()
    val toDelete = onWatch.values.filter { it.id !in phoneIds }
    val meta = phone.entries.map { it.copy(size = 0, hash = null) }.toSet() !=
        watch.entries.map { it.copy(size = 0, hash = null) }.toSet()
    return SyncPlan(phone, toSend, toDelete, phoneFiles.size - toSend.size, meta)
}
