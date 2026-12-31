package me.rerere.rikkahub.ui.pages.gongdu

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontSynthesis
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import me.rerere.rikkahub.R

internal val GongduSans = FontFamily(Font(R.font.gongdu_sans_regular, FontWeight.Normal))
private fun TextStyle.gongduRegular() = copy(
    fontFamily = GongduSans, fontWeight = FontWeight.Normal, fontSynthesis = FontSynthesis.None)

internal enum class CollagePaperPattern { PLAIN, RULED, GRID }

/** Romantic vintage collage palette inspired by aged kraft paper, velvet burgundy, and cream letter slips. */
internal data class GongduCollagePalette(
    val canvas: Color,
    val velvetCorner: Color,
    val velvetStar: Color,
    val laceCream: Color,
    val paperCream: Color,
    val paperKraft: Color,
    val paperGrid: Color,
    val paperBlush: Color,
    val ink: Color,
    val inkSoft: Color,
    val inkMuted: Color,
    val burgundy: Color,
    val burgundyDeep: Color,
    val oliveStamp: Color,
    val goldGlow: Color,
    val tapeKraft: Color,
    val tapeBlush: Color,
    val tapeGold: Color,
    val tapeWine: Color,
    val clipWire: Color,
    val rule: Color,
    val lineTint: Color,
    val shadow: Color,
) {
    val cardPapers: List<Color> get() = listOf(paperCream, paperGrid, paperKraft, paperBlush)
    val tapeColors: List<Color> get() = listOf(tapeKraft, tapeGold, tapeBlush, tapeWine)

    companion object {
        val Light = GongduCollagePalette(
            canvas = Color(0xFFD9C5A8),
            velvetCorner = Color(0xFF540E16),
            velvetStar = Color(0xFFF6E8D2),
            laceCream = Color(0xFFFFF8EC),
            paperCream = Color(0xFFF8F0DF),
            paperKraft = Color(0xFFEBD9BE),
            paperGrid = Color(0xFFF2E6D0),
            paperBlush = Color(0xFFF3E4DB),
            ink = Color(0xFF332219),
            inkSoft = Color(0xFF634D3E),
            inkMuted = Color(0xFF876F5C),
            burgundy = Color(0xFF7C1824),
            burgundyDeep = Color(0xFF550E17),
            oliveStamp = Color(0xFF476348),
            goldGlow = Color(0xFFE7C582),
            tapeKraft = Color(0xFFC2A37D),
            tapeBlush = Color(0xFFC78A84),
            tapeGold = Color(0xFFD6B57B),
            tapeWine = Color(0xFF9C4A52),
            clipWire = Color(0xFF8E7B67),
            rule = Color(0xFFBBA386),
            lineTint = Color(0xFFC5B197),
            shadow = Color(0xFF2D1910).copy(alpha = 0.20f),
        )
        val Dark = GongduCollagePalette(
            canvas = Color(0xFF211718),
            velvetCorner = Color(0xFF440B13),
            velvetStar = Color(0xFFEAD4B4),
            laceCream = Color(0xFFE8DAC4),
            paperCream = Color(0xFF302B26), // Keeps >= 10:1 contrast with Dark.ink (#F0E5D5)
            paperKraft = Color(0xFF392E28),
            paperGrid = Color(0xFF342C27),
            paperBlush = Color(0xFF3C292A),
            ink = Color(0xFFF0E5D5),
            inkSoft = Color(0xFFC9B7A1),
            inkMuted = Color(0xFFA08D79),
            burgundy = Color(0xFFD66A77),
            burgundyDeep = Color(0xFF7A1C27),
            oliveStamp = Color(0xFF8CB089),
            goldGlow = Color(0xFFD9B675),
            tapeKraft = Color(0xFF8D7459),
            tapeBlush = Color(0xFF986066),
            tapeGold = Color(0xFFA48653),
            tapeWine = Color(0xFF853C45),
            clipWire = Color(0xFFC2B29F),
            rule = Color(0xFF5D4D42),
            lineTint = Color(0xFF4D4138),
            shadow = Color.Black.copy(alpha = 0.42f),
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
        primary = p.burgundy,
        onPrimary = Color(0xFFFFF8F2),
        primaryContainer = if (dark) Color(0xFF512429) else Color(0xFFF0D4D6),
        onPrimaryContainer = if (dark) Color(0xFFF7D5D9) else Color(0xFF62111B),
        secondaryContainer = p.paperKraft,
        onSecondaryContainer = p.ink,
        surface = p.paperCream,
        surfaceContainerLow = p.paperKraft,
        surfaceContainer = if (dark) Color(0xFF342B26) else Color(0xFFE7D6BC),
        outline = p.inkMuted,
        outlineVariant = p.rule,
        onSurface = p.ink,
        onSurfaceVariant = p.inkSoft,
        error = p.burgundy,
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

/** Vintage cinema/admit-one ticket silhouette with semicircular side notches. */
internal class NotchedTicketShape(
    private val cornerRadius: Dp = 3.dp,
    private val notchRadius: Dp = 5.dp,
) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val r = with(density) { cornerRadius.toPx() }.coerceAtMost(size.minDimension / 4f)
        val n = with(density) { notchRadius.toPx() }.coerceAtMost(size.height / 3.4f)
        val cy = size.height / 2f
        val path = Path().apply {
            moveTo(r, 0f)
            lineTo(size.width - r, 0f)
            quadraticTo(size.width, 0f, size.width, r)
            lineTo(size.width, (cy - n).coerceAtLeast(r))
            arcTo(
                rect = Rect(size.width - n, cy - n, size.width + n, cy + n),
                startAngleDegrees = -90f,
                sweepAngleDegrees = -180f,
                forceMoveTo = false,
            )
            lineTo(size.width, size.height - r)
            quadraticTo(size.width, size.height, size.width - r, size.height)
            lineTo(r, size.height)
            quadraticTo(0f, size.height, 0f, size.height - r)
            lineTo(0f, (cy + n).coerceAtMost(size.height - r))
            arcTo(
                rect = Rect(-n, cy - n, n, cy + n),
                startAngleDegrees = 90f,
                sweepAngleDegrees = -180f,
                forceMoveTo = false,
            )
            lineTo(0f, r)
            quadraticTo(0f, 0f, r, 0f)
            close()
        }
        return Outline.Generic(path)
    }
}

/**
 * Authentic tactile vintage scrapbook backdrop powered by real torn-paper botanical & crumpled
 * burgundy-velvet collage artwork (light & dark), keeping a calm open parchment center for cards.
 */
@Composable
internal fun GongduWaterBackdrop(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    GongduRoomTheme {
        val dark = MaterialTheme.colorScheme.surface.luminance() < .5f
        val p = gongduCollagePalette()
        CompositionLocalProvider(LocalContentColor provides p.ink) {
            Box(modifier.fillMaxSize().background(p.canvas)) {
                Image(
                    painter = painterResource(
                        if (dark) R.drawable.gongdu_collage_bg_dark else R.drawable.gongdu_collage_bg_light,
                    ),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.matchParentSize(),
                )
                // Gentle top parchment fade so navigation titles read effortlessly over the upper botanical print.
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(112.dp)
                        .align(Alignment.TopCenter)
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    p.paperCream.copy(alpha = if (dark) 0.56f else 0.72f),
                                    p.paperCream.copy(alpha = if (dark) 0.24f else 0.32f),
                                    Color.Transparent,
                                ),
                            ),
                        ),
                )
                content()
            }
        }
    }
}

