/*
 * 西瓜瓣 WatermelonChat
 * 衍生自 RikkaHub (https://github.com/rikkahub/rikkahub)，原作者 RE
 * 本项目基于 GNU AGPL v3 开源，详见根目录 LICENSE 文件
 */

package me.rerere.rikkahub.ui.pages.setting

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil3.compose.AsyncImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.CheckmarkCircle01
import me.rerere.hugeicons.stroke.Delete01
import me.rerere.hugeicons.stroke.Image02
import me.rerere.hugeicons.stroke.Tick01
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.db.entity.ManagedFileEntity
import me.rerere.rikkahub.data.files.FileFolders
import me.rerere.rikkahub.data.files.FilesManager
import me.rerere.rikkahub.diagnostics.LoadingDiagnostics
import me.rerere.rikkahub.diagnostics.TaskWatchdog
import me.rerere.rikkahub.plugin.imagehub.ImageHubAutoNamer
import me.rerere.rikkahub.plugin.imagehub.ImageHubService
import me.rerere.rikkahub.plugin.imagehub.ImageHubStorageMode
import me.rerere.rikkahub.plugin.manager.PluginManager
import me.rerere.rikkahub.plugin.model.PluginInfo
import me.rerere.rikkahub.service.ChatService
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.rikkahub.ui.theme.AlertDialog
import me.rerere.rikkahub.ui.theme.CustomColors
import me.rerere.rikkahub.ui.theme.LargeFlexibleTopAppBar
import me.rerere.rikkahub.ui.theme.ModalBottomSheet
import org.koin.compose.koinInject
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingFilesPage(
    filesManager: FilesManager = koinInject(),
    chatService: ChatService = koinInject(),
    imageHubService: ImageHubService = koinInject(),
    pluginManager: PluginManager = koinInject(),
    settingsStore: SettingsStore = koinInject(),
    autoNamer: ImageHubAutoNamer = koinInject(),
    onOpenPluginWebView: ((pluginId: String, entryPath: String) -> Unit)? = null,
) {
    val plugins by pluginManager.plugins.collectAsState()
    SettingFilesContent(
        filesManager = filesManager,
        chatService = { chatService },
        imageHubService = imageHubService,
        plugins = plugins,
        settingsStore = settingsStore,
        autoNamer = autoNamer,
        onOpenPluginWebView = onOpenPluginWebView,
    )
}

