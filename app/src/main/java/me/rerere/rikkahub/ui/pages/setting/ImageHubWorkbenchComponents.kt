/*
 * 西瓜瓣 WatermelonChat
 * 衍生自 RikkaHub (https://github.com/rikkahub/rikkahub)，原作者 RE
 * 本项目基于 GNU AGPL v3 开源，详见根目录 LICENSE 文件
 */

package me.rerere.rikkahub.ui.pages.setting

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.rerere.ai.provider.ModelType
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Image02
import me.rerere.hugeicons.stroke.View
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.resolveImageHubVisionModel
import me.rerere.rikkahub.data.db.entity.ManagedFileEntity
import me.rerere.rikkahub.data.files.FileFolders
import me.rerere.rikkahub.plugin.imagehub.GeneratedImageItem
import me.rerere.rikkahub.plugin.imagehub.ImageHubAutoNamer
import me.rerere.rikkahub.plugin.imagehub.ImageHubErrorCode
import me.rerere.rikkahub.plugin.imagehub.ImageHubException
import me.rerere.rikkahub.plugin.imagehub.ImageHubGrant
import me.rerere.rikkahub.plugin.imagehub.ImageHubItem
import me.rerere.rikkahub.plugin.imagehub.ImageHubItemState
import me.rerere.rikkahub.plugin.imagehub.ImageHubNamingStatus
import me.rerere.rikkahub.plugin.imagehub.ImageHubProducers
import me.rerere.rikkahub.plugin.imagehub.ImageHubService
import me.rerere.rikkahub.plugin.imagehub.ImageHubSourceType
import me.rerere.rikkahub.plugin.imagehub.ImageHubStorageMode
import me.rerere.rikkahub.plugin.model.PluginInfo
import me.rerere.rikkahub.ui.components.ai.ModelSelector
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.rikkahub.ui.theme.AlertDialog
import me.rerere.rikkahub.ui.theme.CustomColors
import me.rerere.rikkahub.ui.theme.ModalBottomSheet
import java.io.File

internal sealed class WorkbenchImage(val name: String, val mime: String, val size: Long) {
    class Upload(val row: ManagedFileEntity, val file: File) :
        WorkbenchImage(row.displayName, row.mimeType, row.sizeBytes)

    class Generated(val item: GeneratedImageItem) :
        WorkbenchImage(item.fileName, item.mimeType, item.byteSize)

    class Shared(val item: ImageHubItem) :
        WorkbenchImage(item.displayName, item.mimeType, item.byteSize)

    suspend fun publish(service: ImageHubService, mode: String): ImageHubItem = when (this) {
        is Upload -> service.publishFromManagedFile(row.id, mode)
        is Generated -> service.publishFromGeneratedFile(item.fileName, mode)
        is Shared -> item
    }
}

private fun List<PluginInfo>.producer(id: String?): String {
    if (id.isNullOrBlank()) return "未知来源"
    if (id == ImageHubProducers.NATIVE_IMGGEN) return "原生生图"
    return firstOrNull { it.manifest.id == id }?.manifest?.name?.takeIf { it.isNotBlank() } ?: id
}

private fun ImageHubItem.source(plugins: List<PluginInfo>) = when (sourceType) {
    ImageHubSourceType.UPLOAD -> "上传文件"
    ImageHubSourceType.GENERATED -> "生成图片 · ${plugins.producer(producerId)}"
    else -> plugins.producer(producerId)
}

private val ImageHubItem.modeLabel get() = if (isCopy) "独立副本" else "跟随原图"

private val ImageHubItem.problem get() = when (effectiveState) {
    ImageHubItemState.ACTIVE -> null
    ImageHubItemState.SOURCE_CHANGED -> "原图已变更"
    else -> "原图已失效"
}

private fun ImageHubItem.namingStatusLabel(): String? = when (namingStatus) {
    ImageHubNamingStatus.PENDING -> "正在自动识图…"
    ImageHubNamingStatus.FAILED -> "识图失败，点击重试"
    else -> null
}

private fun Exception.imageMessage(): String {
    if (this is CancellationException) throw this
    return when ((this as? ImageHubException)?.errorCode) {
        ImageHubErrorCode.SOURCE_CHANGED -> "原图已变更"
        ImageHubErrorCode.NOT_FOUND_OR_DENIED -> "原图已失效"
        ImageHubErrorCode.TOO_LARGE -> "图片过大"
        ImageHubErrorCode.DISK_FULL -> "存储空间不足"
        ImageHubErrorCode.INVALID_IMAGE, ImageHubErrorCode.UNSUPPORTED -> "无法识别图片格式"
        else -> "图片操作失败，请重试"
    }
}