/** Tactile mixed-stationery collage card surface with optional notebook ruling or graph-grid pattern. */
@Composable
internal fun Modifier.gongduGlass(
    shape: Shape = RoundedCornerShape(3.dp),
    raised: Boolean = false,
    inset: Boolean = false,
    paperColor: Color? = null,
    pattern: CollagePaperPattern = CollagePaperPattern.PLAIN,
): Modifier {
    val p = gongduCollagePalette()
    val fill = paperColor ?: if (inset) p.paperKraft else p.paperCream
    val borderColor = p.rule.copy(alpha = if (inset) 0.95f else 0.85f)
    val shadowOffset = when {
        inset -> null
        raised -> DpOffset(1.5.dp, 2.5.dp)
        else -> DpOffset(2.5.dp, 4.dp)
    }
    val shadowed = if (shadowOffset != null) {
        dropShadow(shape, Shadow(radius = if (raised) 3.dp else 5.dp, color = p.shadow, offset = shadowOffset))
    } else {
        this
    }
    val patternMod = when (pattern) {
        CollagePaperPattern.PLAIN -> Modifier
        CollagePaperPattern.RULED -> Modifier.drawBehind {
            val step = 24.dp.toPx()
            val lineColor = p.lineTint.copy(alpha = 0.34f)
            var y = step
            while (y < size.height - 6.dp.toPx()) {
                drawLine(lineColor, Offset(12.dp.toPx(), y), Offset(size.width - 12.dp.toPx(), y), 0.7.dp.toPx())
                y += step
            }
        }
        CollagePaperPattern.GRID -> Modifier.drawBehind {
            val step = 14.dp.toPx()
            val gridColor = p.lineTint.copy(alpha = 0.28f)
            var x = step
            while (x < size.width) {
                drawLine(gridColor, Offset(x, 0f), Offset(x, size.height), 0.55.dp.toPx())
                x += step
            }
            var y = step
            while (y < size.height) {
                drawLine(gridColor, Offset(0f, y), Offset(size.width, y), 0.55.dp.toPx())
                y += step
            }
        }
    }
    return shadowed
        .background(fill, shape)
        .clip(shape)
        .then(patternMod)
        .border(0.85.dp, borderColor, shape)
}

