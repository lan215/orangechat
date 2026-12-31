package me.rerere.rikkahub.ui.pages.gongdu

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*
import me.rerere.ai.provider.Modality
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Add01
import me.rerere.hugeicons.stroke.ArrowDown01
import me.rerere.hugeicons.stroke.ArrowLeft01
import me.rerere.hugeicons.stroke.ArrowUp01
import me.rerere.hugeicons.stroke.Favourite
import me.rerere.hugeicons.stroke.Message01
import me.rerere.hugeicons.stroke.Refresh
import me.rerere.hugeicons.stroke.Search01
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.findProvider
import me.rerere.rikkahub.data.files.attachmentReferenceGuard
import me.rerere.rikkahub.data.gongdu.*
import me.rerere.rikkahub.data.model.getChatModelOf
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.service.ChatService
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.rikkahub.ui.theme.AlertDialog
import org.koin.compose.koinInject
import kotlin.math.absoluteValue
import kotlin.uuid.Uuid

/** Entry from the chat attachment menu: the room hub first, then the chosen room. */
@Composable
fun GongduPage(conversationId: String, onNavigateBack: () -> Unit) {
    val toaster = LocalToaster.current
    var room by rememberSaveable { mutableStateOf<String?>(null) }
    BackHandler(enabled = room != null) { room = null }
    when (room) {
        "look" -> GongduLookRoom(conversationId, onNavigateBack = { room = null })
        "read" -> {
            val scope = rememberCoroutineScope()
            val conversations = koinInject<ConversationRepository>()
            val chat = koinInject<ChatService>()
            var sharing by remember { mutableStateOf(false) }
            GongduReadRoom(conversationId, onNavigateBack = { room = null }, onShare = { text ->
                if (!sharing) {
                    sharing = true
                    scope.launch {
                        try {
                            val target = Uuid.parse(conversationId)
                            checkNotNull(conversations.getConversationById(target)) { "当前聊天已删除" }
                            checkNotNull(chat.submitMessage(target, listOf(me.rerere.ai.ui.UIMessagePart.Text(text)))) {
                                "未能加入聊天，请稍后重试"
                            }
                            onNavigateBack()
                        } catch (cancelled: CancellationException) { throw cancelled }
                        catch (error: Exception) { toaster.show(error.message ?: "分享阅读片段失败") }
                        finally { sharing = false }
                    }
                }
            })
        }
        "listen" -> {
            val scope = rememberCoroutineScope()
            val conversations = koinInject<ConversationRepository>()
            val chat = koinInject<ChatService>()
            var sharing by remember { mutableStateOf(false) }
            GongduListenRoom(conversationId, onNavigateBack = { room = null }, onShare = { text ->
                if (!sharing) {
                    sharing = true
                    scope.launch {
                        try {
                            val target = Uuid.parse(conversationId)
                            checkNotNull(conversations.getConversationById(target)) { "当前聊天已删除" }
                            checkNotNull(chat.submitMessage(target, listOf(me.rerere.ai.ui.UIMessagePart.Text(text)))) {
                                "未能加入聊天，请稍后重试"
                            }
                            onNavigateBack()
                        } catch (cancelled: CancellationException) { throw cancelled }
                        catch (error: Exception) { toaster.show(error.message ?: "分享歌曲失败") }
                        finally { sharing = false }
                    }
                }
            })
        }
        else -> GongduHub(
            onNavigateBack = onNavigateBack,
            onEnterRoom = { room = it.id },
            onUnavailableRoom = { toaster.show("这间还在筹备中") },
        )
    }
}

private val GongduTabs = listOf("推荐", "搜索", "消息", "设置")
private val SuggestedKeywords = listOf("周末去哪", "家常菜", "穿搭", "好书", "歌单")
private val TapeRotations = listOf(-3.2f, 2.6f, -1.8f, 3.5f, -2.4f)

