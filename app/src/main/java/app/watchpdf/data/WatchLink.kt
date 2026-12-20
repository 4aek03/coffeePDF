package app.watchpdf.data

import android.content.Context
import android.util.AtomicFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File
import kotlin.coroutines.coroutineContext

/** Как телефон связан с часами. */
enum class LinkMode(val label: String) { SIMULATED("Эмуляция"), ZEPP("Через Zepp") }

/** Канал до часов. Экран и синхронизация не знают, эмуляция это или настоящие часы через Zepp. */
interface WatchLink {
    val title: String
    /** Срабатывает, когда часы сами сообщили о своём состоянии (не во время [apply]). */
    val updates: Flow<Unit> get() = emptyFlow()
    suspend fun readManifest(): Manifest
    /**
     * Привести часы к [plan]. [fileOf] даёт локальный файл по id, [progress] — доля 0..1 и подпись.
     * Возвращает число файлов, которые не удалось передать.
     */
    suspend fun apply(plan: SyncPlan, full: Boolean, fileOf: (String) -> File?, progress: (Float, String) -> Unit): Int
    fun close() {}
}

internal val linkJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }

internal fun AtomicFile.writeText(text: String) {
    val out = startWrite()
    try {
        out.write(text.encodeToByteArray())
        finishWrite(out)
    } catch (e: Exception) {
        failWrite(out)
        throw e
    }
}

internal fun AtomicFile.readTextOrNull(): String? = runCatching { readFully().decodeToString() }.getOrNull()

/**
 * «Часы» внутри приложения (папка watch-sim): проверка синхронизации без настоящих часов.
 * Удаляется вместе с приложением.
 */
class SimulatedWatch(context: Context) : WatchLink {
    private val dir = File(context.filesDir, "watch-sim").apply { mkdirs() }
    private val manifestFile = AtomicFile(File(dir, "manifest.json"))

    override val title = "Часы (эмуляция)"

    override suspend fun readManifest(): Manifest = withContext(Dispatchers.IO) {
        manifestFile.readTextOrNull()?.let { runCatching { linkJson.decodeFromString<Manifest>(it) }.getOrNull() } ?: Manifest()
    }

    override suspend fun apply(
        plan: SyncPlan, full: Boolean, fileOf: (String) -> File?, progress: (Float, String) -> Unit,
    ): Int {
        val total = (plan.bytes + plan.toDelete.size).coerceAtLeast(1).toFloat()
        var done = 0L
        var failed = 0
        for (e in plan.toDelete) {
            progress(done / total, "Удаляю с часов: ${e.name}")
            withContext(Dispatchers.IO) {
                File(dir, e.id).delete()
                val m = readManifest()
                write(m.copy(entries = m.entries.filterNot { it.id == e.id }))
            }
            done += 1
        }
        for ((i, e) in plan.toSend.withIndex()) {
            val label = "${i + 1} из ${plan.toSend.size}: ${e.name}"
            progress(done / total, label)
            val src = fileOf(e.id)
            if (src == null) { failed++; done += e.size; continue }
            withContext(Dispatchers.IO) {
                File(dir, e.id).outputStream().use { out ->
                    src.inputStream().use { input ->
                        val buf = ByteArray(16 * 1024)
                        while (true) {
                            coroutineContext.ensureActive()
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            done += n
                            progress((done / total).coerceAtMost(1f), label)
                        }
                    }
                }
                // Промежуточный список: если прервать, переданное не пойдёт повторно.
                val m = readManifest()
                write(m.copy(entries = m.entries.filterNot { it.id == e.id } + e))
            }
        }
        if (failed == 0) withContext(Dispatchers.IO) { write(plan.target) }
        return failed
    }

    private fun write(m: Manifest) = manifestFile.writeText(linkJson.encodeToString(m))
}