/** Real photographic serrated washi-tape strip (floral botanical, burgundy lace, or gingham plaid). */
@Composable
internal fun WashiTapeStrip(
    tint: Color,
    modifier: Modifier = Modifier,
    rotationDegrees: Float = 0f,
    width: Dp = 68.dp,
    height: Dp = 14.dp,
) {
    val p = gongduCollagePalette()
    val resId = when (tint) {
        p.tapeWine -> R.drawable.gongdu_tape_lace
        p.tapeBlush -> R.drawable.gongdu_tape_gingham
        else -> R.drawable.gongdu_tape_floral
    }
    Image(
        painter = painterResource(resId),
        contentDescription = null,
        contentScale = ContentScale.Fit,
        alpha = 0.94f,
        modifier = modifier
            .size(width.coerceAtLeast(64.dp), height.coerceAtLeast(13.dp))
            .graphicsLayer { rotationZ = rotationDegrees },
    )
}

/** Real embossed deep-burgundy botanical wax seal sticker for restrained vintage accents. */
@Composable
internal fun CollageWaxSeal(
    modifier: Modifier = Modifier,
    size: Dp = 32.dp,
    rotationDegrees: Float = -6f,
) {
    Image(
        painter = painterResource(R.drawable.gongdu_wax_seal),
        contentDescription = null,
        contentScale = ContentScale.Fit,
        alpha = 0.95f,
        modifier = modifier
            .size(size)
            .graphicsLayer { rotationZ = rotationDegrees },
    )
}

/** Real vintage burgundy butterfly sticker for subtle corner accents. */
@Composable
internal fun CollageButterfly(
    modifier: Modifier = Modifier,
    size: Dp = 32.dp,
    rotationDegrees: Float = 12f,
) {
    Image(
        painter = painterResource(R.drawable.gongdu_butterfly),
        contentDescription = null,
        contentScale = ContentScale.Fit,
        alpha = 0.92f,
        modifier = modifier
            .size(size)
            .graphicsLayer { rotationZ = rotationDegrees },
    )
}