@Composable
internal fun GeneratedImageDeleteDialog(
    targets: Set<String>,
    busy: Boolean,
    countRefs: suspend (Set<String>) -> Int,
    onDelete: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    var attempt by remember(targets) { mutableStateOf(0) }
    var result by remember(targets, attempt) { mutableStateOf<Result<Int>?>(null) }
    LaunchedEffect(targets, attempt) {
        result = try {
            Result.success(countRefs(targets))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
    val refs = result?.getOrNull()
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("删除选中的生成图片？") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("将删除选中的 ${targets.size} 张生成图片，删除后无法恢复。")
                when {
                    result == null -> Text("正在检查共享引用…")
                    refs == null -> {
                        Text("无法检查共享引用，请重试。", color = MaterialTheme.colorScheme.error)
                        TextButton(enabled = !busy, onClick = { attempt++ }) { Text("重试") }
                    }
                    refs > 0 -> Text(
                        "其中有 $refs 条“跟随原图”的已共享引用会失效，已独立保存的副本不受影响。",
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            val enabled = !busy && refs != null
            TextButton(enabled = enabled, onClick = { refs?.let(onDelete) }) {
                Text("删除", color = if (enabled) MaterialTheme.colorScheme.error else Color.Unspecified)
            }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
internal fun GeneratedImages(
    service: ImageHubService,
    plugins: List<PluginInfo>,
    openPlugin: (String, String) -> Unit,
    selecting: Boolean = false,
    autoNamer: ImageHubAutoNamer? = null,
    onExitSelecting: () -> Unit = {},
) {
    var refresh by remember { mutableStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var images by remember { mutableStateOf(emptyList<GeneratedImageItem>()) }
    var selectedItem by remember { mutableStateOf<GeneratedImageItem?>(null) }
    var selectedNames by remember { mutableStateOf(emptySet<String>()) }
    var pendingDeleteNames by remember { mutableStateOf<Set<String>?>(null) }
    val scope = rememberCoroutineScope()
    val toaster = LocalToaster.current

    LaunchedEffect(selecting) {
        if (!selecting) selectedNames = emptySet()
    }
    LaunchedEffect(images) {
        selectedNames = selectedNames.intersect(images.map { it.fileName }.toSet())
    }
    LaunchedEffect(service, refresh) {
        loading = true
        try {
            images = service.listGeneratedImages()
        } catch (e: Exception) {
            toaster.show(e.imageMessage())
        } finally {
            loading = false
        }
    }

    pendingDeleteNames?.let { targets ->
        GeneratedImageDeleteDialog(
            targets = targets,
            busy = busy,
            countRefs = service::countSharedRefsForGeneratedFiles,
            onDismiss = { pendingDeleteNames = null },
            onDelete = { refs ->
                pendingDeleteNames = null
                busy = true
                scope.launch {
                    try {
                        val deleted = service.deleteGeneratedImages(targets, expectedRefCount = refs)
                        toaster.show("已删除 $deleted 张生成图片")
                        selectedNames = emptySet()
                        onExitSelecting()
                        refresh++
                    } catch (e: Exception) {
                        if (e is ImageHubException && e.errorCode == ImageHubErrorCode.SOURCE_CHANGED) {
                            toaster.show("共享引用数量已变化，请重新确认删除")
                        } else toaster.show(e.imageMessage())
                    } finally {
                        busy = false
                    }
                }
            },
        )
    }

    if (selecting) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            TextButton(enabled = !busy && !loading, onClick = {
                selectedNames = if (selectedNames.size == images.size && images.isNotEmpty()) {
                    emptySet()
                } else {
                    images.map { it.fileName }.toSet()
                }
            }) {
                Text(if (selectedNames.size == images.size && images.isNotEmpty()) "取消全选" else "全选")
            }
            TextButton(
                enabled = !busy && selectedNames.isNotEmpty(),
                onClick = {
                    val targets = selectedNames.toList()
                    busy = true
                    scope.launch {
                        try {
                            var shared = 0
                            for (name in targets) {
                                runCatching {
                                    service.publishFromGeneratedFile(name, ImageHubStorageMode.REF)
                                    shared++
                                }
                            }
                            toaster.show("已共享 $shared 张图片到工作台")
                            selectedNames = emptySet()
                            onExitSelecting()
                        } finally {
                            busy = false
                        }
                    }
                },
            ) { Text("共享到工作台（${selectedNames.size}）") }
            TextButton(
                enabled = !busy && selectedNames.isNotEmpty(),
                onClick = { pendingDeleteNames = selectedNames.toSet() },
            ) {
                Text(
                    "删除（${selectedNames.size}）",
                    color = if (selectedNames.isNotEmpty()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    } else {
        TextButton(onClick = { refresh++ }, enabled = !loading, modifier = Modifier.padding(start = 8.dp)) {
            Text("刷新")
        }
    }

    if (loading || busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (!loading && images.isEmpty()) Text("暂无生成图片", Modifier.padding(16.dp))
    ImageGrid(images, { it.fileName }) { item ->
        val isChecked = item.fileName in selectedNames
        ImageCard(
            file = item.file,
            name = item.fileName,
            source = "生成图片 · ${plugins.producer(item.producerPluginId)}",
            width = item.width,
            height = item.height,
            size = item.byteSize,
            selecting = selecting,
            selected = isChecked,
            onClick = {
                if (selecting) {
                    selectedNames = if (isChecked) selectedNames - item.fileName else selectedNames + item.fileName
                } else {
                    selectedItem = item
                }
            },
        )
    }
    selectedItem?.let {
        WorkbenchDetails(
            image = WorkbenchImage.Generated(it),
            service = service,
            plugins = plugins,
            openPlugin = openPlugin,
            autoNamer = autoNamer,
            onDismiss = { selectedItem = null },
        )
    }
}

@Composable
private fun <T> ImageGrid(entries: List<T>, id: (T) -> String, card: @Composable (T) -> Unit) {
    LazyVerticalGrid(
        columns = GridCells.Fixed(2),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(entries, key = id) { card(it) }
    }
}

@Composable
private fun ImageCard(
    file: File?,
    name: String,
    source: String,
    width: Int,
    height: Int,
    size: Long,
    badge: String? = null,
    description: String? = null,
    statusNote: String? = null,
    problem: String? = null,
    selecting: Boolean = false,
    selected: Boolean = false,
    onClick: () -> Unit,
) {
    Card(
        onClick = onClick,
        border = if (selecting && selected) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
        colors = CardDefaults.cardColors(
            containerColor = if (selecting && selected) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
            } else {
                CustomColors.listItemColors.containerColor
            }
        ),
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(4f / 3f), contentAlignment = Alignment.Center) {
            if (file != null && problem == null) {
                AsyncImage(file, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            } else {
                Icon(HugeIcons.Image02, contentDescription = null)
            }
            if (badge != null) {
                Surface(
                    modifier = Modifier.align(Alignment.TopStart).padding(6.dp),
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.92f),
                ) {
                    Text(
                        badge,
                        Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
            if (selecting) {
                Checkbox(
                    checked = selected,
                    onCheckedChange = null,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp),
                )
            }
        }
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            if (problem != null) Text(problem, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelMedium)
            Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
            if (!description.isNullOrBlank()) {
                Text(
                    text = description,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else if (!statusNote.isNullOrBlank()) {
                Text(
                    text = statusNote,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (statusNote.contains("失败")) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                )
            }
            Text(source, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("$width×$height · ${formatBytes(size)}", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun SharedCard(
    item: ImageHubItem,
    plugins: List<PluginInfo>,
    selecting: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    service: ImageHubService,
) {
    var file by remember(item.id, item.digest, item.state) { mutableStateOf<File?>(null) }
    var error by remember(item.id, item.digest, item.state) { mutableStateOf<String?>(null) }
    LaunchedEffect(item.id, item.digest, item.state) {
        if (item.isAvailable) {
            try {
                file = service.thumbnailFile(item.id, maxEdge = 480)
            } catch (e: Exception) {
                error = e.imageMessage()
            }
        }
    }
    val badge = buildString {
        if (item.formattedCode.isNotEmpty()) append("#${item.formattedCode} · ")
        append(item.modeLabel)
    }
    ImageCard(
        file = file,
        name = item.displayName,
        source = item.source(plugins),
        width = item.width,
        height = item.height,
        size = item.byteSize,
        badge = badge,
        description = item.description.takeIf { it.isNotBlank() },
        statusNote = item.namingStatusLabel(),
        problem = item.problem ?: error,
        selecting = selecting,
        selected = selected,
        onClick = onClick,
    )
}

private data class SourceFilter(val label: String, val type: String? = null, val producer: String? = null) {
    fun matches(item: ImageHubItem) =
        (type == null || item.sourceType == type) && (producer == null || item.producerId == producer)
}

@Composable
internal fun SharedImages(
    service: ImageHubService,
    plugins: List<PluginInfo>,
    openPlugin: (String, String) -> Unit,
    selecting: Boolean = false,
    settingsStore: SettingsStore? = null,
    autoNamer: ImageHubAutoNamer? = null,
    onExitSelecting: () -> Unit = {},
) {
    val items by remember(service) { service.observeSharedItems() }.collectAsState(initial = emptyList())
    val settingsState = settingsStore?.let { store ->
        store.settingsFlow.collectAsState()
    }
    val settings = settingsState?.value
    var mode by remember { mutableStateOf<String?>(null) }
    var source by remember { mutableStateOf<SourceFilter?>(null) }
    var selectedId by remember { mutableStateOf<String?>(null) }
    var showAutoShareSheet by remember { mutableStateOf(false) }
    var showVisionModelSheet by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf(emptySet<String>()) }
    var pendingBatchRemove by remember { mutableStateOf<List<ImageHubItem>?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val toaster = LocalToaster.current

    LaunchedEffect(selecting) {
        if (!selecting) selectedIds = emptySet()
    }
    LaunchedEffect(items) {
        selectedIds = selectedIds.intersect(items.map { it.id }.toSet())
    }

    val sources = remember(items, plugins) {
        buildList<SourceFilter> {
            if (items.any { it.sourceType == ImageHubSourceType.UPLOAD }) {
                add(SourceFilter("上传文件", ImageHubSourceType.UPLOAD))
            }
            if (items.any { it.sourceType == ImageHubSourceType.GENERATED }) {
                add(SourceFilter("生成图片", ImageHubSourceType.GENERATED))
            }
            items.map { it.producerId }.filter { it.isNotBlank() }.distinct().forEach {
                add(SourceFilter(plugins.producer(it), producer = it))
            }
        }
    }
    val activeSource = source?.takeIf { sources.size > 1 && it in sources }
    LaunchedEffect(activeSource) { source = activeSource }

    val visible = remember(items, mode, activeSource) {
        items.filter { (mode == null || it.storageMode == mode) && activeSource?.matches(it) != false }
    }

    if (pendingBatchRemove != null) {
        val targets = pendingBatchRemove!!
        val refCount = targets.count { it.isRef }
        val copyCount = targets.count { it.isCopy }
        AlertDialog(
            onDismissRequest = { if (!busy) pendingBatchRemove = null },
            title = { Text("移出/删除选中的共享图片？") },
            text = {
                val detail = buildList {
                    if (refCount > 0) add("移出 $refCount 条跟随原图共享（不删原文件）")
                    if (copyCount > 0) add("删除 $copyCount 条工作台独立副本（不影响来源原图）")
                }.joinToString("，")
                Text("将$detail。")
            },
            confirmButton = {
                TextButton(enabled = !busy, onClick = {
                    pendingBatchRemove = null
                    busy = true
                    scope.launch {
                        try {
                            var removed = 0
                            for (item in targets) {
                                val (ok, _) = service.removeSharedItem(item.id)
                                if (ok) removed++
                            }
                            toaster.show("已处理 $removed 项")
                            selectedIds = emptySet()
                            onExitSelecting()
                        } catch (e: Exception) {
                            toaster.show(e.imageMessage())
                        } finally {
                            busy = false
                        }
                    }
                }) { Text("确认", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(enabled = !busy, onClick = { pendingBatchRemove = null }) { Text("取消") }
            },
        )
    }

    // 识图模型状态展示条（仅在注入了 SettingsStore 时显示）
    if (settings != null && settingsStore != null) {
        val resolved = remember(settings.imageHubVisionModelId, settings.providers) {
            settings.resolveImageHubVisionModel()
        }
        val visionLabel = when {
            settings.imageHubVisionModelId == null -> "自动识图：已关闭（选择模型即开启）"
            resolved == null -> "识图模型不可用"
            else -> "识图模型：${resolved.displayName.ifBlank { resolved.modelId }}"
        }
        Surface(
            onClick = { showVisionModelSheet = true },
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp)
                .testTag("imagehub-vision-status"),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = HugeIcons.View,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = if (resolved != null) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
                Text(
                    text = visionLabel,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "设置",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }

    ChipStrip {
        listOf(null to "全部", ImageHubStorageMode.COPY to "独立保存", ImageHubStorageMode.REF to "跟随原图")
            .forEach { (value, label) ->
                FilterChip(mode == value, { mode = value }, { Text(label) }, Modifier.testTag("mode-$value"))
            }
    }
    if (sources.size > 1) {
        ChipStrip {
            FilterChip(activeSource == null, { source = null }, { Text("全部来源") })
            sources.forEach { filter ->
                FilterChip(activeSource == filter, { source = filter }, { Text(filter.label) })
            }
        }
    }

    if (selecting) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            TextButton(enabled = !busy, onClick = {
                val visibleIds = visible.map { it.id }.toSet()
                selectedIds = if (visibleIds.isNotEmpty() && visibleIds.all { it in selectedIds }) {
                    selectedIds - visibleIds
                } else {
                    selectedIds + visibleIds
                }
            }) {
                val allVisibleSelected = visible.isNotEmpty() && visible.all { it.id in selectedIds }
                Text(if (allVisibleSelected) "取消全选" else "全选")
            }
            if (autoNamer != null) {
                TextButton(
                    enabled = !busy && selectedIds.isNotEmpty(),
                    onClick = {
                        selectedIds.forEach { id -> autoNamer.reanalyze(id) }
                        toaster.show("已加入后台重新识图队列（${selectedIds.size}）")
                        selectedIds = emptySet()
                        onExitSelecting()
                    },
                ) { Text("重新识图（${selectedIds.size}）") }
            }
            TextButton(
                enabled = !busy && selectedIds.isNotEmpty(),
                onClick = {
                    val targets = items.filter { it.id in selectedIds }
                    if (targets.isNotEmpty()) pendingBatchRemove = targets
                },
            ) {
                Text(
                    "移出/删除（${selectedIds.size}）",
                    color = if (selectedIds.isNotEmpty()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    } else {
        TextButton(onClick = { showAutoShareSheet = true }, modifier = Modifier.padding(start = 8.dp)) {
            Text("自动共享设置")
        }
    }

    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (visible.isEmpty()) Text("暂无符合条件的共享图片", Modifier.padding(16.dp))
    ImageGrid(visible, { it.id }) { item ->
        val isChecked = item.id in selectedIds
        SharedCard(
            item = item,
            plugins = plugins,
            selecting = selecting,
            selected = isChecked,
            onClick = {
                if (selecting) {
                    selectedIds = if (isChecked) selectedIds - item.id else selectedIds + item.id
                } else {
                    selectedId = item.id
                }
            },
            service = service,
        )
    }
    items.firstOrNull { it.id == selectedId }?.let {
        WorkbenchDetails(
            image = WorkbenchImage.Shared(it),
            service = service,
            plugins = plugins,
            openPlugin = openPlugin,
            autoNamer = autoNamer,
            onDismiss = { selectedId = null },
        )
    }
    if (showAutoShareSheet) AutoShareSettings(service, plugins, items) { showAutoShareSheet = false }
    if (showVisionModelSheet && settings != null && settingsStore != null) {
        ImageHubVisionModelSheet(
            settings = settings,
            settingsStore = settingsStore,
            onDismiss = { showVisionModelSheet = false },
        )
    }
}

@Composable
private fun ImageHubVisionModelSheet(
    settings: me.rerere.rikkahub.data.datastore.Settings,
    settingsStore: SettingsStore,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val resolved = remember(settings.imageHubVisionModelId, settings.providers) {
        settings.resolveImageHubVisionModel()
    }
    ImageSheet(onDismiss) {
        Text("共享图池识图模型", style = MaterialTheme.typography.titleLarge)
        Text(
            "选择视觉模型后，新图进入共享图池会在后台自动起名并生成描述；清除所选模型即关闭自动识图。已有名称和描述或手动编辑过的图片不会重复识图。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = when {
                settings.imageHubVisionModelId == null -> "当前未选择模型，自动识图已关闭"
                resolved == null -> "所选识图模型或服务商不可用，请重新选择或清除模型以关闭"
                else -> "当前识图模型：${resolved.displayName.ifBlank { resolved.modelId }}"
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        ModelSelector(
            modelId = settings.imageHubVisionModelId,
            type = ModelType.CHAT,
            allowClear = true,
            onClear = {
                scope.launch {
                    settingsStore.update {
                        it.copy(imageHubVisionModelId = null, imageHubAutoNamingEnabled = false)
                    }
                }
            },
            onSelect = { model ->
                scope.launch {
                    settingsStore.update {
                        it.copy(imageHubVisionModelId = model.id, imageHubAutoNamingEnabled = true)
                    }
                }
            },
            providers = settings.providers,
            modifier = Modifier.wrapContentWidth(),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            TextButton(onClick = onDismiss) { Text("完成") }
        }
    }
}

@Composable
private fun ChipStrip(content: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) { content() }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ImageSheet(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            content = content,
        )
    }
}

@Composable
private fun AutoShareSettings(
    service: ImageHubService,
    plugins: List<PluginInfo>,
    items: List<ImageHubItem>,
    onDismiss: () -> Unit,
) {
    val toaster = LocalToaster.current
    var generated by remember { mutableStateOf(emptyList<String>()) }
    LaunchedEffect(service) {
        try {
            generated = service.listGeneratedImages().mapNotNull { it.producerPluginId }.distinct()
        } catch (e: Exception) {
            toaster.show(e.imageMessage())
        }
    }
    val ids = listOf(ImageHubProducers.NATIVE_IMGGEN) +
        plugins.filter { it.isEnabled }.map { it.manifest.id } +
        items.map { it.producerId } +
        generated
    ImageSheet(onDismiss) {
        Text("自动共享设置", style = MaterialTheme.typography.titleLarge)
        Text("开启后，新生成的图片会跟随原图共享。关闭后不会追溯删除已有共享条目。")
        if (ids.none { it.isNotBlank() }) Text("暂无已知来源")
        ids.filter { it.isNotBlank() }.distinct().forEach { id ->
            key(id) {
                var enabled by remember { mutableStateOf(service.isAutoShareEnabled(id)) }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(plugins.producer(id), Modifier.weight(1f))
                    Switch(checked = enabled, onCheckedChange = {
                        service.setAutoShareEnabled(id, it)
                        enabled = service.isAutoShareEnabled(id)
                    })
                }
            }
        }
    }
}

private suspend fun WorkbenchImage.save(context: Context, service: ImageHubService, uri: Uri) {
    withContext(Dispatchers.IO) {
        require(uri.scheme == "content")
        fun openLocal(source: File, folder: String): java.io.InputStream {
            val root = File(context.filesDir.canonicalFile, folder)
            val expected = File(root, source.name)
            require(source.canonicalFile == expected && expected.isFile)
            return expected.inputStream()
        }
        val input = when (this@save) {
            is WorkbenchImage.Shared -> service.resolveOriginal(item.id).bytes.inputStream()
            is WorkbenchImage.Upload -> openLocal(file, FileFolders.UPLOAD)
            is WorkbenchImage.Generated -> openLocal(item.file, "images")
        }
        input.use { original ->
            checkNotNull(context.contentResolver.openOutputStream(uri, "wt")).use { original.copyTo(it) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WorkbenchDetails(
    image: WorkbenchImage,
    service: ImageHubService,
    plugins: List<PluginInfo>,
    openPlugin: (String, String) -> Unit,
    autoNamer: ImageHubAutoNamer? = null,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val toaster = LocalToaster.current
    val scope = rememberCoroutineScope()
    val shared = (image as? WorkbenchImage.Shared)?.item
    val targets = plugins.filter {
        it.isEnabled && ImageHubGrant.IMPORT.permission in it.manifest.permissions &&
            it.manifest.customPageWebView != null
    }
    var choosing by remember { mutableStateOf(false) }
    var editingMeta by remember(shared?.id) { mutableStateOf(false) }
    // Untouched fields follow the latest recognition result. Only explicitly edited fields are saved.
    var editName by remember(shared?.id) { mutableStateOf<String?>(null) }
    var editDescription by remember(shared?.id) { mutableStateOf<String?>(null) }
    var confirming by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    // Metadata changes from recognition don't change the original image.
    val previewKey = shared?.let { Triple(it.id, it.digest, it.effectiveState) }
    var original by remember(previewKey) { mutableStateOf<ByteArray?>(null) }
    var problem by remember(previewKey) { mutableStateOf(shared?.problem) }
    LaunchedEffect(previewKey) {
        if (shared != null && shared.isAvailable) {
            try {
                original = service.resolveOriginal(shared.id).bytes
            } catch (e: Exception) {
                problem = e.imageMessage()
            }
        }
    }

    fun perform(dismissAfter: Boolean = true, action: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                action()
                if (dismissAfter) onDismiss()
            } catch (e: Exception) {
                toaster.show(e.imageMessage())
            } finally {
                busy = false
            }
        }
    }

    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/*")) { uri ->
        if (uri != null) perform {
            image.save(context, service, uri)
            toaster.show("原图已保存")
        }
    }
    val available = shared == null || (shared.isAvailable && original != null && problem == null)
    ImageSheet(onDismiss = { if (!busy) onDismiss() }) {
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (choosing && targets.isNotEmpty() && available) {
            TransferPicker(targets, busy, onBack = { choosing = false }) { target, slot ->
                perform {
                    val entry = requireNotNull(target.manifest.customPageWebView).entry
                    val item = image.publish(service, ImageHubStorageMode.REF)
                    service.createTransferTicket(item.id, target.manifest.id, slot, replacePending = true)
                    openPlugin(target.manifest.id, entry)
                }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (shared != null && shared.formattedCode.isNotEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer,
                    ) {
                        Text(
                            text = "#${shared.formattedCode}",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                        )
                    }
                }
                Text(
                    text = image.name,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            val preview = when (image) {
                is WorkbenchImage.Upload -> image.file
                is WorkbenchImage.Generated -> image.item.file
                is WorkbenchImage.Shared -> original
            }
            if (preview != null && problem == null) {
                AsyncImage(
                    model = preview,
                    contentDescription = "原图预览",
                    modifier = Modifier.fillMaxWidth().height(220.dp),
                    contentScale = ContentScale.Fit,
                )
            }
            when (image) {
                is WorkbenchImage.Upload -> Text("上传文件")
                is WorkbenchImage.Generated -> with(image.item) {
                    Text("生成图片 · ${plugins.producer(producerPluginId)}")
                    Text("工具　${toolName?.takeIf { it.isNotBlank() } ?: "未知"}")
                    Text("$width×$height")
                }
                is WorkbenchImage.Shared -> with(image.item) {
                    if (editingMeta) {
                        OutlinedTextField(
                            value = editName ?: displayName,
                            onValueChange = { editName = it.take(48) },
                            label = { Text("图片名称") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = editDescription ?: description,
                            onValueChange = { editDescription = it.take(200) },
                            label = { Text("简短描述") },
                            minLines = 2,
                            maxLines = 4,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            TextButton(enabled = !busy, onClick = { editingMeta = false }) { Text("取消") }
                            TextButton(enabled = !busy && (editName ?: displayName).isNotBlank(), onClick = {
                                perform(dismissAfter = false) {
                                    service.updateMetadata(
                                        hubImageId = id,
                                        name = editName,
                                        description = editDescription,
                                        markUserEdited = true,
                                    )
                                    editingMeta = false
                                    toaster.show("已保存名称和描述")
                                }
                            }) { Text("保存修改") }
                        }
                    } else {
                        if (description.isNotBlank()) {
                            Text(
                                text = description,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                        if (namingStatus == ImageHubNamingStatus.PENDING) {
                            Text("正在后台自动识图…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                        } else if (namingStatus == ImageHubNamingStatus.FAILED) {
                            Text(
                                text = "识图失败：${namingError.ifBlank { "请重试" }}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                    Text(source(plugins), style = MaterialTheme.typography.bodySmall)
                    Text("$modeLabel · $width×$height · $byteSize 字节", style = MaterialTheme.typography.bodySmall)
                    val issue = problem
                    if (issue != null) Text(issue, color = MaterialTheme.colorScheme.error)
                    else Text(if (available) "状态　可用" else "正在检查原图…", style = MaterialTheme.typography.bodySmall)
                }
            }
            Text("${image.mime} · ${formatBytes(image.size)}", style = MaterialTheme.typography.bodySmall)

            // 共享/管理操作按钮按行排布，不再逐个竖排占多行
            if (shared == null) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    TextButton(enabled = !busy, onClick = {
                        perform {
                            image.publish(service, ImageHubStorageMode.REF)
                            toaster.show("已共享，跟随原图")
                        }
                    }) { Text("共享到工作台") }
                    TextButton(enabled = !busy, onClick = {
                        perform {
                            image.publish(service, ImageHubStorageMode.COPY)
                            toaster.show("已保存独立副本")
                        }
                    }) { Text("另存独立副本") }
                }
            } else if (!editingMeta) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    TextButton(enabled = !busy, onClick = {
                        editName = null
                        editDescription = null
                        editingMeta = true
                    }) { Text("编辑名称和描述") }
                    if (autoNamer != null && available) {
                        val isPending = shared.namingStatus == ImageHubNamingStatus.PENDING
                        TextButton(enabled = !busy && !isPending, onClick = {
                            autoNamer.reanalyze(shared.id)
                            toaster.show("已开始重新识图")
                        }) {
                            Text(if (shared.namingStatus == ImageHubNamingStatus.FAILED) "重试识图" else "重新识图")
                        }
                    }
                }
            }

            if (available && targets.isEmpty()) {
                Text("暂无兼容插件", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            // 底部保存原图、移除、关闭等按钮放同一行
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (available) {
                    if (targets.isEmpty()) {
                        TextButton(enabled = !busy, onClick = {
                            try {
                                save.launch(image.name.substringAfterLast('/').substringAfterLast('\\'))
                            } catch (_: Exception) {
                                toaster.show("无法打开系统保存窗口")
                            }
                        }) { Text("保存原图") }
                    } else {
                        TextButton(enabled = !busy, onClick = { choosing = true }) { Text("用其他插件打开") }
                        TextButton(enabled = !busy, onClick = {
                            try {
                                save.launch(image.name.substringAfterLast('/').substringAfterLast('\\'))
                            } catch (_: Exception) {
                                toaster.show("无法打开系统保存窗口")
                            }
                        }) { Text("保存原图") }
                    }
                }
                if (shared != null && (shared.isRef || shared.isCopy)) {
                    TextButton(enabled = !busy, onClick = { confirming = true }) {
                        Text(if (shared.isRef) "移出共享" else "删除工作台副本", color = MaterialTheme.colorScheme.error)
                    }
                }
                Spacer(Modifier.weight(1f, fill = false))
                TextButton(enabled = !busy, onClick = onDismiss) { Text("关闭") }
            }
        }
    }

    if (confirming && shared != null) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text(if (shared.isRef) "移出共享？" else "删除工作台副本？") },
            text = {
                Text(if (shared.isRef) "仅移出工作台共享列表，不会删除原文件。" else "删除工作台独立副本，不影响来源原图。")
            },
            confirmButton = {
                TextButton(onClick = {
                    confirming = false
                    perform {
                        check(if (shared.isRef) service.unshare(shared.id) else service.removeCopy(shared.id))
                    }
                }) { Text("确认") }
            },
            dismissButton = { TextButton(onClick = { confirming = false }) { Text("取消") } },
        )
    }
}

@Composable
private fun TransferPicker(
    targets: List<PluginInfo>,
    busy: Boolean,
    onBack: () -> Unit,
    onTransfer: (PluginInfo, String) -> Unit,
) {
    var selected by remember { mutableStateOf<String?>(null) }
    Text("选择目标插件", style = MaterialTheme.typography.titleLarge)
    Text("只交付这张图片。图片会保留在共享列表中，并替换该素材位待接收的图片。")
    targets.forEach { plugin ->
        FilterChip(
            selected = selected == plugin.manifest.id,
            onClick = { selected = plugin.manifest.id },
            enabled = !busy,
            label = { Text(plugin.manifest.name) },
        )
    }
    targets.firstOrNull { it.manifest.id == selected }?.let { target ->
        Text("选择素材位并打开", style = MaterialTheme.typography.titleMedium)
        listOf("first_frame" to "首帧", "last_frame" to "尾帧", "reference" to "参考图", "input" to "通用输入")
            .forEach { (slot, label) ->
                TextButton(enabled = !busy, onClick = { onTransfer(target, slot) }) { Text(label) }
            }
    }
    TextButton(enabled = !busy, onClick = onBack) { Text("返回详情") }
}