@Composable
internal fun GongduLookRoom(conversationId: String, onNavigateBack: () -> Unit) {
    val uriHandler = LocalUriHandler.current
    val repo = koinInject<GongduRepository>()
    val videos = koinInject<GongduVideoReader>()
    val bell = koinInject<GongduDoorbell>()
    val conversations = koinInject<ConversationRepository>()
    val settingsStore = koinInject<SettingsStore>()
    val chat = koinInject<ChatService>()
    val config by repo.configuration.collectAsStateWithLifecycle()
    val setting by repo.setting.collectAsStateWithLifecycle()
    val status by repo.status.collectAsStateWithLifecycle()
    val connected by repo.connected.collectAsStateWithLifecycle()
    val cachedFeeds by repo.cachedFeeds.collectAsStateWithLifecycle()
    val cachedSearchResults by repo.cachedSearchResults.collectAsStateWithLifecycle()
    val cachedSearchKeyword by repo.cachedSearchKeyword.collectAsStateWithLifecycle()
    val settings by settingsStore.settingsFlow.collectAsStateWithLifecycle()
    val id = remember(conversationId) { runCatching { Uuid.parse(conversationId) }.getOrNull() }
    var assistantId by remember(id) { mutableStateOf<Uuid?>(null) }
    var tab by rememberSaveable { mutableIntStateOf(if (config.configured) 0 else 3) }
    var userPickedTab by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(config.configured) {
        if (config.configured && !userPickedTab && tab == 3) {
            tab = 0
        }
    }
    var keyword by rememberSaveable { mutableStateOf(cachedSearchKeyword) }
    var feeds by remember(cachedFeeds) { mutableStateOf(cachedFeeds) }
    var results by remember(cachedSearchResults) { mutableStateOf(cachedSearchResults) }
    var selected by remember { mutableStateOf<GongduNote?>(null) }
    var videoStart by remember(selected?.feed?.id) { mutableStateOf("") }
    var videoEnd by remember(selected?.feed?.id) { mutableStateOf("") }
    var qr by remember { mutableStateOf<String?>(null) }
    var login by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var connecting by remember { mutableStateOf(false) }
    var assistantUpdating by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val displayConnected = connected && !connecting
    val displayStatus = if (connecting && connected) "服务已连接，正在检查登录状态…" else status
    val scope = rememberCoroutineScope()
    fun runAction(showProgress: Boolean = true, action: suspend () -> Unit) {
        if (busy || assistantUpdating) return
        if (showProgress) busy = true else assistantUpdating = true
        message = null
        scope.launch {
            try { action() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { message = error.message ?: "操作未完成，请稍后重试" }
            finally { if (showProgress) busy = false else assistantUpdating = false }
        }
    }
    LaunchedEffect(id) {
        repo.syncConnectionState()
        assistantId = id?.let { conversations.getConversationById(it)?.assistantId }
        bell.start()
    }
    suspend fun share(note: GongduNote, video: Boolean) {
        val target = checkNotNull(id) { "当前聊天不可用，请从聊天中重新打开共度" }
        val conversation = checkNotNull(conversations.getConversationById(target)) { "当前聊天已删除" }
        val currentSettings = settingsStore.settingsFlow.value
        val model = checkNotNull(currentSettings.getChatModelOf(conversation)) { "请先为当前会话选择可用的聊天模型" }
        val vision = Modality.IMAGE in model.inputModalities
        attachmentReferenceGuard.beginWrite().use {
            val parts = if (video) {
                check(vision) { "当前聊天模型未启用识图，请先选择支持图片的模型" }
                fun optionalSeconds(value: String): Double? = if (value.isBlank()) null else
                    requireNotNull(value.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 }) { "补看时间请填写非负秒数" }
                videos.read(note, model, model.findProvider(currentSettings.providers), GongduVideoRequest(optionalSeconds(videoStart), optionalSeconds(videoEnd)))
            } else gongduNoteShareParts(note, vision)
            check(conversations.getConversationById(target)?.assistantId == conversation.assistantId) { "当前聊天的助手已改变，请重新打开笔记" }
            checkNotNull(chat.submitMessage(target, parts)) { "未能加入聊天，请返回聊天后重试" }
            selected = null
            message = "已送到当前聊天，等待机查看"
        }
    }
    val openNote: (GongduFeed) -> Unit = { feed -> runAction { selected = repo.detail(feed) } }

    GongduWaterBackdrop {
        Scaffold(
            containerColor = Color.Transparent,
            topBar = { RoomHeader("一起逛", "小红书 · 一起看，也一起聊", displayConnected, onNavigateBack) },
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding)) {
                RoomTabs(
                    GongduTabs,
                    tab,
                    onSelect = { userPickedTab = true; tab = it },
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
                if (busy) {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                        color = gongduCollagePalette().burgundy,
                        trackColor = gongduCollagePalette().rule.copy(alpha = 0.35f),
                    )
                }
                message?.let { notice ->
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp)
                            .gongduGlass(RoundedCornerShape(3.dp), raised = true, paperColor = gongduCollagePalette().paperBlush)
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        Text(
                            notice,
                            color = gongduCollagePalette().burgundy,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
                when (tab) {
                    0 -> if (!config.configured) EmptyServiceBox { tab = 3 } else FeedGrid(
                        feeds, busy, header = {
                            RecommendationHeader(busy) { runAction { feeds = repo.feeds() } }
                        }, empty = "点「换一批」，把今天想逛的灵感贴进剪贴簿。", onOpen = openNote,
                    )
                    1 -> if (!config.configured) EmptyServiceBox { tab = 3 } else FeedGrid(
                        results, busy, header = {
                            SearchHeader(
                                keyword,
                                onKeywordChange = { keyword = it },
                                busy = busy,
                                onSearch = { word -> keyword = word; runAction { results = repo.search(word) } },
                            )
                        }, empty = "", onOpen = openNote,
                    )
                    2 -> InboxTab(
                        config.configured, setting, id, assistantId, busy,
                        onDoorbell = { enabled ->
                            runAction {
                                if (enabled) {
                                    repo.refreshInbox(includeLikesWhenMuted = false)
                                    repo.setAssistantEnabled(checkNotNull(assistantId), true)
                                }
                                repo.configureDoorbell(checkNotNull(id), checkNotNull(assistantId), enabled)
                            }
                        },
                        onMuteLikes = { enabled ->
                            runAction(showProgress = false) {
                                repo.setMuteLikesAndFavorites(enabled)
                            }
                        },
                        onRefresh = { runAction { repo.refreshInbox(includeLikesWhenMuted = true) } },
                        onAcknowledgeAllPending = {
                            runAction(showProgress = false) {
                                repo.acknowledgeAllPending()
                                message = "已忽略全部待送消息"
                            }
                        },
                        onAcknowledgeLikes = {
                            runAction(showProgress = false) {
                                repo.acknowledgeLikesAndFavorites()
                                message = "已忽略赞和收藏消息"
                            }
                        },
                        onAcknowledgeSelected = { ids ->
                            runAction(showProgress = false) {
                                repo.acknowledgeEvents(ids)
                                message = "已忽略 ${ids.size} 条消息"
                            }
                        },
                        onDeleteSelected = { ids ->
                            runAction(showProgress = false) {
                                repo.deleteEvents(ids)
                                message = "已删除 ${ids.size} 条消息"
                            }
                        },
                    )
                    else -> GongduSetup(
                        config, displayStatus, displayConnected, login, busy,
                        assistantEnabled = assistantId?.let { aid ->
                            settings.assistants.any { it.id == aid && setting.serverId in it.mcpServers }
                        } == true,
                        assistantUpdating = assistantUpdating,
                        onAssistantEnabled = { enabled ->
                            runAction(showProgress = false) {
                                repo.setAssistantEnabled(checkNotNull(assistantId) { "当前聊天不可用" }, enabled)
                            }
                        },
                        onSave = { endpoint, token ->
                            runAction {
                                repo.saveConfiguration(endpoint, token)
                                message = "配置已保存，连接后可扫码登录"
                            }
                        },
                        onConnect = {
                            runAction {
                                connecting = true
                                try {
                                    repo.connect()
                                    login = repo.loginStatus()
                                } finally {
                                    connecting = false
                                }
                            }
                        },
                        onQr = { runAction { qr = repo.loginQrCode() } },
                        onLoginStatus = { runAction { login = repo.loginStatus() } },
                    )
                }
            }
        }
    }
    selected?.let { note ->
        Dialog(
            onDismissRequest = { if (!busy) selected = null },
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) {
            GongduNoteDetail(
                note, busy, message,
                onBack = { selected = null },
                onOriginal = {
                    runCatching { uriHandler.openUri(gongduNoteUrl(note)) }
                        .onFailure { message = "无法打开原文，请检查是否安装浏览器或小红书" }
                },
                onShare = { runAction { share(note, false) } },
            ) {
                if (note.body["video"] is JsonObject) {
                    var expanded by remember(note.feed.id) { mutableStateOf(false) }
                    GongduButton(modifier = Modifier.fillMaxWidth(), enabled = !busy, onClick = { runAction { share(note, true) } }) {
                        Text("让机看视频")
                    }
                    TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) "收起视频选项" else "视频补看片段") }
                    if (expanded) {
                        Text(
                            "按时长抽取最多24帧，带时间标记；声音由支持音频的模型直接分析，或用语音识别读取对白。",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                videoStart, { videoStart = it },
                                modifier = Modifier.weight(1f),
                                label = { Text("补看起点（秒）") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            )
                            OutlinedTextField(
                                videoEnd, { videoEnd = it },
                                modifier = Modifier.weight(1f),
                                label = { Text("补看终点（秒）") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            )
                        }
                        Text(
                            "留空看全片概览；填写后补看指定片段，每次最多30秒。授权当前助手使用小红书后，机也可自主补看。仅转写文字时不能分析语气、音乐或音效。",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        }
    }
    qr?.let { image ->
        AlertDialog(
            onDismissRequest = { qr = null },
            title = { Text("小红书扫码登录") },
            text = {
                Column {
                    AsyncImage(image, contentDescription = "小红书登录二维码", modifier = Modifier.size(260.dp))
                    Text("二维码会过期，扫码授权后检查登录状态。")
                }
            },
            confirmButton = {
                TextButton(onClick = { qr = null; runAction { login = repo.loginStatus() } }) { Text("检查登录状态") }
            },
            dismissButton = { TextButton(onClick = { qr = null }) { Text("关闭") } },
        )
    }
}

@Composable
internal fun RoomHeader(title: String, subtitle: String, connected: Boolean, onBack: () -> Unit) {
    val p = gongduCollagePalette()
    Column(Modifier.fillMaxWidth().statusBarsPadding()) {
        // Elongated vintage label slip with the wax seal connection stamp pressed onto its right side.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 6.dp, end = 16.dp, top = 8.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .gongduGlass(RoundedCornerShape(4.dp), raised = true),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        HugeIcons.ArrowLeft01,
                        contentDescription = "返回大厅",
                        modifier = Modifier.size(18.dp),
                        tint = p.ink,
                    )
                }
            }
            Box(modifier = Modifier.weight(1f)) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .gongduGlass(
                            RoundedCornerShape(4.dp),
                            raised = true,
                            paperColor = p.paperCream.copy(alpha = 0.95f),
                        )
                        .padding(start = 14.dp, end = 64.dp, top = 8.dp, bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        "SCRAPBOOK · NO.01",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = GongduBook,
                        fontSize = 9.sp,
                        letterSpacing = 1.6.sp,
                        color = p.inkMuted,
                        maxLines = 1,
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            title,
                            style = MaterialTheme.typography.titleLarge,
                            fontFamily = GongduBook,
                            fontWeight = FontWeight.Normal,
                            letterSpacing = 1.0.sp,
                            color = p.ink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        CollageButterfly(size = 22.dp, rotationDegrees = -10f)
                    }
                    Text(
                        subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Normal,
                        color = p.inkSoft,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                // Photorealistic sculpted wax seal stamped directly onto the right end of the elongated label slip.
                ConnectionChip(
                    connected = connected,
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .offset(x = (-8).dp, y = 1.dp),
                )
            }
        }
    }
}