/** Real velvet gold-edged ribbon bow sticker. */
@Composable
internal fun CollageRibbonBow(
    modifier: Modifier = Modifier,
    size: Dp = 34.dp,
    rotationDegrees: Float = -4f,
) {
    Image(
        painter = painterResource(R.drawable.gongdu_ribbon_bow),
        contentDescription = null,
        contentScale = ContentScale.Fit,
        alpha = 0.94f,
        modifier = modifier
            .size(size)
            .graphicsLayer { rotationZ = rotationDegrees },
    )
}

/** Metallic vintage wire paperclip ornament clipping the top edge of a collage card. */
@Composable
internal fun WirePaperclip(
    modifier: Modifier = Modifier,
    rotationDegrees: Float = 10f,
) {
    val p = gongduCollagePalette()
    Canvas(
        modifier
            .size(18.dp, 34.dp)
            .graphicsLayer { rotationZ = rotationDegrees },
    ) {
        val w = size.width
        val h = size.height
        val clip = Path().apply {
            moveTo(w * 0.72f, h * 0.30f)
            lineTo(w * 0.72f, h * 0.76f)
            cubicTo(w * 0.72f, h * 0.94f, w * 0.22f, h * 0.94f, w * 0.22f, h * 0.76f)
            lineTo(w * 0.22f, h * 0.20f)
            cubicTo(w * 0.22f, h * 0.04f, w * 0.86f, h * 0.04f, w * 0.86f, h * 0.22f)
            lineTo(w * 0.86f, h * 0.70f)
            cubicTo(w * 0.86f, h * 0.82f, w * 0.42f, h * 0.82f, w * 0.42f, h * 0.68f)
            lineTo(w * 0.42f, h * 0.34f)
        }
        drawPath(
            clip,
            color = p.shadow,
            style = Stroke(width = 2.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
        drawPath(
            clip,
            color = p.clipWire,
            style = Stroke(width = 1.9.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
        drawPath(
            clip,
            color = Color.White.copy(alpha = 0.42f),
            style = Stroke(width = 0.7.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

/** Dashed archival ticket/ledger divider with optional centered romantic ornament. */
@Composable
internal fun TicketRuleDivider(modifier: Modifier = Modifier, color: Color? = null, ornament: String? = null) {
    val p = gongduCollagePalette()
    val lineColor = color ?: p.rule.copy(alpha = 0.88f)
    if (ornament == null) {
        Canvas(modifier.fillMaxWidth().height(1.dp)) {
            drawLine(
                color = lineColor,
                start = Offset(0f, size.height / 2f),
                end = Offset(size.width, size.height / 2f),
                strokeWidth = 0.8.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 5f), 0f),
            )
        }
    } else {
        Row(
            modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Canvas(Modifier.weight(1f).height(1.dp)) {
                drawLine(
                    lineColor,
                    Offset(0f, size.height / 2f),
                    Offset(size.width, size.height / 2f),
                    0.8.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 4f), 0f),
                )
            }
            Text(ornament, fontSize = 10.sp, color = p.burgundy.copy(alpha = 0.78f))
            Canvas(Modifier.weight(1f).height(1.dp)) {
                drawLine(
                    lineColor,
                    Offset(0f, size.height / 2f),
                    Offset(size.width, size.height / 2f),
                    0.8.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 4f), 0f),
                )
            }
        }
    }
}

/**
 * Photorealistic sculpted metallic/pearlescent wax seal connection stamp ("已连接" / "未连接").
 * - Disconnected: pale champagne-ivory pearlescent sculpted wax seal with carved bronze relief.
 * - Connected: deep antique burgundy metallic-bronze sculpted wax seal with burnished gold relief.
 * - Transitioning from disconnected -> connected plays a tactile stamp-down press & wax halo bloom
 *   over the retiring unsealed mark.
 */
@Composable
internal fun WaxSealConnectionBadge(
    connected: Boolean,
    modifier: Modifier = Modifier,
) {
    val p = gongduCollagePalette()
    val haptics = LocalHapticFeedback.current
    val fontScale = LocalDensity.current.fontScale.coerceIn(1f, 1.3f)
    val sealDiameter = (50f * fontScale).dp

    var prevConnected by remember { mutableStateOf(connected) }
    val stampScale = remember { Animatable(1f) }
    val stampOffsetY = remember { Animatable(0f) }
    val stampRotation = remember { Animatable(if (connected) -4f else -2f) }
    val stampAlpha = remember { Animatable(1f) }
    val underlayAlpha = remember { Animatable(0f) }
    val impactRipple = remember { Animatable(0f) }

    LaunchedEffect(connected) {
        val justConnected = connected && !prevConnected
        prevConnected = connected
        if (justConnected) {
            underlayAlpha.snapTo(0.92f)
            stampScale.snapTo(1.92f)
            stampOffsetY.snapTo(-16f)
            stampRotation.snapTo(-20f)
            stampAlpha.snapTo(0.24f)
            impactRipple.snapTo(0f)

            launch { stampAlpha.animateTo(1f, tween(durationMillis = 105)) }
            launch { stampRotation.animateTo(-4f, tween(durationMillis = 220, easing = FastOutSlowInEasing)) }
            launch {
                stampOffsetY.animateTo(2.0f, tween(durationMillis = 155, easing = FastOutLinearInEasing))
                stampOffsetY.animateTo(0f, spring(dampingRatio = 0.48f, stiffness = 540f))
            }
            launch {
                delay(140)
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                launch { underlayAlpha.animateTo(0f, tween(durationMillis = 140)) }
                impactRipple.animateTo(1f, tween(durationMillis = 390, easing = FastOutSlowInEasing))
                impactRipple.snapTo(0f)
            }
            stampScale.animateTo(0.85f, tween(durationMillis = 155, easing = FastOutLinearInEasing))
            stampScale.animateTo(1f, spring(dampingRatio = 0.46f, stiffness = 520f))
        } else {
            underlayAlpha.snapTo(0f)
            stampScale.snapTo(1f)
            stampOffsetY.snapTo(0f)
            stampRotation.snapTo(if (connected) -4f else -2f)
            stampAlpha.snapTo(1f)
            impactRipple.snapTo(0f)
        }
    }

    Box(
        modifier = modifier
            .size(sealDiameter)
            .testTag("gongdu-connection-seal")
            .semantics { stateDescription = if (connected) "已盖印" else "未盖印" },
        contentAlignment = Alignment.Center,
    ) {
        // Brief retiring unsealed champagne wax underneath while the burgundy seal slams down.
        if (underlayAlpha.value > 0.01f) {
            Image(
                painter = painterResource(R.drawable.gongdu_wax_seal_disconnected),
                contentDescription = null,
                contentScale = ContentScale.Fit,
                alpha = underlayAlpha.value,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { rotationZ = -2f },
            )
        }

        // Expanding warm crimson-gold wax-press halo on impact during false -> true transition.
        val ripple = impactRipple.value
        if (ripple > 0.001f && ripple < 0.999f) {
            Canvas(Modifier.fillMaxSize()) {
                val baseR = size.minDimension * 0.44f
                val r = baseR * (1f + ripple * 0.44f)
                drawCircle(
                    color = p.burgundy.copy(alpha = (1f - ripple) * 0.46f),
                    radius = r,
                    style = Stroke(width = (2.6f * (1f - ripple) + 0.6f).dp.toPx()),
                )
            }
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = stampScale.value
                    scaleY = stampScale.value
                    translationY = stampOffsetY.value.dp.toPx()
                    rotationZ = stampRotation.value
                    alpha = stampAlpha.value
                },
            contentAlignment = Alignment.Center,
        ) {
            Image(
                painter = painterResource(
                    if (connected) R.drawable.gongdu_wax_seal_connected else R.drawable.gongdu_wax_seal_disconnected,
                ),
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )

            // 3D embossed relief lettering stamped inside the recessed wax center.
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                WaxEmbossedText(
                    text = if (connected) "✦" else "✧",
                    fontSize = 5.sp,
                    lineHeight = 5.5.sp,
                    letterSpacing = 0.sp,
                    fontWeight = FontWeight.Normal,
                    faceColor = if (connected) Color(0xFFF3D7B6) else Color(0xFF8C6E4E),
                    highlightColor = if (connected) Color(0xFFFFF5E6).copy(alpha = 0.55f) else Color(0xFFFFFDF8).copy(alpha = 0.85f),
                    shadowColor = if (connected) Color(0xFF280509).copy(alpha = 0.78f) else Color(0xFF47311A).copy(alpha = 0.28f),
                )
                WaxEmbossedText(
                    text = if (connected) "已连接" else "未连接",
                    fontSize = 8.5.sp,
                    lineHeight = 10.sp,
                    letterSpacing = 0.2.sp,
                    fontWeight = FontWeight.SemiBold,
                    faceColor = if (connected) Color(0xFFFCE8CF) else Color(0xFF6B4E31),
                    highlightColor = if (connected) Color(0xFFFFF8EC).copy(alpha = 0.65f) else Color(0xFFFFFDF8).copy(alpha = 0.90f),
                    shadowColor = if (connected) Color(0xFF250408).copy(alpha = 0.86f) else Color(0xFF47311A).copy(alpha = 0.34f),
                )
                WaxEmbossedText(
                    text = if (connected) "• •" else "· ·",
                    fontSize = 4.5.sp,
                    lineHeight = 5.sp,
                    letterSpacing = 0.4.sp,
                    fontWeight = FontWeight.Normal,
                    faceColor = if (connected) Color(0xFFE7C59F).copy(alpha = 0.88f) else Color(0xFF8F7252).copy(alpha = 0.78f),
                    highlightColor = if (connected) Color(0xFFFFF5E6).copy(alpha = 0.42f) else Color(0xFFFFFDF8).copy(alpha = 0.75f),
                    shadowColor = if (connected) Color(0xFF280509).copy(alpha = 0.72f) else Color(0xFF47311A).copy(alpha = 0.24f),
                )
            }
        }
    }
}

