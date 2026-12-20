package app.watchpdf.data

import android.content.Context
import android.util.AtomicFile
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import java.io.File

/**
 * Одна на весь процесс точка связи с Zepp: локальный сервер, опубликованный список и то, что
 * сообщили часы. Живёт, пока работает [app.watchpdf.LinkService] (уведомление «coffeePDF ждёт часы»),
 * поэтому часы могут забрать файлы, даже когда экран coffeePDF закрыт.
 * Файлы сервер берёт прямо из library/<id>.<ext>, без экрана приложения.
 */
object PhoneHub {
    private var server: PhoneServer? = null
    private lateinit var dir: File
    private lateinit var publishedFile: AtomicFile
    private lateinit var statusFile: AtomicFile
    lateinit var knownFile: AtomicFile
        private set

    private val _updates = MutableSharedFlow<Unit>(extraBufferCapacity = 8)
    val updates: SharedFlow<Unit> = _updates.asSharedFlow()

    @Volatile var published: Manifest = Manifest()
        private set
    @Volatile var status: WatchStatus = WatchStatus()
        private set

    @Synchronized
    fun init(context: Context) {
        if (::dir.isInitialized) return
        val app = context.applicationContext
        dir = File(app.filesDir, "zepp").apply { mkdirs() }
        publishedFile = AtomicFile(File(dir, "published.json"))
        statusFile = AtomicFile(File(dir, "watch-status.json"))
        knownFile = AtomicFile(File(dir, "known.json"))
        published = load(publishedFile) ?: Manifest()
        status = load(statusFile) ?: WatchStatus()
        libraryDir = File(app.filesDir, "library")
        renderer = PdfPages(File(app.filesDir, "pages"))
    }

    lateinit var renderer: PdfPages
        private set

    private lateinit var libraryDir: File

    @Synchronized
    fun start(context: Context) {
        init(context)
        if (server != null) return
        server = PhoneServer(
            manifest = { published },
            file = { id ->
                val e = published.entries.find { it.id == id && !it.isFolder }
                e?.type?.let { File(libraryDir, "$id.${it.ext}") }
            },
            pages = { id ->
                val e = published.entries.find { it.id == id && it.type == FileType.PDF }
                val f = e?.let { File(libraryDir, "$id.pdf") }?.takeIf { it.exists() }
                if (e == null || f == null) null else renderer.info(id, f, e.hash ?: "")
            },
            image = { id, name ->
                if (published.entries.any { it.id == id && it.type == FileType.PDF }) renderer.image(id, name) else null
            },
            onStatus = { s ->
                status = s
                statusFile.writeText(linkJson.encodeToString(s))
                _updates.tryEmit(Unit)
            },
        ).also { it.start() }
    }

    @Synchronized
    fun stop() {
        server?.stop()
        server = null
    }

    val running: Boolean get() = server != null

    fun publish(m: Manifest) {
        publishedFile.writeText(linkJson.encodeToString(m))
        published = m
    }

    internal inline fun <reified T> load(f: AtomicFile): T? =
        f.readTextOrNull()?.let { runCatching { linkJson.decodeFromString<T>(it) }.getOrNull() }
}
