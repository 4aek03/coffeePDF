package app.watchpdf.data

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext

/** Имена и размеры файлов, права доступа (SAF) и копирование файлов внутрь приложения. */
class FileInspector(private val context: Context) {
    private val resolver: ContentResolver = context.contentResolver
    private val libraryDir get() = File(context.filesDir, "library").apply { mkdirs() }

    data class Info(val name: String, val size: Long, val type: FileType?)

    suspend fun describe(uri: Uri): Info = withContext(Dispatchers.IO) {
        var name: String? = null
        var size = 0L
        runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
                ?.use { c ->
                    if (c.moveToFirst()) {
                        name = c.getString(0)
                        if (!c.isNull(1)) size = c.getLong(1)
                    }
                }
        }
        val finalName = name ?: uri.lastPathSegment?.substringAfterLast('/') ?: "файл"
        Info(finalName, size, FileType.detect(finalName, resolver.getType(uri)))
    }

    fun takePermission(uri: Uri): Boolean = runCatching {
        resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }.isSuccess

    fun releasePermission(uri: Uri) {
        runCatching { resolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    }

    /**
     * Копирует файл в library/<id>.<ext>. [onBytes] вызывается после каждого блока с числом скопированных байт.
     * Возвращает путь относительно filesDir и SHA-256 содержимого.
     */
    suspend fun copyIn(uri: Uri, id: String, type: FileType, onBytes: (Long) -> Unit = {}): Pair<String, String> =
        withContext(Dispatchers.IO) {
            val target = File(libraryDir, "$id.${type.ext}")
            val tmp = File(libraryDir, "$id.part")
            val digest = MessageDigest.getInstance("SHA-256")
            try {
                resolver.openInputStream(uri)!!.use { input ->
                    tmp.outputStream().use { output ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            coroutineContext.ensureActive()
                            val n = input.read(buf)
                            if (n < 0) break
                            output.write(buf, 0, n)
                            digest.update(buf, 0, n)
                            onBytes(n.toLong())
                        }
                    }
                }
                if (!tmp.renameTo(target)) error("не удалось сохранить файл")
            } finally {
                tmp.delete()
            }
            "library/${target.name}" to digest.digest().joinToString("") { "%02x".format(it) }
        }

    fun localFile(path: String) = File(context.filesDir, path)

    suspend fun sha256(path: String): String = withContext(Dispatchers.IO) {
        val digest = MessageDigest.getInstance("SHA-256")
        localFile(path).inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) { val n = input.read(buf); if (n < 0) break; digest.update(buf, 0, n) }
        }
        digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun deleteLocal(path: String) {
        File(context.filesDir, path).delete()
    }

    fun localUri(path: String): Uri =
        FileProvider.getUriForFile(context, "${context.packageName}.files", File(context.filesDir, path))
}