@Composable
internal fun ConnectionChip(connected: Boolean, modifier: Modifier = Modifier) {
    WaxSealConnectionBadge(connected = connected, modifier = modifier)
}

/** Vintage folder index-card tabs resting on an archival baseline rule. */
@Composable
internal fun RoomTabs(tabs: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    val p = gongduCollagePalette()
    Column(modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            tabs.forEachIndexed { index, title ->
                val active = index == selected
                val tabShape = RoundedCornerShape(topStart = 5.dp, topEnd = 5.dp, bottomStart = 2.dp, bottomEnd = 2.dp)
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 42.dp)
                        .then(
                            if (active) {
                                Modifier.gongduGlass(tabShape, raised = true, paperColor = p.paperCream)
                            } else {
                                Modifier
                                    .clip(tabShape)
                                    .background(p.paperKraft.copy(alpha = 0.94f), tabShape)
                                    .border(0.75.dp, p.rule.copy(alpha = 0.78f), tabShape)
                            }
                        )
                        .selectable(selected = active, role = Role.Tab, onClick = { onSelect(index) })
                        .padding(horizontal = 4.dp, vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.labelLarge,
                        fontFamily = if (active) GongduBook else GongduSans,
                        maxLines = 1,
                        letterSpacing = if (active) 0.6.sp else 0.sp,
                        color = if (active) p.burgundy else p.inkSoft,
                    )
                    Spacer(Modifier.height(3.dp))
                    Box(
                        Modifier
                            .width(if (active) 18.dp else 0.dp)
                            .height(2.dp)
                            .background(if (active) p.burgundy else Color.Transparent),
                    )
                }
            }
        }
        HorizontalDivider(thickness = 0.9.dp, color = p.rule.copy(alpha = 0.9f))
    }
}

