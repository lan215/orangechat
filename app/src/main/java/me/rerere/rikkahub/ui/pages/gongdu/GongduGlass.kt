package me.rerere.rikkahub.ui.pages.gongdu

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontSynthesis
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import me.rerere.rikkahub.R

internal val GongduSans = FontFamily(Font(R.font.gongdu_sans_regular, FontWeight.Normal))
private fun TextStyle.gongduRegular() = copy(
    fontFamily = GongduSans, fontWeight = FontWeight.Normal, fontSynthesis = FontSynthesis.None)

internal data class GongduCollagePalette(
    val canvas: Color,
    val paperCream: Color,
    val paperKraft: Color,
    val paperSage: Color,
    val paperRose: Color,
    val ink: Color,
    val inkSoft: Color,
    val inkMuted: Color,
    val stampRed: Color,
    val stampGreen: Color,
    val tapeGold: Color,
    val tapeSage: Color,
    val tapeRose: Color,
    val tapeKraft: Color,
    val rule: Color,
    val shadow: Color,
) {
    val cardPapers: List<Color> get() = listOf(paperCream, paperKraft, paperSage, paperRose)
    val tapeColors: List<Color> get() = listOf(tapeGold, tapeSage, tapeRose, tapeKraft)

    companion object {
        val Light = GongduCollagePalette(
            canvas = Color(0xFFF3EADF),
            paperCream = Color(0xFFFCF8F0),
            paperKraft = Color(0xFFF3E9D8),
            paperSage = Color(0xFFEDF0E7),
            paperRose = Color(0xFFF5E9E3),
            ink = Color(0xFF3B3128),
            inkSoft = Color(0xFF6B5D50),
            inkMuted = Color(0xFF8E7E6E),
            stampRed = Color(0xFFB04E39),
            stampGreen = Color(0xFF536E52),
            tapeGold = Color(0xFFD7B578),
            tapeSage = Color(0xFF9BAE93),
            tapeRose = Color(0xFFCC9B8D),
            tapeKraft = Color(0xFFC5AA87),
            rule = Color(0xFFCBBBA4),
            shadow = Color(0xFF3B3128).copy(alpha = 0.13f),
        )
        val Dark = GongduCollagePalette(
            canvas = Color(0xFF241F1B),
            paperCream = Color(0xFF302B26),
            paperKraft = Color(0xFF38312A),
            paperSage = Color(0xFF2E342D),
            paperRose = Color(0xFF392E2B),
            ink = Color(0xFFECE1D1),
            inkSoft = Color(0xFFC4B5A0),
            inkMuted = Color(0xFF9A8B77),
            stampRed = Color(0xFFD9826C),
            stampGreen = Color(0xFF88AA85),
            tapeGold = Color(0xFF9D8256),
            tapeSage = Color(0xFF6A7D65),
            tapeRose = Color(0xFF9C7065),
            tapeKraft = Color(0xFF89755C),
            rule = Color(0xFF594E42),
            shadow = Color.Black.copy(alpha = 0.36f),
        )
    }
}

@Composable
internal fun gongduCollagePalette(): GongduCollagePalette =
    if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) GongduCollagePalette.Dark else GongduCollagePalette.Light

/** Full bundled regular face keeps device system-font substitutions out of this room. */
@Composable
internal fun GongduRoomTheme(content: @Composable () -> Unit) {
    val t = MaterialTheme.typography
    val dark = MaterialTheme.colorScheme.surface.luminance() < .5f
    val p = if (dark) GongduCollagePalette.Dark else GongduCollagePalette.Light
    val colors = MaterialTheme.colorScheme.copy(
        primary = p.stampRed,
        onPrimary = Color(0xFFFCF8F2),
        primaryContainer = if (dark) Color(0xFF4D3831) else Color(0xFFF0DDD4),
        onPrimaryContainer = if (dark) Color(0xFFF2D6CB) else Color(0xFF6E3325),
        secondaryContainer = p.paperKraft,
        onSecondaryContainer = p.ink,
        surface = p.paperCream,
        surfaceContainerLow = p.paperKraft,
        surfaceContainer = if (dark) Color(0xFF342D27) else Color(0xFFEBE0D1),
        outline = p.inkMuted,
        outlineVariant = p.rule,
        onSurface = p.ink,
        onSurfaceVariant = p.inkSoft,
        error = p.stampRed,
    )
    MaterialTheme(
        colorScheme = colors,
        typography = t.copy(
            displayLarge = t.displayLarge.gongduRegular(), displayMedium = t.displayMedium.gongduRegular(),
            displaySmall = t.displaySmall.gongduRegular(), headlineLarge = t.headlineLarge.gongduRegular(),
            headlineMedium = t.headlineMedium.gongduRegular(), headlineSmall = t.headlineSmall.gongduRegular(),
            titleLarge = t.titleLarge.gongduRegular(), titleMedium = t.titleMedium.gongduRegular(),
            titleSmall = t.titleSmall.gongduRegular(), bodyLarge = t.bodyLarge.gongduRegular(),
            bodyMedium = t.bodyMedium.gongduRegular(), bodySmall = t.bodySmall.gongduRegular(),
            labelLarge = t.labelLarge.gongduRegular(), labelMedium = t.labelMedium.gongduRegular(),
            labelSmall = t.labelSmall.gongduRegular(),
        ),
        content = content,
    )
}