private enum class FilesTab(val label: String) {
    UPLOAD("上传文件"), GENERATED("生成图片"), SHARED("已共享")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingFilesContent(
    filesManager: FilesManager,
    chatService: () -> ChatService,
    imageHubService: ImageHubService,
    plugins: List<PluginInfo>,
    settingsStore: SettingsStore? = null,
    autoNamer: ImageHubAutoNamer? = null,
    onOpenPluginWebView: ((String, String) -> Unit)? = null,
) {
    val openPlugin = onOpenPluginWebView ?: LocalNavController.current.let { nav ->
        { id: String, entry: String -> nav.navigate(Screen.PluginWebView(id, entry)) }
    }
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val gridState = rememberLazyStaggeredGridState()
    val scope = rememberCoroutineScope()
    val toaster = LocalToaster.current
    var tab by remember { mutableStateOf(FilesTab.UPLOAD) }
    var upload by remember { mutableStateOf<ManagedFileEntity?>(null) }
    upload?.let { file ->
        WorkbenchDetails(
            image = WorkbenchImage.Upload(file, filesManager.getFile(file)),
            service = imageHubService,
            plugins = plugins,
            openPlugin = openPlugin,
            autoNamer = autoNamer,
            onDismiss = { upload = null },
        )
    }

    // 预先获取字符串资源
    val deletedToast = stringResource(R.string.setting_files_page_deleted_toast)
    val deleteFailedToast = stringResource(R.string.setting_files_page_delete_failed_toast)

    var pendingDelete by remember { mutableStateOf<Set<Long>?>(null) }
    // True when pendingDelete came from the unreferenced-attachment scan (different warning text).
    var pendingUnreferenced by remember { mutableStateOf(false) }
    var pendingMerge by remember { mutableStateOf<ChatService.DuplicateAttachmentSummary?>(null) }
    var selectedIds by remember { mutableStateOf(emptySet<Long>()) }
    var selecting by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var showCleanupSheet by remember { mutableStateOf(false) }
    var cleanupMode by remember { mutableStateOf(CleanupMode.INVALID_ATTACHMENTS) }
    val files by remember(filesManager) { filesManager.observe(FileFolders.UPLOAD) }
        .collectAsState(initial = emptyList())

    LaunchedEffect(files) {
        selectedIds = selectedIds.intersect(files.map { it.id }.toSet())
    }

    if (showCleanupSheet) {
        ModalBottomSheet(
            onDismissRequest = { showCleanupSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            CleanupSheetContent(
                selectedMode = cleanupMode,
                onModeSelected = { cleanupMode = it },
                onConfirm = {
                    val mode = cleanupMode
                    showCleanupSheet = false

                    if (mode == CleanupMode.MERGE_DUPLICATES) {
                        busy = true
                        scope.launch {
                            try {
                                val summary = chatService().previewDuplicateAttachments()
                                if (summary.files == 0) toaster.show("没有找到重复的附件") else pendingMerge = summary
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                toaster.show("扫描未完成，请重试")
                            } finally {
                                busy = false
                            }
                        }
                    } else if (mode == CleanupMode.UNREFERENCED_ATTACHMENTS) {
                        busy = true
                        scope.launch {
                            try {
                                val targets = chatService().findUnreferencedAttachments()
                                if (targets.isEmpty()) {
                                    toaster.show("没有找到无人引用的附件")
                                } else {
                                    pendingUnreferenced = true
                                    pendingDelete = targets
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                toaster.show("扫描未完成，请重试")
                            } finally {
                                busy = false
                            }
                        }
                    } else if (mode == CleanupMode.INVALID_ATTACHMENTS) {
                        busy = true
                        scope.launch {
                            try {
                                val (removed, repaired) = chatService().cleanInvalidAttachments()
                                toaster.show("已清理 $removed 个文件，修复 $repaired 条消息节点")
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                toaster.show("清理未完成，请重试")
                            } finally {
                                busy = false
                            }
                        }
                    } else {
                        // Use the recorded modification time for age-based cleanup.
                        // Actual deletion still goes through the same confirmation
                        // and chat-reference cleanup as manual multi-selection.
                        val now = System.currentTimeMillis()
                        val cutoff = when (mode) {
                            CleanupMode.OLDER_THAN_7_DAYS -> now - 7L * 24 * 60 * 60 * 1000
                            CleanupMode.OLDER_THAN_14_DAYS -> now - 14L * 24 * 60 * 60 * 1000
                            CleanupMode.OLDER_THAN_30_DAYS -> now - 30L * 24 * 60 * 60 * 1000
                            else -> null
                        }
                        val targets = if (mode == CleanupMode.ALL_FILES) {
                            files.mapTo(mutableSetOf()) { it.id }
                        } else {
                            files.filter { cutoff != null && it.updatedAt <= cutoff }
                                .mapTo(mutableSetOf()) { it.id }
                        }

                        if (targets.isEmpty()) {
                            toaster.show("没有符合条件的文件")
                        } else {
                            pendingUnreferenced = false
                            pendingDelete = targets
                        }
                    }
                },
            )
        }
    }

    pendingMerge?.let { summary ->
        AlertDialog(
            onDismissRequest = { if (!busy) pendingMerge = null },
            title = { Text("合并重复附件？") },
            text = {
                Text(
                    "找到 ${summary.files} 个与其他附件内容完全相同的副本，共 ${formatBytes(summary.bytes)}。" +
                        "聊天里的引用和已共享的“跟随原图”引用会改指向保留的那一份，然后删除副本。图片和文字都不会丢失。" +
                        "会修改聊天记录，建议先导出聊天备份。"
                )
            },
            confirmButton = {
                TextButton(enabled = !busy, onClick = {
                    pendingMerge = null
                    busy = true
                    scope.launch {
                        try {
                            val result = chatService().mergeDuplicateAttachments()
                            toaster.show(
                                "已合并 ${result.removed} 个副本，释放 ${formatBytes(result.freedBytes)}" +
                                    if (result.kept > 0) "；${result.kept} 个仍被收藏或打开的聊天引用，已保留" else ""
                            )
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            toaster.show("合并未完成，已合并的部分保持有效，可重试")
                        } finally {
                            busy = false
                        }
                    }
                }) { Text("合并") }
            },
            dismissButton = {
                TextButton(enabled = !busy, onClick = { pendingMerge = null }) {
                    Text(stringResource(R.string.setting_files_page_cancel_action))
                }
            },
        )
    }

    if (pendingDelete != null) {
        val target = pendingDelete!!
        var refs by remember(target) { mutableStateOf<Int?>(null) }
        LaunchedEffect(target) {
            refs = try {
                imageHubService.countSharedRefsForManagedFiles(target)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                -1
            }
        }
        val totalSize = files.filter { it.id in target }.sumOf { it.sizeBytes.coerceAtLeast(0L) }
        AlertDialog(
            onDismissRequest = { if (!busy) pendingDelete = null },
            title = { Text(stringResource(R.string.setting_files_page_delete_file_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (pendingUnreferenced) {
                            "找到 ${target.size} 个没有被任何聊天、收藏或设置引用的附件，共 ${formatBytes(totalSize)}。" +
                                "通常是恢复聊天备份后留下的重复副本。手动上传但从未发进聊天的文件也会列在其中。删除后无法恢复。"
                        } else {
                            "删除选中的 ${target.size} 个文件？共 ${formatBytes(totalSize)}。删除后无法恢复，聊天中的附件引用会相应移除，聊天文字会保留。"
                        }
                    )
                    when (val count = refs) {
                        null -> Text("正在检查共享引用…")
                        -1 -> Text("无法检查共享引用，请取消后重试。", color = MaterialTheme.colorScheme.error)
                        0 -> Unit
                        else -> Text(
                            "其中有 $count 条“跟随原图”的已共享引用会失效。已独立保存的工作台副本不受影响。",
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !busy && (refs ?: -1) >= 0,
                    onClick = {
                        pendingDelete = null
                        val onlyUnreferenced = pendingUnreferenced
                        busy = true
                        scope.launch {
                            try {
                                val deleted = if (onlyUnreferenced) chatService().deleteUnreferencedAttachments(target)
                                    else chatService().deleteManagedAttachments(target)
                                toaster.show(if (deleted == target.size) deletedToast else if (onlyUnreferenced)
                                    "已清理 $deleted 个附件；其余文件正在使用、状态已变化或未能删除，已保留"
                                    else "已删除 $deleted/${target.size} 个附件，失败项请重试")
                                selectedIds = emptySet()
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                toaster.show(deleteFailedToast)
                            } finally {
                                busy = false
                            }
                        }
                    }
                ) {
                    Text(stringResource(R.string.setting_files_page_delete_action))
                }
            },
            dismissButton = {
                TextButton(enabled = !busy, onClick = { pendingDelete = null }) {
                    Text(stringResource(R.string.setting_files_page_cancel_action))
                }
            }
        )
    }

    Scaffold(
        topBar = {
            LargeFlexibleTopAppBar(
                title = { Text(stringResource(R.string.setting_files_page_title)) },
                navigationIcon = { if (onOpenPluginWebView == null) BackButton() },
                actions = {
                    // 独立样式的多选操作胶囊按钮，与底部“上传文件/生成图片/已共享”页签清晰区分
                    Surface(
                        onClick = {
                            selecting = !selecting
                            selectedIds = emptySet()
                        },
                        enabled = !busy,
                        shape = RoundedCornerShape(999.dp),
                        color = if (selecting) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHigh
                        },
                        border = BorderStroke(
                            1.dp,
                            if (selecting) {
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
                            } else {
                                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
                            },
                        ),
                        modifier = Modifier
                            .padding(end = if (tab == FilesTab.UPLOAD) 4.dp else 12.dp)
                            .testTag("files-multi-select-toggle"),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            if (selecting) {
                                Box(
                                    modifier = Modifier
                                        .size(16.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.primary),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = HugeIcons.Tick01,
                                        contentDescription = null,
                                        modifier = Modifier.size(10.dp),
                                        tint = MaterialTheme.colorScheme.onPrimary,
                                    )
                                }
                            } else {
                                Icon(
                                    imageVector = HugeIcons.CheckmarkCircle01,
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Text(
                                text = if (selecting) "完成" else "多选",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (selecting) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                            )
                        }
                    }

                    if (tab == FilesTab.UPLOAD) {
                        IconButton(
                            enabled = !busy,
                            onClick = {
                                cleanupMode = CleanupMode.INVALID_ATTACHMENTS
                                showCleanupSheet = true
                            },
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_cleanup_broom),
                                contentDescription = "清理文件",
                            )
                        }
                    }
                },
                scrollBehavior = scrollBehavior,
                colors = CustomColors.topBarColors
            )
        },
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = settingsScaffoldContainerColor(CustomColors.topBarColors.containerColor)
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilesTab.entries.forEach { destination ->
                    FilterChip(
                        selected = tab == destination,
                        enabled = !busy,
                        onClick = {
                            selecting = false
                            selectedIds = emptySet()
                            tab = destination
                        },
                        label = { Text(destination.label) },
                    )
                }
            }

            if (tab == FilesTab.GENERATED) {
                GeneratedImages(
                    service = imageHubService,
                    plugins = plugins,
                    openPlugin = openPlugin,
                    selecting = selecting,
                    autoNamer = autoNamer,
                    onExitSelecting = { selecting = false },
                )
                return@Column
            }
            if (tab == FilesTab.SHARED) {
                SharedImages(
                    service = imageHubService,
                    plugins = plugins,
                    openPlugin = openPlugin,
                    selecting = selecting,
                    settingsStore = settingsStore,
                    autoNamer = autoNamer,
                    onExitSelecting = { selecting = false },
                )
                return@Column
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
                        selectedIds = if (selectedIds.size == files.size) emptySet() else files.map { it.id }.toSet()
                    }) { Text(if (selectedIds.size == files.size) "取消全选" else "全选") }
                    val selectedImageIds = remember(selectedIds, files) {
                        files.filter { it.id in selectedIds && it.mimeType.startsWith("image/") }.map { it.id }
                    }
                    TextButton(
                        enabled = !busy && selectedImageIds.isNotEmpty(),
                        onClick = {
                            busy = true
                            scope.launch {
                                try {
                                    var sharedCount = 0
                                    for (id in selectedImageIds) {
                                        runCatching {
                                            imageHubService.publishFromManagedFile(id, ImageHubStorageMode.REF)
                                            sharedCount++
                                        }
                                    }
                                    toaster.show("已共享 $sharedCount 张图片到工作台")
                                    selectedIds = emptySet()
                                    selecting = false
                                } finally {
                                    busy = false
                                }
                            }
                        },
                    ) {
                        Text("共享到工作台（${selectedImageIds.size}）")
                    }
                    TextButton(
                        enabled = !busy && selectedIds.isNotEmpty(),
                        onClick = {
                            pendingUnreferenced = false
                            pendingDelete = selectedIds.toSet()
                        },
                    ) {
                        Text("删除（${selectedIds.size}）", color = if (selectedIds.isNotEmpty()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }

            if (busy) {
                androidx.compose.material3.LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Text("正在处理选中文件，聊天文字会保留…", modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    style = MaterialTheme.typography.bodySmall)
            }
            if (files.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Text(stringResource(R.string.setting_files_page_no_files))
                }
            } else {
                LazyVerticalStaggeredGrid(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalItemSpacing = 8.dp,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    state = gridState,
                    columns = StaggeredGridCells.Fixed(2)
                ) {
                    items(files, key = { it.id }) { file ->
                        FileItem(
                            file = file,
                            fileOnDisk = filesManager.getFile(file),
                            onPreview = { upload = file },
                            onDelete = {
                                if (!busy) {
                                    pendingUnreferenced = false
                                    pendingDelete = setOf(file.id)
                                }
                            },
                            selecting = selecting,
                            selected = file.id in selectedIds,
                            enabled = !busy,
                            onSelectedChange = {
                                selectedIds = if (it) selectedIds + file.id else selectedIds - file.id
                            },
                        )
                    }
                }
            }
        }
    }
}

