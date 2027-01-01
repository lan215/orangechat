package me.rerere.rikkahub.ui.pages.gongdu

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import kotlinx.serialization.json.*
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.ArrowLeft01
import me.rerere.rikkahub.data.gongdu.*
import me.rerere.rikkahub.ui.components.ui.ImagePreviewDialog

/** A vintage scrapbook reader for the actual service response, not an embedded or simulated official app. */
@Composable
internal fun GongduNoteDetail(
    note: GongduNote, busy: Boolean, message: String?, onBack: () -> Unit,
    onOriginal: () -> Unit, onShare: () -> Unit,
    videoActions: @Composable ColumnScope.() -> Unit = {},
) {
    val images = remember(note) { note.images }
    var preview by remember(note.feed.id) { mutableStateOf<String?>(null) }
    val author = note.feed.author.ifBlank { "作者未提供" }
    GongduWaterBackdrop {
        val p = gongduCollagePalette()
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            // Archival top bar slip.
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 8.dp)
                    .gongduGlass(RoundedCornerShape(4.dp), raised = true, paperColor = p.paperCream)
                    .padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack, enabled = !busy) {
                    Icon(HugeIcons.ArrowLeft01, contentDescription = "关闭笔记", tint = p.ink)
                }
                val avatar = note.body.obj("user")?.str("avatar", "image", "avatarUrl")
                    ?.let(GongduToolResultPolicy::normalizedImageUrl)
                if (avatar != null) {
                    AsyncImage(
                        avatar,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .border(0.8.dp, p.rule, CircleShape),
                    )
                } else {
                    Box(
                        Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(p.paperKraft)
                            .border(0.8.dp, p.rule, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            author.take(1),
                            fontFamily = GongduBook,
                            fontWeight = FontWeight.Normal,
                            color = p.ink,
                        )
                    }
                }
                Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                    Text(
                        author,
                        style = MaterialTheme.typography.titleSmall,
                        color = p.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        "小红书 · 一起逛",
                        style = MaterialTheme.typography.labelSmall,
                        color = p.inkSoft,
                    )
                }
                TextButton(onClick = onOriginal) { Text("打开原文", maxLines = 1) }
            }
            if (busy) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp),
                    color = p.burgundy,
                    trackColor = p.rule.copy(alpha = 0.35f),
                )
            }
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth().testTag("gongdu-note-body"),
                contentPadding = PaddingValues(top = 6.dp, bottom = 22.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                item {
                    if (images.isEmpty()) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp)
                                .height(150.dp)
                                .gongduGlass(RoundedCornerShape(4.dp), paperColor = p.paperKraft),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                "服务未提供可显示的配图，可打开原文查看",
                                style = MaterialTheme.typography.bodySmall,
                                color = p.inkSoft,
                            )
                        }
                    } else {
                        GongduNoteGallery(images, onImageClick = { preview = it })
                    }
                }
                item {
                    // Ruled vintage letter sheet with opaque archival paper so body contrast stays crisp.
                    Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp).padding(top = 8.dp)) {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .gongduGlass(
                                    RoundedCornerShape(4.dp),
                                    paperColor = p.paperCream,
                                    pattern = CollagePaperPattern.RULED,
                                )
                                .padding(horizontal = 18.dp, vertical = 20.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text(
                                "NOTE CLIPPING · ♡",
                                fontFamily = GongduBook,
                                fontSize = 9.sp,
                                letterSpacing = 1.6.sp,
                                color = p.burgundy.copy(alpha = 0.8f),
                            )
                            Text(
                                note.feed.title.replace("[话题]", ""),
                                style = MaterialTheme.typography.titleLarge,
                                fontFamily = GongduBook,
                                fontWeight = FontWeight.Normal,
                                color = p.ink,
                                lineHeight = 30.sp,
                            )
                            TicketRuleDivider(ornament = "✦")
                            Text(
                                note.content.ifBlank { "这篇笔记没有文字正文" }.replace("[话题]", ""),
                                style = MaterialTheme.typography.bodyLarge,
                                color = p.ink,
                                lineHeight = 27.sp,
                            )
                            val stats = note.body.obj("interactInfo") ?: note.body.obj("interact_info")
                            val counts = listOf(
                                "赞" to stats?.str("likedCount", "liked_count"),
                                "收藏" to stats?.str("collectedCount", "collected_count"),
                                "评论" to stats?.str("commentCount", "comment_count"),
                            ).filter { !it.second.isNullOrBlank() }
                                .joinToString("   ·   ") { "${it.second} ${it.first}" }
                            if (counts.isNotBlank()) {
                                TicketRuleDivider(ornament = "♡")
                                Text(
                                    counts,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = p.inkSoft,
                                )
                            }
                            videoActions()
                        }
                        WashiTapeStrip(
                            tint = p.tapeKraft,
                            rotationDegrees = -1.8f,
                            width = 82.dp,
                            height = 15.dp,
                            modifier = Modifier.align(Alignment.TopCenter).offset(y = (-7).dp),
                        )
                        WirePaperclip(
                            rotationDegrees = 11f,
                            modifier = Modifier.align(Alignment.TopEnd).offset(x = (-14).dp, y = (-8).dp),
                        )
                        CollageWaxSeal(
                            size = 32.dp,
                            rotationDegrees = -6f,
                            modifier = Modifier.align(Alignment.BottomEnd).offset(x = (-14).dp, y = (-10).dp),
                        )
                    }
                }
                val comments = note.raw["comments"] ?: note.body["comments"]
                val rows = ((comments as? JsonObject)?.get("list") ?: comments) as? JsonArray
                if (!rows.isNullOrEmpty()) {
                    item {
                        Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp).padding(top = 6.dp)) {
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .gongduGlass(
                                        RoundedCornerShape(4.dp),
                                        paperColor = p.paperGrid,
                                        pattern = CollagePaperPattern.GRID,
                                    )
                                    .padding(18.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text(
                                    "评论预览",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontFamily = GongduBook,
                                    color = p.ink,
                                )
                                TicketRuleDivider()
                                rows.take(3).forEachIndexed { idx, row ->
                                    val comment = row as? JsonObject
                                    val text = comment?.str("content", "text").orEmpty()
                                    if (text.isNotBlank()) {
                                        val user = (comment?.obj("userInfo") ?: comment?.obj("user"))
                                            ?.str("nickname", "nickName").orEmpty()
                                        Text(
                                            listOf(user, text).filter(String::isNotBlank).joinToString("："),
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = p.ink,
                                            maxLines = 4,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        if (idx < rows.take(3).lastIndex) {
                                            HorizontalDivider(
                                                thickness = 0.5.dp,
                                                color = p.rule.copy(alpha = 0.45f),
                                            )
                                        }
                                    }
                                }
                                TextButton(onClick = onOriginal) { Text("去原文查看完整互动") }
                            }
                            WashiTapeStrip(
                                tint = p.tapeWine,
                                rotationDegrees = 3.0f,
                                width = 54.dp,
                                height = 13.dp,
                                modifier = Modifier.align(Alignment.TopEnd).offset(x = (-18).dp, y = (-5).dp),
                            )
                        }
                    }
                }
            }
            HorizontalDivider(thickness = 0.8.dp, color = p.rule.copy(alpha = 0.75f))
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(p.paperCream.copy(alpha = 0.88f))
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                message?.let { Text(it, color = p.burgundy, style = MaterialTheme.typography.bodySmall) }
                GongduButton(
                    onClick = onShare,
                    enabled = !busy,
                    emphasized = true,
                    shape = RoundedCornerShape(4.dp),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) {
                    Text(if (busy) "正在送到聊天…" else "和机聊这篇")
                }
                Text(
                    "可附上前 6 张配图，一起聊聊",
                    style = MaterialTheme.typography.labelSmall,
                    color = p.inkSoft,
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                )
            }
        }
    }
    preview?.let { url -> ImagePreviewDialog(listOf(url), onDismissRequest = { preview = null }) }
}