/** Layered bevel highlight + recessed shadow typography to evoke stamped wax relief. */
@Composable
private fun WaxEmbossedText(
    text: String,
    fontSize: TextUnit,
    lineHeight: TextUnit,
    letterSpacing: TextUnit,
    fontWeight: FontWeight,
    faceColor: Color,
    highlightColor: Color,
    shadowColor: Color,
) {
    Box(contentAlignment = Alignment.Center) {
        Text(
            text = text,
            fontFamily = GongduBook,
            fontWeight = fontWeight,
            fontSize = fontSize,
            lineHeight = lineHeight,
            letterSpacing = letterSpacing,
            maxLines = 1,
            softWrap = false,
            color = shadowColor,
            modifier = Modifier
                .offset(x = 0.65.dp, y = 0.85.dp)
                .clearAndSetSemantics {},
        )
        Text(
            text = text,
            fontFamily = GongduBook,
            fontWeight = fontWeight,
            fontSize = fontSize,
            lineHeight = lineHeight,
            letterSpacing = letterSpacing,
            maxLines = 1,
            softWrap = false,
            color = highlightColor,
            modifier = Modifier
                .offset(x = (-0.35).dp, y = (-0.4).dp)
                .clearAndSetSemantics {},
        )
        Text(
            text = text,
            fontFamily = GongduBook,
            fontWeight = fontWeight,
            fontSize = fontSize,
            lineHeight = lineHeight,
            letterSpacing = letterSpacing,
            maxLines = 1,
            softWrap = false,
            color = faceColor,
        )
    }
}