/** Archival scrapbook paper backdrop with delicate dot-grid and editorial margin hairlines. */
@Composable
internal fun GongduWaterBackdrop(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    GongduRoomTheme {
        val dark = MaterialTheme.colorScheme.surface.luminance() < .5f
        val p = gongduCollagePalette()
        CompositionLocalProvider(LocalContentColor provides p.ink) {
            Box(modifier.fillMaxSize().background(p.canvas)) {
                Image(
                    painterResource(if (dark) R.drawable.gongdu_room_paper_dark else R.drawable.gongdu_room_paper),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    alpha = if (dark) 0.55f else 0.72f,
                    modifier = Modifier.matchParentSize(),
                )
                Canvas(Modifier.matchParentSize()) {
                    val step = 24.dp.toPx()
                    val dotColor = p.rule.copy(alpha = if (dark) 0.24f else 0.36f)
                    val dotRadius = 0.85.dp.toPx()
                    var y = step
                    while (y < size.height) {
                        var x = step
                        while (x < size.width) {
                            drawCircle(dotColor, radius = dotRadius, center = Offset(x, y))
                            x += step
                        }
                        y += step
                    }
                    // Subtle vertical notebook margin hairlines at left & right edges.
                    val marginX = 8.dp.toPx()
                    val marginColor = p.rule.copy(alpha = if (dark) 0.22f else 0.34f)
                    drawLine(marginColor, Offset(marginX, 0f), Offset(marginX, size.height), 0.6.dp.toPx())
                    drawLine(
                        marginColor,
                        Offset(size.width - marginX, 0f),
                        Offset(size.width - marginX, size.height),
                        0.6.dp.toPx(),
                    )
                }
                content()
            }
        }
    }
}

/** Tactile cut-paper collage card surface (crisp archival edge + offset desk shadow). */
@Composable
internal fun Modifier.gongduGlass(
    shape: Shape = RoundedCornerShape(4.dp),
    raised: Boolean = false,
    inset: Boolean = false,
    paperColor: Color? = null,
): Modifier {
    val p = gongduCollagePalette()
    val fill = paperColor ?: if (inset) p.paperKraft else p.paperCream
    val borderColor = if (inset) p.rule.copy(alpha = 0.9f) else p.rule.copy(alpha = 0.85f)
    val shadowOffset = when {
        inset -> null
        raised -> DpOffset(1.5.dp, 2.dp)
        else -> DpOffset(2.5.dp, 3.5.dp)
    }
    val shadowed = if (shadowOffset != null) {
        dropShadow(shape, Shadow(radius = if (raised) 2.5.dp else 4.dp, color = p.shadow, offset = shadowOffset))
    } else {
        this
    }
    return shadowed
        .background(fill, shape)
        .border(0.9.dp, borderColor, shape)
        .clip(shape)
}

/** Semi-translucent handmade washi-tape strip with torn serrated ends. */
@Composable
internal fun WashiTapeStrip(
    tint: Color,
    modifier: Modifier = Modifier,
    rotationDegrees: Float = 0f,
    width: androidx.compose.ui.unit.Dp = 54.dp,
    height: androidx.compose.ui.unit.Dp = 14.dp,
) {
    Canvas(
        modifier
            .size(width, height)
            .graphicsLayer { rotationZ = rotationDegrees },
    ) {
        val w = size.width
        val h = size.height
        val jag = 2.6.dp.toPx()
        val teeth = 4
        val stepY = h / teeth
        val path = Path().apply {
            moveTo(jag, 0f)
            lineTo(w - jag, 0f)
            for (i in 0 until teeth) {
                val midY = stepY * (i + 0.5f)
                val endY = stepY * (i + 1)
                lineTo(w, midY)
                lineTo(w - jag, endY)
            }
            lineTo(jag, h)
            for (i in teeth - 1 downTo 0) {
                val midY = stepY * (i + 0.5f)
                val startY = stepY * i
                lineTo(0f, midY)
                lineTo(jag, startY)
            }
            close()
        }
        drawPath(path, tint.copy(alpha = 0.56f))
        // Delicate diagonal paper fiber sheen clipped strictly inside the torn tape silhouette.
        clipPath(path) {
            val stripeColor = Color.White.copy(alpha = 0.16f)
            val stripeStep = 7.dp.toPx()
            var sx = -h
            while (sx < w + h) {
                drawLine(
                    color = stripeColor,
                    start = Offset(sx, h),
                    end = Offset(sx + h * 0.7f, 0f),
                    strokeWidth = 1.dp.toPx(),
                )
                sx += stripeStep
            }
        }
        drawPath(path, tint.copy(alpha = 0.28f), style = Stroke(width = 0.6.dp.toPx()))
    }
}

