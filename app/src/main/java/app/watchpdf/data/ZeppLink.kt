package app.watchpdf.data

import android.content.Context
import android.util.AtomicFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.io.File

/** Что часы сообщили о себе через side service: какие файлы (id → SHA-256) у них лежат. */
@Serializable
data class WatchStatus(val have: Map<String, String> = emptyMap(), val at: Long = 0)

/**
 * Настоящие часы через приложение Zepp. Телефон не толкает файлы сам: он публикует список
 * на локальном сервере ([PhoneServer]), а мини-приложение coffeePDF на часах при открытии просит
 * свой side service (внутри Zepp) забрать список и недостающие файлы. О том, что уже на часах,
 * side service сообщает обратно (POST /status).
 */
class ZeppLink(context: Context) : WatchLink {
    init {
        // Сервер держит LinkService; здесь только на случай, если сервис ещё не успел стартовать.
        PhoneHub.start(context)
    }

    override val updates: SharedFlow<Unit> = PhoneHub.updates
    override val title = "Часы (через Zepp)"

    private val published get() = PhoneHub.published
    private val status get() = PhoneHub.status
    private val knownFile get() = PhoneHub.knownFile
    private inline fun <reified T> load(f: AtomicFile): T? = PhoneHub.load(f)

    /**
     * Состояние часов в виде списка. Если часы получили всё из опубликованного — это опубликованный
     * список целиком (с папками и названиями), иначе — только файлы, которые у них есть.
     */
    override suspend fun readManifest(): Manifest = withContext(Dispatchers.IO) {
        val have = status.have
        val pubFiles = published.entries.filter { !it.isFolder }
        val complete = published.createdAt > 0 && status.at >= published.createdAt &&
            pubFiles.all { have[it.id] == it.hash } && have.keys.all { id -> pubFiles.any { it.id == id } }
        if (complete) return@withContext published
        val known = (load<Manifest>(knownFile)?.entries ?: emptyList()).associateBy { it.id }
        Manifest(entries = have.map { (id, hash) ->
            (known[id] ?: ManifestEntry(id, null, "файл $id", false)).copy(hash = hash)
        })
    }

    override suspend fun apply(
        plan: SyncPlan, full: Boolean, fileOf: (String) -> File?, progress: (Float, String) -> Unit,
    ): Int {
        val target = plan.target.copy(createdAt = System.currentTimeMillis(), resend = if (full) System.currentTimeMillis() else 0)
        withContext(Dispatchers.IO) {
            val known = (load<Manifest>(knownFile)?.entries ?: emptyList()).associateBy { it.id } +
                target.entries.associateBy { it.id }
            knownFile.writeText(linkJson.encodeToString(Manifest(entries = known.values.toList())))
            PhoneHub.publish(target)
        }
        val files = target.entries.filter { !it.isFolder }
        val total = files.sumOf { it.size }.coerceAtLeast(1).toFloat()
        // Ждём, пока часы заберут список и файлы. «Стоп» прерывает ожидание, но список остаётся
        // опубликованным: часы заберут его при следующем открытии coffeePDF.
        updates.onStart { emit(Unit) }.first {
            val s = status
            val got = files.filter { s.have[it.id] == it.hash }
            val extra = s.have.keys.count { id -> files.none { it.id == id } }
            val fresh = s.at >= target.createdAt
            val label = when {
                !fresh -> "Откройте coffeePDF на часах — телефон ждёт"
                else -> "Часы получили ${got.size} из ${files.size}" + if (extra > 0) ", удаляют: $extra" else ""
            }
            progress(if (fresh) got.sumOf { it.size } / total else 0f, label)
            fresh && got.size == files.size && extra == 0
        }
        return 0
    }

    override fun close() = Unit // сервер живёт в LinkService, пока выбран режим «Через Zepp»
}