@Composable
private fun EmptyServiceBox(onConfigure: () -> Unit) {
    Box(Modifier.fillMaxSize().padding(20.dp)) { GongduEmptyService(onConfigure) }
}

@Composable
internal fun FeedGrid(
    feeds: List<GongduFeed>, busy: Boolean, header: @Composable () -> Unit, empty: String, onOpen: (GongduFeed) -> Unit,
) {
    val p = gongduCollagePalette()
    LazyVerticalStaggeredGrid(
        columns = StaggeredGridCells.Fixed(2),
        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalItemSpacing = 16.dp,
        modifier = Modifier.fillMaxSize(),
    ) {
        item(span = StaggeredGridItemSpan.FullLine) {
            Box(Modifier.padding(horizontal = 2.dp, vertical = 4.dp)) { header() }
        }
        if (feeds.isEmpty() && empty.isNotBlank()) {
            item(span = StaggeredGridItemSpan.FullLine) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp)
                        .gongduGlass(RoundedCornerShape(4.dp), paperColor = p.paperCream)
                        .padding(horizontal = 18.dp, vertical = 22.dp),
                ) {
                    Text(
                        empty,
                        style = MaterialTheme.typography.bodyMedium,
                        color = p.inkSoft,
                    )
                }
            }
        }
        items(feeds, key = { it.id }) { feed -> FeedCard(feed, enabled = !busy) { onOpen(feed) } }
    }
}

/** Mixed-stationery collage feed card: polaroid mat + alternating grid/ruled/cream paper + tape or wire paperclip. */
@Composable
internal fun FeedCard(feed: GongduFeed, enabled: Boolean, onClick: () -> Unit) {
    val p = gongduCollagePalette()
    val seed = remember(feed.id) { feed.id.hashCode().absoluteValue }
    val paperColor = p.cardPapers[seed % 3]
    val pattern = when (seed % 3) {
        1 -> CollagePaperPattern.GRID
        2 -> CollagePaperPattern.RULED
        else -> CollagePaperPattern.PLAIN
    }
    val usePaperclip = seed % 3 == 1
    val tapeColor = p.tapeColors[seed % p.tapeColors.size]
    val tapeAngle = TapeRotations[seed % TapeRotations.size]
    val shape = RoundedCornerShape(3.dp)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp),
    ) {
        Card(
            onClick = onClick,
            enabled = enabled,
            shape = shape,
            colors = CardDefaults.cardColors(
                containerColor = Color.Transparent,
                disabledContainerColor = Color.Transparent,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .gongduGlass(shape, paperColor = paperColor, pattern = pattern),
        ) {
            Column(Modifier.fillMaxWidth()) {
                // Mounted print border around cover image (polaroid / scrapbook clipping mat).
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 7.dp, end = 7.dp, top = 11.dp)
                        .border(0.7.dp, p.rule.copy(alpha = 0.8f), RoundedCornerShape(2.dp))
                        .clip(RoundedCornerShape(2.dp)),
                ) {
                    if (feed.cover.isNotBlank()) {
                        val context = LocalContext.current
                        val coverRequest = remember(context, feed.cover) {
                            ImageRequest.Builder(context)
                                .data(feed.cover)
                                .size(480)
                                .crossfade(160)
                                .build()
                        }
                        AsyncImage(
                            coverRequest,
                            contentDescription = feed.title,
                            contentScale = ContentScale.FillWidth,
                            modifier = Modifier.fillMaxWidth().heightIn(max = 260.dp),
                        )
                    } else {
                        CoverPlaceholder(feed.title)
                    }
                }
                Column(
                    Modifier.padding(start = 10.dp, end = 10.dp, top = 9.dp, bottom = 11.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    Text(
                        cleanSummary(feed.title),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Normal,
                        color = p.ink,
                        lineHeight = 20.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (feed.author.isNotBlank()) {
                        TicketRuleDivider(color = p.rule.copy(alpha = 0.65f))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            InitialAvatar(feed.author, 18.dp)
                            Text(
                                feed.author,
                                style = MaterialTheme.typography.labelSmall,
                                color = p.inkSoft,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                if (seed % 2 == 0) "♡" else "✦",
                                fontSize = 9.5.sp,
                                color = p.burgundy.copy(alpha = 0.7f),
                            )
                        }
                    }
                }
            }
        }
        if (usePaperclip) {
            WirePaperclip(
                rotationDegrees = if (seed % 2 == 0) 11f else -9f,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = (-10).dp, y = (-8).dp),
            )
        } else {
            WashiTapeStrip(
                tint = tapeColor,
                rotationDegrees = tapeAngle,
                width = 48.dp,
                height = 13.dp,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .offset(y = (-5).dp),
            )
        }
    }
}