private enum class CleanupMode(val label: String) {
    INVALID_ATTACHMENTS("清理失效附件"),
    UNREFERENCED_ATTACHMENTS("清理无人引用的附件"),
    MERGE_DUPLICATES("合并重复附件"),
    OLDER_THAN_7_DAYS("7 天前"),
    OLDER_THAN_14_DAYS("14 天前"),
    OLDER_THAN_30_DAYS("30 天前"),
    ALL_FILES("全部文件"),
}

@Composable
private fun CleanupSheetContent(
    selectedMode: CleanupMode,
    onModeSelected: (CleanupMode) -> Unit,
    onConfirm: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp),
    ) {
        Text("清理文件？", style = MaterialTheme.typography.headlineSmall)
        Text(
            "选择需要清理的文件。删除后无法恢复。",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp, bottom = 12.dp),
        )
        CleanupMode.entries.forEach { mode ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .selectable(
                        selected = selectedMode == mode,
                        onClick = { onModeSelected(mode) },
                        role = Role.RadioButton,
                    )
                    .padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = selectedMode == mode, onClick = null)
                Text(mode.label, modifier = Modifier.padding(start = 16.dp))
            }
        }
        Spacer(Modifier.height(12.dp))
        TextButton(
            modifier = Modifier.align(Alignment.End),
            onClick = onConfirm,
        ) {
            Text("清理")
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
internal fun FileItem(
    file: ManagedFileEntity,
    fileOnDisk: File,
    onDelete: () -> Unit,
    selecting: Boolean,
    selected: Boolean,
    enabled: Boolean,
    onSelectedChange: (Boolean) -> Unit,
    onPreview: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var previewLoading by remember(fileOnDisk) { mutableStateOf(false) }
    DisposableEffect(fileOnDisk, lifecycle, previewLoading) {
        var trace: TaskWatchdog.Trace? = null
        fun updateTrace() {
            if (previewLoading && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                if (trace == null) trace = LoadingDiagnostics.begin(context, "files.preview").apply {
                    stage("waiting for local image request while visible")
                }
            } else {
                trace?.close()
                trace = null
            }
        }
        val observer = LifecycleEventObserver { _, _ -> updateTrace() }
        lifecycle.addObserver(observer)
        updateTrace()
        onDispose { lifecycle.removeObserver(observer); trace?.close() }
    }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                when {
                    selecting -> Modifier.clickable(enabled = enabled) { onSelectedChange(!selected) }
                    file.mimeType.startsWith("image/") && onPreview != null ->
                        Modifier.clickable(enabled = enabled, onClick = onPreview)
                    else -> Modifier
                }
            ),
        border = if (selecting && selected) {
            BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
        } else null,
        colors = CardDefaults.cardColors(
            containerColor = if (selecting && selected) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
            } else {
                CustomColors.listItemColors.containerColor
            }
        )
    ) {
        Column {
            Box(
                modifier = Modifier.fillMaxWidth()
            ) {
                if (file.mimeType.startsWith("image/")) {
                    AsyncImage(
                        model = fileOnDisk,
                        contentDescription = file.displayName,
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(4f / 3f),
                        contentScale = ContentScale.Crop,
                        onLoading = { previewLoading = true },
                        onSuccess = { previewLoading = false },
                        onError = { previewLoading = false },
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(4f / 3f),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = HugeIcons.Image02,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                if (selecting) {
                    Checkbox(
                        checked = selected,
                        onCheckedChange = null,
                        enabled = enabled,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(6.dp),
                    )
                } else IconButton(
                    onClick = onDelete,
                    enabled = enabled,
                    modifier = Modifier.align(Alignment.TopEnd)
                ) {
                    Icon(
                        HugeIcons.Delete01,
                        contentDescription = stringResource(R.string.setting_files_page_delete_content_description)
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp)
            ) {
                Text(
                    text = file.displayName,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = file.mimeType,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = formatBytes(file.sizeBytes),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

internal fun formatBytes(bytes: Long): String {
    if (bytes < 1024) return "${bytes}B"
    val kb = bytes / 1024.0
    if (kb < 1024) return String.format("%.1fKB", kb)
    val mb = kb / 1024.0
    if (mb < 1024) return String.format("%.1fMB", mb)
    val gb = mb / 1024.0
    return String.format("%.1fGB", gb)
}