/** Notched vintage Admit-One paper ticket badge (for connection stamp & tags). */
@Composable
internal fun PostageStampBadge(
    text: String,
    accent: Color,
    modifier: Modifier = Modifier,
    dotColor: Color? = accent,
) {
    val p = gongduCollagePalette()
    val ticketShape = remember { NotchedTicketShape(cornerRadius = 3.dp, notchRadius = 4.dp) }
    Box(
        modifier = modifier
            .dropShadow(ticketShape, Shadow(radius = 2.5.dp, color = p.shadow, offset = DpOffset(1.dp, 2.dp)))
            .background(p.paperCream, ticketShape)
            .clip(ticketShape)
            .drawBehind {
                val inset = 3.dp.toPx()
                drawRoundRect(
                    color = accent.copy(alpha = 0.48f),
                    topLeft = Offset(inset, inset),
                    size = Size(size.width - inset * 2, size.height - inset * 2),
                    cornerRadius = CornerRadius(2.dp.toPx()),
                    style = Stroke(
                        width = 0.75.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 3f)),
                    ),
                )
            }
            .border(0.9.dp, accent.copy(alpha = 0.65f), ticketShape)
            .padding(horizontal = 10.dp, vertical = 5.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            if (dotColor != null) {
                Box(Modifier.size(5.dp).clip(CircleShape).background(dotColor))
            }
            Text(
                text = text,
                color = accent,
                style = MaterialTheme.typography.labelSmall,
                fontFamily = GongduBook,
                letterSpacing = 0.6.sp,
                maxLines = 1,
            )
        }
    }
}

