package app.watchpdf.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import app.watchpdf.data.Node

@Composable
fun NameDialog(title: String, initial: String, confirm: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    // У файла выделяем имя без расширения, чтобы его было удобно заменить.
    val end = initial.lastIndexOf('.').takeIf { it > 0 } ?: initial.length
    var value by remember { mutableStateOf(TextFieldValue(initial, TextRange(0, end))) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(value, { value = it }, singleLine = true, label = { Text("Название") },
                modifier = Modifier.focusRequester(focus))
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(value.text) }, enabled = value.text.isNotBlank()) { Text(confirm) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

@Composable
fun DeleteDialog(nodes: List<Node>, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    val what = nodes.singleOrNull()?.let { "«${it.name}»" } ?: "выбранное (${nodes.size})"
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Удалить $what?") },
        text = {
            Text(
                if (nodes.any { it.isFolder }) "Папки удалятся вместе со всем содержимым. Исходные файлы на телефоне останутся."
                else "Файлы удалятся из приложения. Исходные файлы на телефоне останутся."
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm) { Text("Удалить", color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

@Composable
fun MoveDialog(
    targets: List<Node>,
    pathOf: (String) -> String,
    current: String?,
    onDismiss: () -> Unit,
    onMove: (String?) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Переместить в…") },
        text = {
            Column(Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState())) {
                Target(Icons.Outlined.Home, "Главная", enabled = current != null) { onMove(null) }
                targets.forEach { t ->
                    Target(Icons.Outlined.Folder, pathOf(t.id), enabled = t.id != current) { onMove(t.id) }
                }
                if (targets.isEmpty()) {
                    Text("Других папок нет. Создайте папку кнопкой «+».", style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

@Composable
private fun Target(icon: androidx.compose.ui.graphics.vector.ImageVector, name: String, enabled: Boolean, onClick: () -> Unit) {
    ListItem(
        headlineContent = {
            Text(name, color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline)
        },
        supportingContent = if (!enabled) ({ Text("здесь сейчас") }) else null,
        leadingContent = { Icon(icon, contentDescription = null) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = if (enabled) Modifier.clickable(onClick = onClick) else Modifier,
    )
}


/** Что изменится на часах после синхронизации. */
@Composable
fun SyncDialog(plan: app.watchpdf.data.SyncPlan, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(androidx.compose.material.icons.Icons.Outlined.Sync, contentDescription = null) },
        title = { Text("Синхронизировать с часами?") },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                if (plan.toSend.isNotEmpty()) {
                    Text("Добавить на часы: ${app.watchpdf.data.filesWord(plan.toSend.size)} (${app.watchpdf.data.formatSize(plan.bytes)})",
                        style = MaterialTheme.typography.titleSmall)
                    plan.toSend.take(8).forEach { Text("  + ${it.name}", style = MaterialTheme.typography.bodySmall) }
                    if (plan.toSend.size > 8) Text("  …и ещё ${plan.toSend.size - 8}", style = MaterialTheme.typography.bodySmall)
                }
                if (plan.toDelete.isNotEmpty()) {
                    Text("Удалить с часов: ${app.watchpdf.data.filesWord(plan.toDelete.size)}",
                        style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.error)
                    plan.toDelete.take(8).forEach { Text("  − ${it.name}", style = MaterialTheme.typography.bodySmall) }
                    if (plan.toDelete.size > 8) Text("  …и ещё ${plan.toDelete.size - 8}", style = MaterialTheme.typography.bodySmall)
                }
                if (plan.toSend.isEmpty() && plan.toDelete.isEmpty()) {
                    Text("Файлы те же, обновятся только названия и папки.")
                }
                if (plan.unchanged > 0) {
                    Text("Без изменений: ${app.watchpdf.data.filesWord(plan.unchanged)}",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text("Синхронизировать") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}
