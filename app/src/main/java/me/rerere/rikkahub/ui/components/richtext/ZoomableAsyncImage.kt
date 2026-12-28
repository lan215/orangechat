/*
 * 西瓜瓣 WatermelonChat
 * 衍生自 RikkaHub (https://github.com/rikkahub/rikkahub)，原作者 RE
 * 本项目基于 GNU AGPL v3 开源，详见根目录 LICENSE 文件
 */

package me.rerere.rikkahub.ui.components.richtext

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.DefaultAlpha
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.request.crossfade
import coil3.request.placeholder
import me.rerere.rikkahub.R
import me.rerere.rikkahub.ui.components.ui.ImagePreviewDialog
import me.rerere.rikkahub.ui.components.ui.LocalExportContext
import me.rerere.rikkahub.ui.modifier.shimmer
import me.rerere.rikkahub.ui.theme.LocalDarkMode
import kotlin.math.max
import kotlin.math.min

@Composable
fun ZoomableAsyncImage(
    model: String?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    alignment: Alignment = Alignment.Center,
    contentScale: ContentScale = ContentScale.Fit,
    alpha: Float = DefaultAlpha,
    onLongClick: (() -> Unit)? = null,
    onDoubleClick: (() -> Unit)? = null,
    onClick: (() -> Unit)? = null,
) {
    var showImageViewer by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val placeholder = if(LocalDarkMode.current) R.drawable.placeholder_dark else R.drawable.placeholder
    val export = LocalExportContext.current
    val coilModel = ImageRequest.Builder(context)
        .data(model)
        .placeholder(placeholder)
        .crossfade(false)
        .allowHardware(!export)
        .build()
    var loading by remember { mutableStateOf(false) }
    AsyncImage(
        model = coilModel,
        contentDescription = contentDescription,
        modifier = modifier
            .shimmer(isLoading = loading)
            .combinedClickable(onClick = onClick ?: { showImageViewer = true }, onLongClick = onLongClick, onDoubleClick = onDoubleClick),
        contentScale = contentScale,
        alpha = alpha,
        alignment = alignment,
        onLoading = {
            loading = true
        },
        onSuccess = {
            loading = false
        },
        onError = {
            loading = false
        },
    )
    if (showImageViewer) {
        ImagePreviewDialog(images = listOf(model ?: "")) {
            showImageViewer = false
        }
    }
}

/**
 * Renders an image clipped cleanly to its exact aspect-ratio-fitted bounds so all four corners
 * receive symmetric rounding without transparent letterboxing clipping off two corners.
 */
@Composable
fun FittedRoundedZoomableAsyncImage(
    model: String?,
    contentDescription: String?,
    shape: Shape,
    minLongestEdge: Dp,
    maxWidth: Dp,
    maxHeight: Dp,
    modifier: Modifier = Modifier,
    alpha: Float = DefaultAlpha,
    onLongClick: (() -> Unit)? = null,
    onDoubleClick: (() -> Unit)? = null,
    onClick: (() -> Unit)? = null,
) {
    var showImageViewer by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val density = LocalDensity.current
    val placeholder = if (LocalDarkMode.current) R.drawable.placeholder_dark else R.drawable.placeholder
    val export = LocalExportContext.current
    val coilModel = ImageRequest.Builder(context)
        .data(model)
        .placeholder(placeholder)
        .crossfade(false)
        .allowHardware(!export)
        .build()
    var loading by remember(model) { mutableStateOf(false) }
    var intrinsicSize by remember(model) { mutableStateOf(Size.Unspecified) }

    val fittedSize = remember(intrinsicSize, density, minLongestEdge, maxWidth, maxHeight) {
        if (!intrinsicSize.isSpecified || intrinsicSize.width <= 0f || intrinsicSize.height <= 0f) {
            null
        } else {
            val rawW = with(density) { intrinsicSize.width.toDp() }.value
            val rawH = with(density) { intrinsicSize.height.toDp() }.value
            val maxW = maxWidth.value
            val maxH = maxHeight.value
            val minEdge = minLongestEdge.value
            val longest = max(rawW, rawH).coerceAtLeast(1f)
            val baseScale = if (longest < minEdge) minEdge / longest else 1f
            val scaledW = rawW * baseScale
            val scaledH = rawH * baseScale
            val clampScale = min(1f, min(maxW / scaledW, maxH / scaledH))
            (scaledW * clampScale).dp to (scaledH * clampScale).dp
        }
    }

    val sizedModifier = if (fittedSize != null) {
        modifier
            .size(width = fittedSize.first, height = fittedSize.second)
            .clip(shape)
    } else {
        modifier
            .sizeIn(minWidth = minLongestEdge, minHeight = minLongestEdge * 0.75f, maxWidth = maxWidth, maxHeight = maxHeight)
            .clip(shape)
    }

    AsyncImage(
        model = coilModel,
        contentDescription = contentDescription,
        modifier = sizedModifier
            .shimmer(isLoading = loading)
            .combinedClickable(
                onClick = onClick ?: { showImageViewer = true },
                onLongClick = onLongClick,
                onDoubleClick = onDoubleClick,
            ),
        contentScale = if (fittedSize != null) ContentScale.FillBounds else ContentScale.Fit,
        alpha = alpha,
        alignment = Alignment.Center,
        onLoading = { loading = true },
        onSuccess = { state ->
            loading = false
            intrinsicSize = state.painter.intrinsicSize
        },
        onError = { loading = false },
    )
    if (showImageViewer) {
        ImagePreviewDialog(images = listOf(model ?: "")) {
            showImageViewer = false
        }
    }
}