/** Tactile cut-paper / velvet-burgundy ticket button with crisp press offset. */
@Composable
internal fun GongduButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    emphasized: Boolean = false,
    ticket: Boolean = false,
    shape: Shape = RoundedCornerShape(4.dp),
    contentPadding: PaddingValues = PaddingValues(horizontal = 14.dp, vertical = 5.dp),
    content: @Composable RowScope.() -> Unit,
) {
    val p = gongduCollagePalette()
    val effectiveShape = if (ticket) remember { NotchedTicketShape(cornerRadius = 3.dp, notchRadius = 4.5.dp) } else shape
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val fill = when {
        !enabled -> p.paperKraft.copy(alpha = 0.72f)
        emphasized -> p.burgundy
        pressed -> p.paperKraft
        else -> p.paperCream
    }
    val border = when {
        !enabled -> p.rule.copy(alpha = 0.55f)
        emphasized -> p.burgundyDeep
        else -> p.inkSoft.copy(alpha = 0.55f)
    }
    val textColor = if (emphasized && enabled) Color(0xFFFFF8F2) else p.ink
    // The visible face stays crisp and compact; the outer box preserves a 48dp touch target.
    Box(modifier.width(IntrinsicSize.Max).heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
        CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 0.dp) {
            val shadowMod = if (!pressed && enabled) {
                Modifier.dropShadow(effectiveShape, Shadow(radius = 2.5.dp, color = p.shadow, offset = DpOffset(1.5.dp, 2.5.dp)))
            } else {
                Modifier
            }
            Button(
                onClick = onClick,
                enabled = enabled,
                shape = effectiveShape,
                interactionSource = interaction,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 34.dp)
                    .then(shadowMod)
                    .background(fill, effectiveShape)
                    .border(0.95.dp, border, effectiveShape)
                    .clip(effectiveShape),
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
            checkedTrackColor = p.burgundy,
            uncheckedTrackColor = p.paperKraft,
            checkedThumbColor = Color(0xFFFFF8F0),
            uncheckedThumbColor = p.paperCream,
            uncheckedBorderColor = p.rule,
            disabledCheckedTrackColor = p.burgundy.copy(alpha = 0.45f),
            disabledUncheckedTrackColor = p.paperKraft.copy(alpha = 0.55f),
        ),
    )
}
