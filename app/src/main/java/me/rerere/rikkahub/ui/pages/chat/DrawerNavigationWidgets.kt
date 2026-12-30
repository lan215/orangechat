/*
 * 西瓜瓣 WatermelonChat
 * 衍生自 RikkaHub (https://github.com/rikkahub/rikkahub)，原作者 RE
 * 本项目基于 GNU AGPL v3 开源，详见根目录 LICENSE 文件
 */

package me.rerere.rikkahub.ui.pages.chat

import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import me.rerere.rikkahub.ui.theme.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Delete01
import me.rerere.hugeicons.stroke.Folder01
import me.rerere.hugeicons.stroke.FolderAdd
import me.rerere.hugeicons.stroke.PencilEdit01
import me.rerere.hugeicons.stroke.Search01
import me.rerere.hugeicons.stroke.TransactionHistory
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.datastore.DisplayMaterialMode
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Folder
import me.rerere.rikkahub.ui.components.ui.MaterialGlassLayers
import me.rerere.rikkahub.ui.components.ui.Tooltip
import me.rerere.rikkahub.ui.components.ui.UIAvatar
import me.rerere.rikkahub.ui.context.Navigator
import me.rerere.rikkahub.ui.theme.LocalPackageSurfaceTokens
import me.rerere.rikkahub.ui.theme.cardBorderStrokeColor
import me.rerere.rikkahub.ui.theme.materialModeBorderStroke
import me.rerere.rikkahub.ui.theme.packageCardBackground
import me.rerere.rikkahub.ui.theme.packageSelectedColor

internal enum class DrawerSection {
    CHATS,
    PLUGINS,
}

