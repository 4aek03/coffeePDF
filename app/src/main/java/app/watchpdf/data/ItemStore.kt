package app.watchpdf.data

import android.content.Context
import android.util.AtomicFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File

/** Библиотека приложения (папки и файлы). Хранится в library.json во внутренней памяти. */
class ItemStore(context: Context) {
    private val file = AtomicFile(File(context.filesDir, "library.json"))
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val mutex = Mutex()
    private val _nodes = MutableStateFlow<List<Node>>(emptyList())
    val nodes: StateFlow<List<Node>> = _nodes.asStateFlow()

    suspend fun load() = withContext(Dispatchers.IO) {
        mutex.withLock {
            _nodes.value = runCatching {
                json.decodeFromString<List<Node>>(file.readFully().decodeToString())
            }.getOrDefault(emptyList())
        }
    }

    suspend fun update(transform: (List<Node>) -> List<Node>) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val next = transform(_nodes.value)
            if (next == _nodes.value) return@withLock
            val out = file.startWrite()
            try {
                out.write(json.encodeToString(next).encodeToByteArray())
                file.finishWrite(out)
            } catch (e: Exception) {
                file.failWrite(out)
                throw e
            }
            _nodes.value = next
        }
    }
}

/** Все потомки папки (рекурсивно), включая её саму. */
fun List<Node>.subtreeIds(rootIds: Collection<String>): Set<String> {
    val byParent = groupBy { it.parentId }
    val out = mutableSetOf<String>()
    val stack = ArrayDeque(rootIds)
    while (stack.isNotEmpty()) {
        val id = stack.removeLast()
        if (out.add(id)) byParent[id]?.forEach { stack.addLast(it.id) }
    }
    return out
}
