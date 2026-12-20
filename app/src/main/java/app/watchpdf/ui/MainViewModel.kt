package app.watchpdf.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.watchpdf.data.FileInspector
import app.watchpdf.data.ItemStore
import app.watchpdf.data.LinkMode
import app.watchpdf.data.Manifest
import app.watchpdf.data.ZeppLink
import app.watchpdf.data.Node
import app.watchpdf.data.SimulatedWatch
import app.watchpdf.data.SyncPlan
import app.watchpdf.data.WatchLink
import app.watchpdf.data.planSync
import app.watchpdf.data.toEntry
import app.watchpdf.data.PhoneHub
import app.watchpdf.data.FileType
import app.watchpdf.data.Settings
import app.watchpdf.data.ThemeMode
import app.watchpdf.data.filesWord
import app.watchpdf.data.subtreeIds
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.UUID

/** Ход выгрузки: 0..1 и подпись. */
data class UploadProgress(val fraction: Float, val text: String)

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val store = ItemStore(app)
    private val files = FileInspector(app)
    private val settings = Settings(app)
    private val fileById: (String) -> java.io.File? = { id ->
        store.nodes.value.find { it.id == id }?.localPath?.let(files::localFile)
    }
    private var watch: WatchLink = makeLink(settings.linkMode)
    private var linkUpdates: Job? = null
    val linkMode: StateFlow<LinkMode> = settings.linkModeFlow

    private fun makeLink(mode: LinkMode): WatchLink =
        if (mode == LinkMode.ZEPP) ZeppLink(getApplication()) else SimulatedWatch(getApplication())

    /** Переключение «Эмуляция / Через Zepp» в меню. */
    fun setLinkMode(mode: LinkMode) {
        if (mode == settings.linkMode) return
        uploadJob?.cancel()
        watch.close()
        settings.linkMode = mode
        if (mode != LinkMode.ZEPP) app.watchpdf.LinkService.stop(getApplication()) // запуск — в MainActivity
        watch = makeLink(mode)
        listenLink()
        viewModelScope.launch { _watch.value = watch.readManifest() }
    }

    private fun listenLink() {
        linkUpdates?.cancel()
        val link = watch
        linkUpdates = viewModelScope.launch {
            link.updates.collect { if (uploadJob?.isActive != true) _watch.value = link.readManifest() }
        }
    }

    override fun onCleared() {
        watch.close()
    }

    val allNodes: StateFlow<List<Node>> = store.nodes
    val theme: StateFlow<ThemeMode> = settings.theme

    /** Открытая папка (null — главный экран). */
    private val _folderId = MutableStateFlow<String?>(null)
    val folderId: StateFlow<String?> = _folderId.asStateFlow()

    /** Содержимое открытой папки: сначала папки, потом файлы, по алфавиту. */
    val current: StateFlow<List<Node>> = combine(store.nodes, _folderId) { nodes, folder ->
        nodes.filter { it.parentId == folder }
            .sortedWith(compareBy<Node>({ !it.isFolder }, { it.name.lowercase() }))
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _selected = MutableStateFlow<Set<String>>(emptySet())
    val selected: StateFlow<Set<String>> = _selected.asStateFlow()

    private val _upload = MutableStateFlow<UploadProgress?>(null)
    val upload: StateFlow<UploadProgress?> = _upload.asStateFlow()
    private var uploadJob: Job? = null

    private val _busy = MutableStateFlow(false)
    /** Идёт копирование добавленных файлов. */
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val _messages = Channel<String>(Channel.BUFFERED)
    val messages = _messages.receiveAsFlow()

    init {
        viewModelScope.launch {
            store.load()
            // отметки ×4 сразу в список для часов (на случай, если их поставили в старой версии)
            runCatching {
                val want = store.nodes.value.filter { it.zoom4 }.map { it.id }.toSet()
                val pub = PhoneHub.published
                if (pub.entries.any { (it.id in want) != it.z4 && it.type == FileType.PDF }) {
                    PhoneHub.publish(pub.copy(entries = pub.entries.map { if (it.type == FileType.PDF) it.copy(z4 = it.id in want) else it }))
                }
            }
            _watch.value = watch.readManifest()
            listenLink()
        }
    }

    // ---------- навигация ----------

    fun openFolder(id: String?) {
        _folderId.value = id
        _selected.value = emptySet()
    }

    /** «Назад»: из папки — в родительскую. false, если уже на главном экране. */
    fun goUp(): Boolean {
        if (_selected.value.isNotEmpty()) { _selected.value = emptySet(); return true }
        val id = _folderId.value ?: return false
        openFolder(store.nodes.value.find { it.id == id }?.parentId)
        return true
    }

    fun pathTo(id: String?): List<Node> {
        val byId = store.nodes.value.associateBy { it.id }
        val out = mutableListOf<Node>()
        var cur = id?.let { byId[it] }
        while (cur != null) { out.add(0, cur); cur = cur.parentId?.let { byId[it] } }
        return out
    }

    // ---------- выбор ----------

    fun toggle(id: String) {
        _selected.value = _selected.value.let { if (id in it) it - id else it + id }
    }

    fun selectAll() {
        val ids = current.value.map { it.id }.toSet()
        _selected.value = if (_selected.value == ids) emptySet() else ids
    }

    fun clearSelection() { _selected.value = emptySet() }

    // ---------- добавление ----------

    fun createFolder(name: String) = launch {
        val clean = name.trim()
        if (clean.isEmpty()) return@launch
        val parent = _folderId.value
        if (current.value.any { it.isFolder && it.name.equals(clean, ignoreCase = true) }) {
            say("Папка «$clean» уже есть"); return@launch
        }
        store.update { it + Node(UUID.randomUUID().toString(), parent, clean, isFolder = true, addedAt = now()) }
    }

    fun addFiles(uris: List<Uri>, fromShare: Boolean = false) = launch {
        val parent = if (fromShare) null else _folderId.value
        var added = 0; var bad = 0
        _busy.value = true
        try {
            for (uri in uris) {
                val info = files.describe(uri)
                val type = info.type
                if (type == null) { bad++; continue }
                val id = UUID.randomUUID().toString()
                // Файл сразу копируется внутрь приложения: так он не потеряется, если исходник переедет,
                // и всё удалится вместе с приложением.
                val (local, hash) = runCatching { files.copyIn(uri, id, type) }.getOrNull() ?: run { bad++; null } ?: continue
                if (store.nodes.value.any { it.parentId == parent && it.hash == hash }) {
                    files.deleteLocal(local); say("«${info.name}» уже есть в этой папке"); continue
                }
                store.update {
                    it + Node(id, parent, info.name, isFolder = false, type = type,
                        size = files.localFile(local).length(), localPath = local, hash = hash, addedAt = now())
                }
                added++
            }
        } finally {
            _busy.value = false
        }
        val parts = buildList {
            if (added > 0) add("Добавлено: ${filesWord(added)}")
            if (bad > 0) add("не PDF/TXT/MD или нет доступа: $bad")
        }
        if (parts.isNotEmpty()) say(parts.joinToString(", "))
    }

    // ---------- часы: выгрузка и синхронизация ----------

    /** Что сейчас на часах (по их последнему списку). */
    private val _watch = MutableStateFlow(Manifest())
    val watchManifest: StateFlow<Manifest> = _watch.asStateFlow()
    val watchTitle: String get() = watch.title

    private val _lastSync = MutableStateFlow(settings.lastSync)
    val lastSync: StateFlow<Long> = _lastSync.asStateFlow()

    /** Сколько изменений ждут синхронизации (файлы к отправке + к удалению). */
    val pendingCount: StateFlow<Int> = combine(store.nodes, _watch) { nodes, w ->
        val plan = planSync(phoneManifest(nodes), w)
        val files = plan.toSend.size + plan.toDelete.size
        if (files == 0 && plan.metaChanged) 1 else files
    }.stateIn(viewModelScope, SharingStarted.Eagerly, 0)

    /** План, который ждёт подтверждения в окне «Синхронизировать». */
    private val _plan = MutableStateFlow<SyncPlan?>(null)
    val plan: StateFlow<SyncPlan?> = _plan.asStateFlow()

    private fun phoneManifest(nodes: List<Node>) =
        Manifest(createdAt = now(), entries = nodes.filter { it.isFolder || it.hash != null }.map { it.toEntry() })

    /** Старые записи из версии 0.2: копируем внутрь и считаем контрольную сумму перед сравнением. */
    private suspend fun prepareLocalCopies() {
        for (n in store.nodes.value.filter { !it.isFolder && it.localPath != null && it.hash == null }) {
            val h = runCatching { files.sha256(n.localPath!!) }.getOrNull() ?: continue
            store.update { l -> l.map { if (it.id == n.id) it.copy(hash = h) else it } }
        }
        for (n in store.nodes.value.filter { !it.isFolder && it.localPath == null && it.sourceUri != null }) {
            val res = runCatching { files.copyIn(Uri.parse(n.sourceUri), n.id, n.type!!) }.getOrNull() ?: continue
            files.releasePermission(Uri.parse(n.sourceUri))
            store.update { l -> l.map { if (it.id == n.id) it.copy(localPath = res.first, hash = res.second, sourceUri = null) else it } }
        }
    }

    /** «⟳ Синхронизировать»: собрать список, сравнить со списком часов и показать, что изменится. */
    fun prepareSync() = launch {
        if (uploadJob?.isActive == true) return@launch
        _upload.value = UploadProgress(0f, "Сканирую…")
        try {
            prepareLocalCopies()
            _watch.value = watch.readManifest()
            val plan = planSync(phoneManifest(store.nodes.value), _watch.value)
            if (plan.isEmpty) { markSynced(); say("Всё уже синхронизировано") } else _plan.value = plan
        } finally {
            _upload.value = null
        }
    }

    fun dismissPlan() { _plan.value = null }

    fun runPlan() {
        val plan = _plan.value ?: return
        _plan.value = null
        transfer(plan)
    }

    /** «Выгрузить»: отправить на часы все файлы заново, лишнее на часах удалить. */
    fun uploadAll() {
        if (uploadJob?.isActive == true) return
        viewModelScope.launch {
            prepareLocalCopies()
            _watch.value = watch.readManifest()
            val plan = planSync(phoneManifest(store.nodes.value), _watch.value, full = true)
            if (plan.toSend.isEmpty() && plan.toDelete.isEmpty()) say("Нечего выгружать") else transfer(plan, full = true)
        }
    }

    private fun transfer(plan: SyncPlan, full: Boolean = false) {
        if (uploadJob?.isActive == true) return
        uploadJob = viewModelScope.launch {
            val byId = store.nodes.value.associateBy { it.id }
            try {
                val failed = watch.apply(plan, full, { id -> byId[id]?.localPath?.let(files::localFile) }) { f, label ->
                    _upload.value = UploadProgress(f.coerceIn(0f, 1f), label)
                }
                if (failed == 0) markSynced()
                _watch.value = watch.readManifest()
                _upload.value = UploadProgress(1f, "Готово")
                say(
                    if (failed == 0) buildList {
                        if (plan.toSend.isNotEmpty()) add("отправлено: ${filesWord(plan.toSend.size)}")
                        if (plan.toDelete.isNotEmpty()) add("удалено с часов: ${plan.toDelete.size}")
                        if (isEmpty()) add("список на часах обновлён")
                    }.joinToString(", ").replaceFirstChar { it.uppercase() }
                    else "Не удалось отправить: $failed. Нажмите ⟳ ещё раз."
                )
                kotlinx.coroutines.delay(600)
            } finally {
                _upload.value = null // сразу, даже если «Стоп»: иначе полоска зависает
                kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { _watch.value = watch.readManifest() }
            }
        }
    }

    private fun markSynced() {
        settings.lastSync = now()
        _lastSync.value = settings.lastSync
    }

    fun cancelUpload() { uploadJob?.cancel() }

    // ---------- действия меню ----------

    fun rename(id: String, newName: String) = launch {
        val clean = newName.trim()
        if (clean.isEmpty()) return@launch
        store.update { list -> list.map { if (it.id == id) it.copy(name = clean) else it } }
        _selected.value = emptySet()
    }

    /** Включает или выключает заранее загружаемое ×4 у выбранных PDF (и PDF внутри выбранных папок). */
    fun setZoom4(on: Boolean) = launch {
        val ids = store.nodes.value.subtreeIds(_selected.value)
        store.update { list -> list.map { if (it.id in ids && it.type == FileType.PDF) it.copy(zoom4 = on) else it } }
        _selected.value = emptySet()
        // Сразу в список для часов: синхронизация файлов для этого не нужна, часы увидят отметку
        // при следующей сверке (сами, раз в 30 с, или по кнопке ⟳) и начнут загружать ×4.
        runCatching {
            val pub = PhoneHub.published
            if (pub.entries.any { it.id in ids }) {
                PhoneHub.publish(pub.copy(entries = pub.entries.map { if (it.id in ids && it.type == FileType.PDF) it.copy(z4 = on) else it }))
            }
        }
        say(if (on) "×4 начнёт загружаться на часы в течение 30 с, если coffeePDF на них открыт. Прогресс — в списке на часах" else "×4 убран с часов")
    }

    /** null — среди выбранного нет PDF; иначе true, если у всех выбранных PDF ×4 уже включён. */
    fun zoom4State(selected: Set<String>): Boolean? {
        val ids = store.nodes.value.subtreeIds(selected)
        val pdfs = store.nodes.value.filter { it.id in ids && it.type == FileType.PDF }
        return if (pdfs.isEmpty()) null else pdfs.all { it.zoom4 }
    }

    fun deleteSelected() = launch {
        val ids = store.nodes.value.subtreeIds(_selected.value)
        val gone = store.nodes.value.filter { it.id in ids }
        store.update { list -> list.filterNot { it.id in ids } }
        gone.forEach { n ->
            n.localPath?.let(files::deleteLocal)
            java.io.File(getApplication<Application>().filesDir, "pages/${n.id}").deleteRecursively() // картинки страниц PDF
            n.sourceUri?.let { files.releasePermission(Uri.parse(it)) }
        }
        _selected.value = emptySet()
        val count = gone.count { !it.isFolder }
        say("Удалено: ${filesWord(count)}" + if (gone.any { it.isFolder }) " (вместе с папками)" else "")
    }

    /** Папки, куда можно переместить выбранное: нельзя в саму себя и в свои подпапки. */
    fun moveTargets(): List<Node> {
        val blocked = store.nodes.value.subtreeIds(_selected.value)
        return store.nodes.value.filter { it.isFolder && it.id !in blocked }
            .sortedBy { pathTo(it.id).joinToString("/") { p -> p.name.lowercase() } }
    }

    fun moveSelected(target: String?) = launch {
        val ids = _selected.value
        store.update { list -> list.map { if (it.id in ids) it.copy(parentId = target) else it } }
        _selected.value = emptySet()
        say("Перемещено: ${ids.size}")
    }

    fun setTheme(mode: ThemeMode) = settings.setTheme(mode)

    fun localUri(node: Node): Uri? =
        node.localPath?.let(files::localUri) ?: node.sourceUri?.let(Uri::parse)

    private fun now() = System.currentTimeMillis()
    private fun say(text: String) { _messages.trySend(text) }
    private fun launch(block: suspend () -> Unit) = viewModelScope.launch {
        try { block() } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            say("Ошибка: ${e.message ?: e.javaClass.simpleName}")
        }
    }
}