@Composable
private fun InitialAvatar(name: String, size: androidx.compose.ui.unit.Dp) {
    val p = gongduCollagePalette()
    Box(
        Modifier
            .size(size)
            .clip(CircleShape)
            .background(p.paperKraft)
            .border(0.7.dp, p.rule, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            name.trim().take(1).ifBlank { "?" },
            color = p.ink,
            fontFamily = GongduBook,
            fontSize = (size.value * 0.48f).sp,
            maxLines = 1,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SearchHeader(keyword: String, onKeywordChange: (String) -> Unit, busy: Boolean, onSearch: (String) -> Unit) {
    val p = gongduCollagePalette()
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .gongduGlass(RoundedCornerShape(4.dp), inset = true, paperColor = p.paperCream),
        ) {
            OutlinedTextField(
                value = keyword,
                onValueChange = onKeywordChange,
                singleLine = true,
                shape = RoundedCornerShape(4.dp),
                placeholder = { Text("想和机一起看什么？", color = p.inkMuted) },
                leadingIcon = { Icon(HugeIcons.Search01, contentDescription = null, tint = p.inkSoft) },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { if (!busy && keyword.isNotBlank()) onSearch(keyword.trim()) }),
                colors = OutlinedTextFieldDefaults.colors(
                    unfocusedBorderColor = Color.Transparent,
                    focusedBorderColor = p.burgundy.copy(alpha = 0.65f),
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                ),
                modifier = Modifier.fillMaxWidth(),
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = p.ink),
            )
        }
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            SuggestedKeywords.forEach { word ->
                GongduButton(
                    onClick = { onSearch(word) },
                    enabled = !busy,
                    ticket = true,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                ) {
                    Text("♡", fontSize = 10.sp, color = p.burgundy.copy(alpha = 0.8f))
                    Spacer(Modifier.width(5.dp))
                    Text(word, style = MaterialTheme.typography.labelMedium, maxLines = 1)
                }
            }
        }
    }
}

internal enum class InboxKind { Follow, Like, Comment, Other }

/** The service only returns a summary line; infer the badge from its wording. */
/** Only explicit verbs decide the kind; a comment such as "好喜欢这篇" must not be shown as a like. */
internal fun inboxKind(summary: String): InboxKind {
    val body = splitInboxSummary(summary).second
    return when {
        listOf("关注了", "关注你").any { it in body } -> InboxKind.Follow
        listOf("赞了", "收藏了").any { it in body } -> InboxKind.Like
        listOf("评论了", "回复了", "@了").any { it in body } -> InboxKind.Comment
        else -> InboxKind.Other
    }
}

/** Split "名字：内容" produced by the codec into name and body. */
internal fun splitInboxSummary(summary: String): Pair<String, String> {
    val index = summary.indexOf('：')
    return if (index in 1..24) summary.take(index) to summary.drop(index + 1) else "" to summary
}