@Composable
internal fun DrawerActions(
    navController: Navigator,
    drawerItemAlpha: Float = 1f,
    materialMode: DisplayMaterialMode,
) {
    Column {
        DrawerItemSurface(
            onClick = { navController.navigate(Screen.MessageSearch) },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            drawerItemAlpha = drawerItemAlpha,
            materialMode = materialMode,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(
                    imageVector = HugeIcons.Search01,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = stringResource(R.string.chat_page_search_chats),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }

        DrawerItemSurface(
            onClick = { navController.navigate(Screen.History) },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            drawerItemAlpha = drawerItemAlpha,
            materialMode = materialMode,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(
                    imageVector = HugeIcons.TransactionHistory,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = stringResource(R.string.chat_page_history),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

@Composable
internal fun DrawerItemSurface(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape,
    color: Color,
    drawerItemAlpha: Float,
    materialMode: DisplayMaterialMode,
    usePackageSurface: Boolean = true,
    content: @Composable () -> Unit,
) {
    val packageSurfaces = LocalPackageSurfaceTokens.current
    val contentColor = MaterialTheme.colorScheme.onSurface
    val baseColor = if (usePackageSurface) {
        packageCardBackground(color)
    } else {
        color
    }
    val backgroundColor = when (materialMode) {
        DisplayMaterialMode.FLAT,
        DisplayMaterialMode.FOLLOW_THEME -> baseColor

        DisplayMaterialMode.TRANSLUCENT,
        DisplayMaterialMode.GLASS -> baseColor.copy(alpha = drawerItemAlpha)
    }
    val packageBorder = packageSurfaces?.cardBorderStrokeColor()
        ?.let { it.copy(alpha = it.alpha * drawerItemAlpha) }
    val borderColor = when (materialMode) {
        DisplayMaterialMode.TRANSLUCENT -> packageBorder
            ?: contentColor.copy(alpha = 0.14f * drawerItemAlpha)

        DisplayMaterialMode.GLASS -> packageBorder
            ?: contentColor.copy(alpha = 0.1f * drawerItemAlpha)

        DisplayMaterialMode.FLAT,
        DisplayMaterialMode.FOLLOW_THEME -> Color.Transparent
    }
    val materialModifier = when (materialMode) {
        DisplayMaterialMode.TRANSLUCENT,
        DisplayMaterialMode.GLASS -> Modifier.border(1.dp, borderColor, shape)

        DisplayMaterialMode.FLAT,
        DisplayMaterialMode.FOLLOW_THEME -> Modifier
    }

    Surface(
        onClick = onClick,
        modifier = modifier.then(materialModifier),
        shape = shape,
        color = backgroundColor,
        contentColor = contentColor,
    ) {
        Box {
            if (materialMode == DisplayMaterialMode.GLASS) {
                MaterialGlassLayers(
                    shape = shape,
                    alphaScale = drawerItemAlpha,
                )
            }
            content()
        }
    }
}

@Composable
internal fun DrawerAction(
    modifier: Modifier = Modifier,
    icon: @Composable () -> Unit,
    label: @Composable () -> Unit,
    onClick: () -> Unit,
    drawerItemAlpha: Float,
    materialMode: DisplayMaterialMode,
) {
    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center,
    ) {
        DrawerItemSurface(
            onClick = onClick,
            modifier = Modifier.size(40.dp),
            color = MaterialTheme.colorScheme.primaryContainer,
            shape = CircleShape,
            drawerItemAlpha = drawerItemAlpha,
            materialMode = materialMode,
            usePackageSurface = false,
        ) {
            Tooltip(tooltip = { label() }) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(Modifier.size(20.dp)) {
                        icon()
                    }
                }
            }
        }
    }
}

@Composable
internal fun DrawerFolderRow(
    folder: Folder,
    expanded: Boolean,
    onToggle: () -> Unit,
    onRename: (Folder) -> Unit,
    onDelete: (Folder) -> Unit,
) {
    var menu by remember(folder.id) { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                .combinedClickable(
                    onClickLabel = stringResource(if (expanded) R.string.code_block_collapse else R.string.code_block_expand),
                    onClick = onToggle, onLongClick = { menu = true },
                )
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(if (expanded) "▾" else "▸", color = MaterialTheme.colorScheme.primary)
            Icon(HugeIcons.Folder01, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
            Text(folder.name, modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleSmall,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false },
            border = materialModeBorderStroke()) {
            DropdownMenuItem(text = { Text(stringResource(R.string.chat_page_rename)) },
                leadingIcon = { Icon(HugeIcons.PencilEdit01, null) },
                onClick = { menu = false; onRename(folder) })
            DropdownMenuItem(text = { Text(stringResource(R.string.chat_page_delete)) },
                leadingIcon = { Icon(HugeIcons.Delete01, null) },
                onClick = { menu = false; onDelete(folder) })
        }
    }
}

@Composable
internal fun AssistantItem(
    assistant: Assistant,
    isCurrentAssistant: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = if (isCurrentAssistant) {
            MaterialTheme.colorScheme.surfaceVariant
        } else {
            MaterialTheme.colorScheme.surface
        },
        tonalElevation = if (isCurrentAssistant) 2.dp else 0.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            UIAvatar(
                name = assistant.name,
                value = assistant.avatar,
                onUpdate = {},
                modifier = Modifier.size(40.dp),
            )
            Column(
                modifier = Modifier.weight(1f)
            ) {
                Text(
                    text = assistant.name.ifBlank { stringResource(R.string.assistant_page_default_assistant) },
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (isCurrentAssistant) {
                    Text(
                        text = stringResource(R.string.assistant_page_current_assistant),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
internal fun DrawerSectionSwitcher(
    selected: DrawerSection,
    onSelected: (DrawerSection) -> Unit,
    onManagePlugins: () -> Unit,
    onCreateFolder: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        DrawerSectionButton(
            label = "聊天",
            selected = selected == DrawerSection.CHATS,
            onClick = { onSelected(DrawerSection.CHATS) },
        )
        DrawerSectionButton(
            label = "插件",
            selected = selected == DrawerSection.PLUGINS,
            onClick = { onSelected(DrawerSection.PLUGINS) },
        )
        Spacer(Modifier.weight(1f))
        if (selected == DrawerSection.CHATS) {
            TextButton(onClick = onCreateFolder) {
                Icon(HugeIcons.FolderAdd, null, Modifier.size(17.dp))
                Spacer(Modifier.size(4.dp))
                Text(stringResource(R.string.chat_page_folder_add), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        } else {
            TextButton(onClick = onManagePlugins) {
                Text("管理")
            }
        }
    }
}

@Composable
private fun DrawerSectionButton(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val packageSurfaces = LocalPackageSurfaceTokens.current
    val selectedContainer = packageSelectedColor(
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f)
    )
    val labelColor = when {
        selected && packageSurfaces != null -> MaterialTheme.colorScheme.onSurface
        selected -> MaterialTheme.colorScheme.onPrimaryContainer
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(18.dp),
        color = if (selected) {
            selectedContainer
        } else {
            Color.Transparent
        },
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.titleMedium,
            color = labelColor,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
        )
    }
}
