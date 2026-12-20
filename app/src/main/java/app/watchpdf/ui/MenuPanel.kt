package app.watchpdf.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.ZoomIn
import androidx.compose.material.icons.outlined.DriveFileMove
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.Watch
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import app.watchpdf.data.LinkMode
import app.watchpdf.data.ThemeMode

/**
 * Меню «☰»: большая полупрозрачная панель, выезжает сверху на ~60% экрана.
 * Действия с выбранным (переименовать — только для одного) и настройки темы прямо здесь, без отдельного окна.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MenuPanel(
    visible: Boolean,
    selectedCount: Int,
    allSelected: Boolean,
    hasItems: Boolean,
    theme: ThemeMode,
    link: LinkMode,
    onLink: (LinkMode) -> Unit,
    onDismiss: () -> Unit,
    onSelectAll: () -> Unit,
    onRename: () -> Unit,
    onMove: () -> Unit,
    onDelete: () -> Unit,
    onTheme: (ThemeMode) -> Unit,
    zoom4: Boolean? = null,
    onZoom4: (Boolean) -> Unit = {},
) {
    AnimatedVisibility(visible, enter = fadeIn(), exit = fadeOut()) {
        Box(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f))
                .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onDismiss)
        )
    }
    AnimatedVisibility(
        visible,
        enter = slideInVertically { -it } + fadeIn(),
        exit = slideOutVertically { -it } + fadeOut(),
    ) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.82f),
            shape = RoundedCornerShape(bottomStart = 28.dp, bottomEnd = 28.dp),
            tonalElevation = 6.dp,
            modifier = Modifier.fillMaxWidth().fillMaxHeight(0.72f),
        ) {
            Column(Modifier.statusBarsPadding().verticalScroll(rememberScrollState())) {
                Row(Modifier.padding(start = 24.dp, end = 8.dp, top = 8.dp)) {
                    Text(
                        if (selectedCount > 0) "Выбрано: $selectedCount" else "Меню",
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.weight(1f).padding(top = 12.dp),
                    )
                    IconButton(onClick = onDismiss) { Icon(Icons.Filled.Close, contentDescription = "Закрыть") }
                }
                if (hasItems) {
                    MenuItem(Icons.Outlined.SelectAll, if (allSelected) "Снять выделение" else "Выделить все", onSelectAll)
                }
                if (selectedCount == 1) MenuItem(Icons.Outlined.DriveFileRenameOutline, "Переименовать", onRename)
                if (selectedCount > 0) {
                    if (zoom4 != null) {
                        MenuItem(Icons.Outlined.ZoomIn, if (zoom4) "Не загружать ×4 на часы" else "Загрузить ×4 на часы", { onZoom4(!zoom4) })
                    }
                    MenuItem(Icons.Outlined.DriveFileMove, "Переместить", onMove)
                    MenuItem(Icons.Outlined.Delete, "Удалить", onDelete, danger = true)
                }
                if (!hasItems || selectedCount == 0) {
                    Text(
                        if (hasItems) "Отметьте галочкой файлы или папки, чтобы переименовать, переместить или удалить их."
                        else "Добавьте файлы кнопкой «+».",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                    )
                }
                HorizontalDivider(Modifier.padding(vertical = 8.dp, horizontal = 16.dp))
                ListItem(
                    headlineContent = { Text("Настройки · Тема") },
                    leadingContent = { Icon(Icons.Outlined.Palette, contentDescription = null) },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                )
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
                    ThemeMode.entries.forEachIndexed { i, mode ->
                        SegmentedButton(
                            selected = theme == mode,
                            onClick = { onTheme(mode) },
                            shape = SegmentedButtonDefaults.itemShape(i, ThemeMode.entries.size),
                        ) { Text(mode.label) }
                    }
                }
                ListItem(
                    headlineContent = { Text("Связь с часами") },
                    supportingContent = {
                        Text(
                            if (link == LinkMode.ZEPP) "Откройте coffeePDF на часах: они заберут список через приложение Zepp."
                            else "Часы эмулируются внутри приложения, для проверки без часов."
                        )
                    },
                    leadingContent = { Icon(Icons.Outlined.Watch, contentDescription = null) },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                )
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
                    LinkMode.entries.forEachIndexed { i, mode ->
                        SegmentedButton(
                            selected = link == mode,
                            onClick = { onLink(mode) },
                            shape = SegmentedButtonDefaults.itemShape(i, LinkMode.entries.size),
                        ) { Text(mode.label) }
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

@Composable
private fun MenuItem(icon: ImageVector, text: String, onClick: () -> Unit, danger: Boolean = false) {
    val color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
    ListItem(
        headlineContent = { Text(text, color = color) },
        leadingContent = { Icon(icon, contentDescription = null, tint = color) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.clickable(onClick = onClick).padding(horizontal = 8.dp),
    )
}