/** Dashed archival ticket/ledger divider. */
@Composable
internal fun TicketRuleDivider(modifier: Modifier = Modifier, color: Color? = null) {
    val lineColor = color ?: gongduCollagePalette().rule.copy(alpha = 0.85f)
    Canvas(modifier.fillMaxWidth().height(1.dp)) {
        drawLine(
            color = lineColor,
            start = Offset(0f, size.height / 2f),
            end = Offset(size.width, size.height / 2f),
            strokeWidth = 0.8.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 5f), 0f),
        )
    }
}

/** Double-bordered vintage ink rubber-stamp badge. */
@Composable
internal fun PostageStampBadge(
    text: String,
    accent: Color,
    modifier: Modifier = Modifier,
    dotColor: Color? = accent,
) {
    val shape = RoundedCornerShape(3.dp)
    Box(
        modifier = modifier
            .border(1.dp, accent.copy(alpha = 0.65f), shape)
            .padding(2.dp)
            .border(0.6.dp, accent.copy(alpha = 0.35f), RoundedCornerShape(2.dp))
            .background(accent.copy(alpha = 0.08f), RoundedCornerShape(2.dp))
            .padding(horizontal = 7.dp, vertical = 3.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            if (dotColor != null) {
                Box(Modifier.size(5.dp).clip(CircleShape).background(dotColor))
            }
            Text(
                text = text,
                color = accent,
                style = MaterialTheme.typography.labelSmall,
                letterSpacing = 0.6.sp,
                maxLines = 1,
            )
        }
    }
}

/** Tactile cut-paper / ink-stamp button with crisp press offset. */
@Composable
internal fun GongduButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    emphasized: Boolean = false,
    shape: Shape = RoundedCornerShape(4.dp),
    contentPadding: PaddingValues = PaddingValues(horizontal = 14.dp, vertical = 5.dp),
    content: @Composable RowScope.() -> Unit,
) {
    val p = gongduCollagePalette()
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val fill = when {
        !enabled -> p.paperKraft.copy(alpha = 0.7f)
        emphasized -> p.stampRed
        pressed -> p.paperKraft
        else -> p.paperCream
    }
    val border = when {
        !enabled -> p.rule.copy(alpha = 0.55f)
        emphasized -> p.stampRed
        else -> p.inkSoft.copy(alpha = 0.55f)
    }
    val textColor = if (emphasized && enabled) Color(0xFFFCF8F2) else p.ink
    // The visible face stays crisp and compact; the outer box preserves a 48dp touch target.
    Box(modifier.width(IntrinsicSize.Max).heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
        CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 0.dp) {
            val shadowMod = if (!pressed && enabled) {
                Modifier.dropShadow(shape, Shadow(radius = 2.dp, color = p.shadow, offset = DpOffset(1.5.dp, 2.dp)))
            } else {
                Modifier
            }
            Button(
                onClick = onClick,
                enabled = enabled,
                shape = shape,
                interactionSource = interaction,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 34.dp)
                    .then(shadowMod)
                    .background(fill, shape)
                    .border(0.95.dp, border, shape)
                    .clip(shape),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color.Transparent,
                    contentColor = textColor,
                    disabledContainerColor = Color.Transparent,
                    disabledContentColor = p.inkMuted.copy(alpha = 0.65f),
                ),
                elevation = null,
                contentPadding = contentPadding,
                content = content,
            )
        }
    }
}

@Composable
internal fun GongduSwitch(checked: Boolean, onCheckedChange: (Boolean) -> Unit, enabled: Boolean = true) {
    val p = gongduCollagePalette()
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        enabled = enabled,
        colors = SwitchDefaults.colors(
            checkedTrackColor = p.stampRed,
            uncheckedTrackColor = p.paperKraft,
            checkedThumbColor = Color(0xFFFCF8F0),
            uncheckedThumbColor = p.paperCream,
            uncheckedBorderColor = p.rule,
            disabledCheckedTrackColor = p.stampRed.copy(alpha = 0.45f),
            disabledUncheckedTrackColor = p.paperKraft.copy(alpha = 0.55f),
        ),
    )
}
