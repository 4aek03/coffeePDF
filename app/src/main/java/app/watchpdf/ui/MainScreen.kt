package app.watchpdf.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.ui.draw.blur
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Article
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.NoteAdd
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.watchpdf.data.FileType
import app.watchpdf.data.Node
import app.watchpdf.data.filesWord
import app.watchpdf.data.formatSize
import kotlinx.coroutines.launch

private val PICK_TYPES = arrayOf("application/pdf", "text/plain", "text/markdown", "text/x-markdown", "application/octet-stream")

/** Какой диалог сейчас открыт. */
private enum class DialogKind { NONE, NEW_FOLDER, RENAME, DELETE, MOVE }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(vm: MainViewModel) {
    val items by vm.current.collectAsStateWithLifecycle()
    val all by vm.allNodes.collectAsStateWithLifecycle()
    val folderId by vm.folderId.collectAsStateWithLifecycle()
    val selected by vm.selected.collectAsStateWithLifecycle()
    val upload by vm.upload.collectAsStateWithLifecycle()
    val pending by vm.pendingCount.collectAsStateWithLifecycle()
    val theme by vm.theme.collectAsStateWithLifecycle()
    val watch by vm.watchManifest.collectAsStateWithLifecycle()
    val lastSync by vm.lastSync.collectAsStateWithLifecycle()
    val plan by vm.plan.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val link by vm.linkMode.collectAsStateWithLifecycle()
    val onWatch = remember(watch) { watch.entries.filter { !it.isFolder }.associate { it.id to it.hash } }
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    var showAdd by rememberSaveable { mutableStateOf(false) }
    var showMenu by rememberSaveable { mutableStateOf(false) }
    var dialog by rememberSaveable { mutableStateOf(DialogKind.NONE) }