/** Strip markdown/template markers such as `$`, `#话题[话题]#` brackets and emphasis that leak into summaries. */
internal fun cleanSummary(text: String): String = text
    .replace(Regex("\\[[^\\]]{1,12}R?\\]"), "")
    .replace(Regex("[$*_`~]+"), "")
    .replace(Regex("\\s+"), " ")
    .trim()

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun InboxTab(
    configured: Boolean,
    setting: GongduSetting,
    conversationId: Uuid?,
    assistantId: Uuid?,
    busy: Boolean,
    onDoorbell: (Boolean) -> Unit,
    onRefresh: () -> Unit,
    onMuteLikes: (Boolean) -> Unit = {},
    onAcknowledgeAllPending: () -> Unit = {},
    onAcknowledgeLikes: () -> Unit = {},
    onAcknowledgeSelected: (Set<String>) -> Unit = {},
    onDeleteSelected: (Set<String>) -> Unit = {},
) {
    val p = gongduCollagePalette()
    // Acknowledged means delivered to chat (or initial sync), not read by the user.
    // Keep pending deliveries first, newest first within each group.
    val events = remember(setting.inbox.events) {
        setting.inbox.events.asReversed().sortedBy { it.acknowledged }
    }
    val pendingEvents = remember(events) { events.filterNot { it.acknowledged } }
    val pendingLikeCount = remember(pendingEvents) { pendingEvents.count(::isLikeOrFavoriteEvent) }
    var selecting by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    LaunchedEffect(events) {
        val validIds = events.mapTo(mutableSetOf()) { it.id }
        val pruned = selectedIds.intersect(validIds)
        if (pruned.size != selectedIds.size) selectedIds = pruned
        if (events.isEmpty() && selecting) selecting = false
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Box(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                Card(
                    shape = RoundedCornerShape(4.dp),
                    colors = roomCardColors(),
                    modifier = Modifier.fillMaxWidth().gongduGlass(RoundedCornerShape(4.dp), paperColor = p.paperCream),
                ) {
                    Column(Modifier.fillMaxWidth()) {
                        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                                Text("新消息告诉当前聊天", style = MaterialTheme.typography.titleSmall, color = p.ink)
                                Text(
                                    "跟随此助手当前打开的聊天；没有打开对应聊天时，互动留在收件箱。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = p.inkSoft,
                                )
                            }
                            GongduSwitch(
                                checked = setting.doorbellEnabled && (setting.doorbellAssistantId?.let { it == assistantId } ?: (setting.targetConversationId == conversationId)),
                                enabled = configured && !busy && assistantId != null,
                                onCheckedChange = onDoorbell,
                            )
                        }
                        TicketRuleDivider(Modifier.padding(horizontal = 16.dp))
                        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                                Text("点赞收藏不通知", style = MaterialTheme.typography.titleSmall, color = p.ink)
                                Text(
                                    "开启后，赞了/收藏类互动不会推送到聊天，也不计入待送消息。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = p.inkSoft,
                                )
                            }
                            GongduSwitch(
                                checked = setting.muteLikesAndFavorites,
                                enabled = !busy,
                                onCheckedChange = onMuteLikes,
                            )
                        }
                    }
                }
                WashiTapeStrip(
                    tint = p.tapeWine,
                    rotationDegrees = -2.2f,
                    width = 56.dp,
                    height = 13.dp,
                    modifier = Modifier.align(Alignment.TopEnd).offset(x = (-18).dp, y = (-5).dp),
                )
            }
        }
        item {
            Row(
                Modifier
                    .fillMaxWidth()
                    .gongduGlass(
                        RoundedCornerShape(4.dp),
                        raised = true,
                        paperColor = p.paperCream.copy(alpha = 0.94f),
                    )
                    .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val pending = pendingEvents.size
                SectionTitle("消息", if (pending > 0) "$pending 条待送到聊天" else "暂无待送到聊天的消息", Modifier.weight(1f))
                if (events.isNotEmpty()) {
                    TextButton(enabled = !busy, onClick = {
                        selecting = !selecting
                        if (!selecting) selectedIds = emptySet()
                    }) {
                        Text(if (selecting) "完成" else "批量处理")
                    }
                }
                TextButton(enabled = configured && !busy, onClick = onRefresh) {
                    Icon(HugeIcons.Refresh, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("检查新消息")
                }
            }
        }
        if (selecting && events.isNotEmpty()) {
            item {
                val allSelected = selectedIds.size == events.size
                Card(
                    shape = RoundedCornerShape(4.dp),
                    colors = roomCardColors(),
                    modifier = Modifier.fillMaxWidth().gongduGlass(RoundedCornerShape(4.dp), paperColor = p.paperKraft),
                ) {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        TextButton(onClick = {
                            selectedIds = if (allSelected) emptySet() else events.mapTo(mutableSetOf()) { it.id }
                        }) { Text(if (allSelected) "取消全选" else "全选 (${events.size})") }
                        if (pendingEvents.isNotEmpty()) {
                            TextButton(onClick = {
                                selectedIds = pendingEvents.mapTo(mutableSetOf()) { it.id }
                            }) { Text("选待送 (${pendingEvents.size})") }
                        }
                        TextButton(
                            enabled = selectedIds.isNotEmpty() && !busy,
                            onClick = {
                                val ids = selectedIds
                                selectedIds = emptySet()
                                selecting = false
                                onAcknowledgeSelected(ids)
                            },
                        ) { Text("标记忽略 (${selectedIds.size})") }
                        TextButton(
                            enabled = selectedIds.isNotEmpty() && !busy,
                            onClick = {
                                val ids = selectedIds
                                selectedIds = emptySet()
                                selecting = false
                                onDeleteSelected(ids)
                            },
                        ) {
                            Text(
                                "删除 (${selectedIds.size})",
                                color = if (selectedIds.isNotEmpty()) p.burgundy else p.inkMuted,
                            )
                        }
                    }
                }
            }
        } else if (pendingEvents.isNotEmpty()) {
            item {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    GongduButton(
                        enabled = !busy,
                        shape = RoundedCornerShape(3.dp),
                        onClick = onAcknowledgeAllPending,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    ) { Text("全部忽略 (${pendingEvents.size})", style = MaterialTheme.typography.labelMedium) }
                    if (pendingLikeCount > 0) {
                        GongduButton(
                            enabled = !busy,
                            shape = RoundedCornerShape(3.dp),
                            onClick = onAcknowledgeLikes,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        ) { Text("忽略赞和收藏 ($pendingLikeCount)", style = MaterialTheme.typography.labelMedium) }
                    }
                }
            }
        }
        item {
            Card(
                shape = RoundedCornerShape(4.dp),
                colors = roomCardColors(),
                modifier = Modifier.fillMaxWidth().gongduGlass(
                    RoundedCornerShape(4.dp),
                    paperColor = p.paperCream,
                    pattern = CollagePaperPattern.RULED,
                ),
            ) {
                when {
                    !configured -> InboxNote("配置小红书服务后可以接收互动消息。")
                    !setting.inbox.supported -> InboxNote("连接后将检查通知能力；服务不支持通知时，浏览和搜索仍可使用。")
                    events.isEmpty() -> InboxNote("暂时没有新的互动")
                    else -> Column {
                        events.forEachIndexed { index, event ->
                            val isSelected = event.id in selectedIds
                            InboxRow(
                                event = event,
                                selecting = selecting,
                                selected = isSelected,
                                onToggleSelect = if (selecting) {
                                    {
                                        selectedIds = if (isSelected) selectedIds - event.id else selectedIds + event.id
                                    }
                                } else null,
                            )
                            if (index != events.lastIndex) {
                                TicketRuleDivider(Modifier.padding(start = 68.dp, end = 16.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun InboxNote(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = gongduCollagePalette().inkSoft,
        modifier = Modifier.padding(20.dp),
    )
}

@Composable
internal fun InboxRow(
    event: GongduEvent,
    selecting: Boolean = false,
    selected: Boolean = false,
    onToggleSelect: (() -> Unit)? = null,
) {
    val p = gongduCollagePalette()
    val (name, body) = splitInboxSummary(event.summary)
    val kind = inboxKind(event.action.ifBlank { event.summary })
    Row(
        Modifier.fillMaxWidth()
            .then(if (onToggleSelect != null) Modifier.clickable(onClick = onToggleSelect) else Modifier)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        if (selecting) {
            Checkbox(
                checked = selected,
                onCheckedChange = null,
                modifier = Modifier.padding(end = 8.dp),
            )
        }
        Box {
            InitialAvatar(name.ifBlank { "小" }, 40.dp)
            KindBadge(kind, Modifier.align(Alignment.BottomEnd).offset(x = 3.dp, y = 3.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            // Badges group related events; they cannot invent a verb (e.g. 收藏 is not 赞).
            Text(
                name.ifBlank { "小红书互动" },
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Normal,
                color = p.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (body.isNotBlank()) {
                Text(
                    cleanSummary(body),
                    style = MaterialTheme.typography.bodySmall,
                    color = p.inkSoft,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (!event.acknowledged) {
            Box(
                Modifier.padding(start = 8.dp, top = 6.dp).size(8.dp).clip(CircleShape).background(p.burgundy)
            )
        } else {
            Text(
                "已处理",
                style = MaterialTheme.typography.labelSmall,
                color = p.inkMuted,
                modifier = Modifier.padding(start = 8.dp, top = 2.dp),
            )
        }
    }
}

@Composable
private fun KindBadge(kind: InboxKind, modifier: Modifier) {
    val p = gongduCollagePalette()
    val (color, icon) = when (kind) {
        InboxKind.Follow -> p.oliveStamp to HugeIcons.Add01
        InboxKind.Like -> p.burgundy to HugeIcons.Favourite
        InboxKind.Comment -> Color(0xFFB3702D) to HugeIcons.Message01
        InboxKind.Other -> return
    }
    Box(
        modifier.size(18.dp).clip(CircleShape).background(p.paperCream).padding(2.dp)
            .clip(CircleShape).background(color),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, contentDescription = null, tint = Color(0xFFFCF8F0), modifier = Modifier.size(10.dp)) }
}

@Composable
internal fun GongduEmptyService(onConfigure: () -> Unit) {
    val p = gongduCollagePalette()
    Box(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .gongduGlass(RoundedCornerShape(4.dp), paperColor = p.paperCream, pattern = CollagePaperPattern.RULED)
                .padding(horizontal = 20.dp, vertical = 22.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                "ROMANCE · SCRAPBOOK",
                fontFamily = GongduBook,
                fontSize = 9.5.sp,
                letterSpacing = 1.4.sp,
                color = p.inkMuted,
            )
            Text("一起逛小红书", style = MaterialTheme.typography.titleLarge, fontFamily = GongduBook, color = p.ink)
            TicketRuleDivider(ornament = "♡")
            Text(
                "小红书服务还没有配置。先连接你自己的服务，之后就能扫码登录、浏览笔记和接收互动。",
                style = MaterialTheme.typography.bodyMedium,
                color = p.inkSoft,
            )
            GongduButton(onClick = onConfigure, emphasized = true) { Text("配置小红书服务") }
        }
        WashiTapeStrip(
            tint = p.tapeGold,
            rotationDegrees = -2.0f,
            width = 82.dp,
            height = 15.dp,
            modifier = Modifier.align(Alignment.TopCenter).offset(y = (-7).dp),
        )
        CollageWaxSeal(
            size = 38.dp,
            rotationDegrees = -8f,
            modifier = Modifier.align(Alignment.BottomEnd).offset(x = (-14).dp, y = (-12).dp),
        )
    }
}

@Composable
internal fun GongduSetup(
    config: GongduConfiguration, status: String, connected: Boolean, login: String, busy: Boolean,
    assistantEnabled: Boolean, onSave: (String, String) -> Unit, onConnect: () -> Unit, onQr: () -> Unit,
    onLoginStatus: () -> Unit, onAssistantEnabled: (Boolean) -> Unit,
    assistantUpdating: Boolean = false,
) {
    val p = gongduCollagePalette()
    var endpoint by remember(config.endpoint) { mutableStateOf(config.endpoint) }
    var token by remember(config.token) { mutableStateOf(config.token) }
    // Service fields stay folded away once configured; first-time setup opens them directly.
    var advanced by rememberSaveable { mutableStateOf(!config.configured) }
    var userToggledAdvanced by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(config.configured) {
        if (config.configured && !userToggledAdvanced) {
            advanced = false
        }
    }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item { AccountCard(connected, login, busy, onQr, onLoginStatus) }
        item {
            Card(
                shape = RoundedCornerShape(4.dp),
                colors = roomCardColors(),
                modifier = Modifier.fillMaxWidth().gongduGlass(
                    RoundedCornerShape(4.dp),
                    paperColor = p.paperCream,
                    pattern = CollagePaperPattern.RULED,
                ),
            ) {
                Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("让当前助手使用小红书", style = MaterialTheme.typography.titleSmall, color = p.ink)
                        Text(
                            "启用后，机可以调用服务提供的浏览和互动工具。",
                            style = MaterialTheme.typography.bodySmall,
                            color = p.inkSoft,
                        )
                    }
                    GongduSwitch(
                        assistantEnabled,
                        onCheckedChange = onAssistantEnabled,
                        enabled = config.configured && !busy && !assistantUpdating,
                    )
                }
            }
        }
        item {
            Card(
                shape = RoundedCornerShape(4.dp),
                colors = roomCardColors(),
                modifier = Modifier.fillMaxWidth().gongduGlass(
                    RoundedCornerShape(4.dp),
                    paperColor = p.paperCream,
                    pattern = CollagePaperPattern.RULED,
                ),
            ) {
                Column {
                    Row(
                        Modifier.fillMaxWidth().clickable {
                            userToggledAdvanced = true
                            advanced = !advanced
                        }.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("高级设置", style = MaterialTheme.typography.titleSmall, color = p.ink)
                            Text(
                                status,
                                style = MaterialTheme.typography.bodySmall,
                                color = p.inkSoft,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Icon(
                            if (advanced) HugeIcons.ArrowUp01 else HugeIcons.ArrowDown01,
                            contentDescription = if (advanced) "收起" else "展开",
                            tint = p.inkSoft,
                        )
                    }
                    if (advanced) {
                        TicketRuleDivider(Modifier.padding(horizontal = 16.dp))
                        Column(
                            Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            OutlinedTextField(
                                endpoint, { endpoint = it },
                                enabled = !busy,
                                label = { Text("服务地址") },
                                placeholder = { Text("https://你的服务地址/mcp") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                token, { token = it },
                                enabled = !busy,
                                label = { Text("访问令牌（如服务需要）") },
                                visualTransformation = PasswordVisualTransformation(),
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                GongduButton(
                                    enabled = !busy && endpoint.isNotBlank(),
                                    emphasized = true,
                                    onClick = { onSave(endpoint, token) },
                                ) { Text("保存配置") }
                                GongduButton(
                                    enabled = !busy && config.configured,
                                    onClick = onConnect,
                                ) { Text("连接服务") }
                            }
                        }
                    }
                }
            }
        }
        item {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .gongduGlass(
                        RoundedCornerShape(4.dp),
                        paperColor = p.paperCream.copy(alpha = 0.92f),
                    )
                    .padding(horizontal = 14.dp, vertical = 10.dp),
            ) {
                Text(
                    "发帖、评论等公开操作沿用聊天里的工具确认设置。服务地址与小红书账号登录是两步，连接成功后仍需检查登录状态。",
                    style = MaterialTheme.typography.bodySmall,
                    color = p.inkSoft,
                )
            }
        }
    }
}

@Composable
private fun AccountCard(connected: Boolean, login: String, busy: Boolean, onQr: () -> Unit, onLoginStatus: () -> Unit) {
    val p = gongduCollagePalette()
    Box(Modifier.fillMaxWidth().padding(top = 6.dp)) {
        Card(
            shape = RoundedCornerShape(4.dp),
            colors = roomCardColors(),
            modifier = Modifier.fillMaxWidth().gongduGlass(RoundedCornerShape(4.dp), paperColor = p.paperCream),
        ) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    // Vintage burgundy wax-seal monogram.
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(CircleShape)
                            .background(p.burgundy.copy(alpha = 0.14f))
                            .border(1.2.dp, p.burgundy.copy(alpha = 0.7f), CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("红", color = p.burgundy, fontFamily = GongduBook, fontSize = 18.sp)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("小红书账号", style = MaterialTheme.typography.titleSmall, color = p.ink)
                        Text(
                            login.ifBlank { if (connected) "尚未检查登录状态" else "连接服务后可扫码登录" },
                            style = MaterialTheme.typography.bodySmall,
                            color = p.inkSoft,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                TicketRuleDivider()
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    GongduButton(enabled = connected && !busy, emphasized = connected, onClick = onQr) { Text("扫码登录") }
                    GongduButton(enabled = connected && !busy, onClick = onLoginStatus) { Text("检查登录状态") }
                }
            }
        }
        WashiTapeStrip(
            tint = p.tapeBlush,
            rotationDegrees = 2.5f,
            width = 58.dp,
            height = 13.dp,
            modifier = Modifier.align(Alignment.TopEnd).offset(x = (-16).dp, y = (-5).dp),
        )
    }
}

/** The shared collage modifier supplies each card surface. */
@Composable
internal fun roomCardColors() = CardDefaults.cardColors(containerColor = Color.Transparent)

@Composable
internal fun roomCardBorder() = BorderStroke(0.8.dp, gongduCollagePalette().rule.copy(alpha = 0.75f))

@Composable
internal fun SectionTitle(title: String, subtitle: String, modifier: Modifier = Modifier) {
    val p = gongduCollagePalette()
    Column(modifier) {
        Text(title, style = MaterialTheme.typography.titleMedium, fontFamily = GongduBook, color = p.ink)
        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = p.inkSoft)
    }
}

/** Archival specimen placeholder for notes without a cover; height varies slightly so the grid stays staggered. */
@Composable
internal fun CoverPlaceholder(title: String) {
    val p = gongduCollagePalette()
    val height = 144 + (title.hashCode().mod(5)) * 16
    Box(
        Modifier
            .fillMaxWidth()
            .height(height.dp)
            .background(Brush.verticalGradient(listOf(p.paperKraft, p.paperCream)))
            .padding(10.dp)
            .border(0.6.dp, p.rule.copy(alpha = 0.7f), RoundedCornerShape(2.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("✦", color = p.inkMuted.copy(alpha = 0.55f), fontSize = 15.sp)
            Text(
                "CLIPPING",
                fontFamily = GongduBook,
                fontSize = 8.sp,
                letterSpacing = 1.6.sp,
                color = p.inkMuted.copy(alpha = 0.55f),
            )
        }
    }
}

@Composable
internal fun RecommendationHeading(modifier: Modifier = Modifier) {
    val p = gongduCollagePalette()
    Column(
        modifier
            .gongduGlass(
                RoundedCornerShape(4.dp),
                raised = true,
                paperColor = p.paperCream.copy(alpha = 0.94f),
            )
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            "CURATED CLIPPINGS",
            fontFamily = GongduBook,
            fontSize = 9.sp,
            letterSpacing = 1.4.sp,
            color = p.inkMuted,
        )
        Text(
            "挑一篇，带回聊天",
            style = MaterialTheme.typography.titleMedium,
            fontFamily = GongduBook,
            fontWeight = FontWeight.Normal,
            color = p.ink,
        )
        GongduCelestialRule(p.rule)
    }
}

@Composable
internal fun RecommendationHeader(busy: Boolean, onRefresh: () -> Unit) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        RecommendationHeading(Modifier.weight(1f))
        GongduButton(
            enabled = !busy,
            onClick = onRefresh,
            ticket = true,
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
        ) {
            Icon(HugeIcons.Refresh, null, Modifier.size(14.dp))
            Spacer(Modifier.width(5.dp))
            Text("换一批", style = MaterialTheme.typography.labelMedium)
        }
    }
}