/** Mounted polaroid / contact-sheet gallery with archival paper mat and film counter stamp. */
@Composable
internal fun GongduNoteGallery(images: List<GongduImage>, onImageClick: (String) -> Unit) {
    val p = gongduCollagePalette()
    val pager = rememberPagerState { images.size }
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .gongduGlass(RoundedCornerShape(4.dp), paperColor = p.paperCream)
                    .padding(start = 8.dp, end = 8.dp, top = 8.dp, bottom = 12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(0.7.dp, p.rule.copy(alpha = 0.8f), RoundedCornerShape(2.dp))
                        .clip(RoundedCornerShape(2.dp)),
                ) {
                    HorizontalPager(pager, modifier = Modifier.fillMaxWidth().testTag("gongdu-note-gallery")) { page ->
                        val picture = images[page]
                        val ratio = if (picture.width > 0 && picture.height > 0)
                            (picture.width.toFloat() / picture.height).coerceIn(.8f, 1.5f) else .8f
                        var failed by remember(picture.url) { mutableStateOf(false) }
                        var loaded by remember(picture.url) { mutableStateOf(false) }
                        var retry by remember(picture.url) { mutableIntStateOf(0) }
                        Box(
                            Modifier.fillMaxWidth().aspectRatio(ratio).background(p.paperKraft),
                            contentAlignment = Alignment.Center,
                        ) {
                            key(picture.url, retry) {
                                AsyncImage(
                                    picture.url,
                                    contentDescription = "笔记配图 ${picture.index}",
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier.fillMaxSize().clickable(enabled = loaded) { onImageClick(picture.url) },
                                    onSuccess = { loaded = true; failed = false },
                                    onError = { failed = true },
                                )
                            }
                            if (failed) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text("配图暂未加载", style = MaterialTheme.typography.bodyMedium, color = p.ink)
                                    TextButton(onClick = { failed = false; loaded = false; retry++ }) { Text("重试这张") }
                                }
                            } else if (!loaded) {
                                Text(
                                    "正在加载配图…",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = p.inkSoft,
                                )
                            }
                        }
                    }
                    Text(
                        "${pager.currentPage + 1} / ${images.size}",
                        style = MaterialTheme.typography.labelMedium,
                        fontFamily = GongduBook,
                        color = Color(0xFFFCF8F0),
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(10.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(Color(0xFF2B221B).copy(alpha = 0.78f))
                            .border(0.6.dp, Color(0xFFFCF8F0).copy(alpha = 0.35f), RoundedCornerShape(3.dp))
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
            CollageButterfly(
                size = 30.dp,
                rotationDegrees = -14f,
                modifier = Modifier.align(Alignment.BottomStart).offset(x = (-6).dp, y = 6.dp),
            )
        }
        if (images.size > 1) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val start = (pager.currentPage - 3).coerceIn(0, (images.size - 7).coerceAtLeast(0))
                for (index in start until (start + 7).coerceAtMost(images.size)) {
                    Box(
                        Modifier
                            .size(width = if (index == pager.currentPage) 14.dp else 5.dp, height = 5.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(if (index == pager.currentPage) p.burgundy else p.rule),
                    )
                }
            }
        }
    }
}