    val pickFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) vm.addFiles(uris)
    }

    LaunchedEffect(Unit) { vm.messages.collect { scope.launch { snackbar.showSnackbar(it) } } }
    BackHandler(enabled = showMenu || selected.isNotEmpty() || folderId != null) {
        if (showMenu) showMenu = false else vm.goUp()
    }

    val folderName = all.find { it.id == folderId }?.name
    val selecting = selected.isNotEmpty()

    // Под полупрозрачным меню экран размывается, чтобы текст меню читался (Android 12+).
    val blur by animateDpAsState(if (showMenu) 18.dp else 0.dp, label = "blur")
    Box(Modifier.fillMaxSize()) {
        Scaffold(
            modifier = Modifier.blur(blur),
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            when {
                                selecting -> "Выбрано: ${selected.size}"
                                folderName != null -> folderName
                                else -> "coffeePDF"
                            },
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    },
                    navigationIcon = {
                        when {
                            selecting -> IconButton(onClick = vm::clearSelection) {
                                Icon(Icons.Filled.Close, contentDescription = "Снять выделение")
                            }
                            folderId != null -> IconButton(onClick = { vm.goUp() }) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Назад")
                            }
                        }
                    },
                    actions = {
                        IconButton(onClick = { showMenu = true }) {
                            Icon(Icons.Filled.Menu, contentDescription = "Меню")
                        }
                    },
                )
            },
            snackbarHost = { SnackbarHost(snackbar) },
            bottomBar = {
                BottomPanel(
                    upload = upload,
                    pending = pending,
                    status = syncStatus(if (link == app.watchpdf.data.LinkMode.ZEPP) "Часы (через Zepp)" else "Часы (эмуляция)", onWatch.size, lastSync, pending),
                    onAdd = { showAdd = true },
                    onUpload = vm::uploadAll,
                    onSync = { vm.prepareSync() },
                    onCancel = vm::cancelUpload,
                )
            },
        ) { padding ->
            Box(Modifier.padding(padding).fillMaxSize()) {
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().align(Alignment.TopCenter))
                if (items.isEmpty()) {
                    Text(
                        "Здесь пока ничего нет",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.align(Alignment.Center).padding(32.dp),
                    )
                } else {
                    LazyColumn(contentPadding = PaddingValues(vertical = 8.dp)) {
                        items(items, key = { it.id }) { node ->
                            NodeRow(
                                node = node,
                                childCount = if (node.isFolder) all.count { it.parentId == node.id } else 0,
                                onWatch = !node.isFolder && node.hash != null && onWatch[node.id] == node.hash,
                                checked = node.id in selected,
                                onCheck = { vm.toggle(node.id) },
                                onClick = {
                                    when {
                                        selecting -> vm.toggle(node.id)
                                        node.isFolder -> vm.openFolder(node.id)
                                        else -> vm.localUri(node)?.let { openFile(context, it) }
                                    }
                                },
                                modifier = Modifier.animateItem(),
                            )
                        }
                    }
                }
            }
        }

        MenuPanel(
            visible = showMenu,
            selectedCount = selected.size,
            allSelected = items.isNotEmpty() && selected.size == items.size,
            hasItems = items.isNotEmpty(),
            theme = theme,
            link = link,
            onLink = vm::setLinkMode,
            onDismiss = { showMenu = false },
            onSelectAll = { vm.selectAll() },
            onRename = { showMenu = false; dialog = DialogKind.RENAME },
            onMove = { showMenu = false; dialog = DialogKind.MOVE },
            onDelete = { showMenu = false; dialog = DialogKind.DELETE },
            onTheme = vm::setTheme,
            zoom4 = null, // ×4 теперь загружается для всех PDF — пункт меню не нужен
            onZoom4 = { showMenu = false; vm.setZoom4(it) },
        )
    }

    if (showAdd) {
        ModalBottomSheet(onDismissRequest = { showAdd = false }) {
            SheetAction(Icons.Outlined.CreateNewFolder, "Создать папку") {
                showAdd = false; dialog = DialogKind.NEW_FOLDER
            }
            SheetAction(Icons.Outlined.NoteAdd, "Добавить файл", "PDF, TXT или MD, можно несколько") {
                showAdd = false; pickFiles.launch(PICK_TYPES)
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    when (dialog) {
        DialogKind.NEW_FOLDER -> NameDialog("Новая папка", "", "Создать",
            onDismiss = { dialog = DialogKind.NONE }) { vm.createFolder(it); dialog = DialogKind.NONE }
        DialogKind.RENAME -> {
            val node = all.find { it.id == selected.singleOrNull() }
            if (node == null) dialog = DialogKind.NONE
            else NameDialog("Переименовать", node.name, "Сохранить",
                onDismiss = { dialog = DialogKind.NONE }) { vm.rename(node.id, it); dialog = DialogKind.NONE }
        }
        DialogKind.DELETE -> DeleteDialog(all.filter { it.id in selected },
            onDismiss = { dialog = DialogKind.NONE }) { vm.deleteSelected(); dialog = DialogKind.NONE }
        DialogKind.MOVE -> MoveDialog(
            targets = vm.moveTargets(),
            pathOf = { id -> vm.pathTo(id).joinToString(" / ") { it.name } },
            current = folderId,
            onDismiss = { dialog = DialogKind.NONE },
        ) { vm.moveSelected(it); dialog = DialogKind.NONE }
        DialogKind.NONE -> Unit
    }
    plan?.let { SyncDialog(it, onDismiss = vm::dismissPlan, onConfirm = vm::runPlan) }
}

private fun syncStatus(title: String, files: Int, lastSync: Long, pending: Int): String {
    val time = if (lastSync == 0L) "ещё не синхронизировались" else "синхр. " +
        java.text.SimpleDateFormat("d MMM, HH:mm", java.util.Locale("ru")).format(java.util.Date(lastSync))
    val changes = if (pending > 0) " · изменений: $pending" else ""
    return "$title: ${filesWord(files)} · $time$changes"
}

@Composable
private fun BottomPanel(
    upload: UploadProgress?,
    pending: Int,
    status: String,
    onAdd: () -> Unit,
    onUpload: () -> Unit,
    onSync: () -> Unit,
    onCancel: () -> Unit,
) {
    Surface(tonalElevation = 3.dp) {
        Column(Modifier.navigationBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp)) {
            AnimatedVisibility(upload != null) {
                val u = upload ?: UploadProgress(0f, "")
                Column(Modifier.padding(bottom = 12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${(u.fraction * 100).toInt()}%", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.width(12.dp))
                        Text(u.text, style = MaterialTheme.typography.bodySmall, maxLines = 1,
                            overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        TextButton(onClick = onCancel) { Text("Стоп") }
                    }
                    LinearProgressIndicator(progress = { u.fraction }, modifier = Modifier.fillMaxWidth())
                }
            }
            if (upload == null) {
                Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 8.dp, bottom = 8.dp))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = onAdd, modifier = Modifier.weight(0.8f).height(56.dp), shape = RoundedCornerShape(28.dp)) {
                    Icon(Icons.Filled.Add, contentDescription = "Добавить", modifier = Modifier.size(28.dp))
                }
                FilledTonalButton(
                    onClick = onUpload,
                    enabled = upload == null,
                    modifier = Modifier.weight(1.3f).height(56.dp),
                    shape = RoundedCornerShape(28.dp),
                ) {
                    Icon(Icons.Outlined.CloudUpload, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Выгрузить", maxLines = 1)
                }
                FilledTonalButton(
                    onClick = onSync,
                    enabled = upload == null,
                    modifier = Modifier.weight(0.8f).height(56.dp),
                    shape = RoundedCornerShape(28.dp),
                    contentPadding = PaddingValues(0.dp),
                ) {
                    BadgedBox(badge = { if (pending > 0) Badge { Text("$pending") } }) {
                        Icon(Icons.Outlined.Sync, contentDescription = "Синхронизировать", modifier = Modifier.size(26.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun SheetAction(icon: ImageVector, title: String, subtitle: String? = null, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = subtitle?.let { { Text(it) } },
        leadingContent = { Icon(icon, contentDescription = null) },
        colors = ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
        modifier = Modifier.combinedClickableCompat(onClick).padding(horizontal = 8.dp),
    )
}

@OptIn(ExperimentalFoundationApi::class)
private fun Modifier.combinedClickableCompat(onClick: () -> Unit, onLong: (() -> Unit)? = null) =
    combinedClickable(onClick = onClick, onLongClick = onLong)

@Composable
private fun NodeRow(
    node: Node,
    childCount: Int,
    onWatch: Boolean,
    checked: Boolean,
    onCheck: () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val details = if (node.isFolder) "Элементов: $childCount"
    else "${node.type?.label} · ${formatSize(node.size)} · " + if (onWatch) "на часах" else "не на часах"
    ListItem(
        headlineContent = { Text(node.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        supportingContent = { Text(details) },
        leadingContent = {
            Icon(
                when {
                    node.isFolder -> Icons.Outlined.Folder
                    node.type == FileType.PDF -> Icons.Outlined.PictureAsPdf
                    else -> Icons.AutoMirrored.Outlined.Article
                },
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(32.dp),
            )
        },
        trailingContent = { Checkbox(checked = checked, onCheckedChange = { onCheck() }) },
        colors = if (checked) ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
        else ListItemDefaults.colors(),
        modifier = modifier.combinedClickableCompat(onClick, onCheck),
    )
}

private fun openFile(context: Context, uri: android.net.Uri) {
    val type = context.contentResolver.getType(uri) ?: "*/*"
    val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, type)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
    } catch (_: SecurityException) {
    }
}
