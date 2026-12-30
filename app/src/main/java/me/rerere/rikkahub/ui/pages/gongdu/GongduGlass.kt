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
import androidx.compose.ui.graphics.drawscope.DrawScope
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
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import me.rerere.rikkahub.R
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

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

private fun DrawScope.drawFourPointStar(center: Offset, radius: Float, color: Color) {
    val path = Path().apply {
        moveTo(center.x, center.y - radius)
        quadraticTo(center.x + radius * 0.18f, center.y - radius * 0.18f, center.x + radius, center.y)
        quadraticTo(center.x + radius * 0.18f, center.y + radius * 0.18f, center.x, center.y + radius)
        quadraticTo(center.x - radius * 0.18f, center.y + radius * 0.18f, center.x - radius, center.y)
        quadraticTo(center.x - radius * 0.18f, center.y - radius * 0.18f, center.x, center.y - radius)
        close()
    }
    drawPath(path, color)
}

/**
 * Romantic dark-burgundy & weathered-kraft scrapbook canvas:
 * torn kraft paper revealing a starry velvet-wine corner, soft vintage paper grain,
 * warm golden star-light shimmer along the left edge, and delicate bottom-left lace doily trim.
 */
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
                    alpha = if (dark) 0.45f else 0.52f,
                    modifier = Modifier.matchParentSize(),
                )
                Canvas(Modifier.matchParentSize()) {
                    val w = size.width
                    val h = size.height

                    // 1. Upper-right torn-paper reveal of deep velvet burgundy starry sky.
                    val tearStartX = w * 0.63f
                    val tearEndY = minOf(h * 0.34f, 270.dp.toPx())
                    val decklePoints = listOf(
                        Offset(tearStartX, 0f),
                        Offset(tearStartX + w * 0.025f, tearEndY * 0.11f),
                        Offset(tearStartX - w * 0.012f, tearEndY * 0.21f),
                        Offset(tearStartX + w * 0.045f, tearEndY * 0.33f),
                        Offset(tearStartX + w * 0.022f, tearEndY * 0.46f),
                        Offset(tearStartX + w * 0.080f, tearEndY * 0.59f),
                        Offset(tearStartX + w * 0.065f, tearEndY * 0.72f),
                        Offset(tearStartX + w * 0.145f, tearEndY * 0.83f),
                        Offset(tearStartX + w * 0.235f, tearEndY * 0.90f),
                        Offset(w * 0.92f, tearEndY * 0.97f),
                        Offset(w, tearEndY),
                    )
                    val velvetPath = Path().apply {
                        moveTo(decklePoints.first().x, decklePoints.first().y)
                        for (pt in decklePoints.drop(1)) lineTo(pt.x, pt.y)
                        lineTo(w, 0f)
                        close()
                    }
                    // Subtle torn white-kraft paper fiber edge right behind the tear.
                    val fiberPath = Path().apply {
                        moveTo(decklePoints.first().x - 3.dp.toPx(), decklePoints.first().y)
                        for (pt in decklePoints.drop(1)) lineTo(pt.x - 2.6.dp.toPx(), pt.y + 1.8.dp.toPx())
                        lineTo(w, tearEndY + 2.5.dp.toPx())
                        lineTo(w, 0f)
                        close()
                    }
                    drawPath(fiberPath, p.paperCream.copy(alpha = if (dark) 0.16f else 0.72f))
                    drawPath(
                        velvetPath,
                        Brush.linearGradient(
                            colors = listOf(p.velvetCorner, p.burgundyDeep.copy(alpha = 0.96f)),
                            start = Offset(w, 0f),
                            end = Offset(tearStartX, tearEndY),
                        ),
                    )
                    // Delicate ivory sparkles & pin stars inside the velvet corner.
                    clipPath(velvetPath) {
                        val stars = listOf(
                            Triple(0.68f, 0.16f, 4.8f),
                            Triple(0.83f, 0.11f, 3.6f),
                            Triple(0.92f, 0.22f, 5.2f),
                            Triple(0.75f, 0.38f, 4.0f),
                            Triple(0.88f, 0.48f, 3.2f),
                            Triple(0.64f, 0.29f, 2.8f),
                            Triple(0.80f, 0.68f, 4.4f),
                            Triple(0.94f, 0.76f, 3.5f),
                        )
                        for ((fx, fy, rDp) in stars) {
                            drawFourPointStar(
                                Offset(w * fx, tearEndY * fy),
                                rDp.dp.toPx(),
                                p.velvetStar.copy(alpha = 0.72f),
                            )
                        }
                        val dots = listOf(
                            0.62f to 0.08f, 0.74f to 0.22f, 0.87f to 0.30f, 0.71f to 0.52f,
                            0.91f to 0.60f, 0.84f to 0.82f, 0.96f to 0.38f, 0.66f to 0.44f,
                        )
                        for ((fx, fy) in dots) {
                            drawCircle(
                                p.velvetStar.copy(alpha = 0.52f),
                                radius = 1.2.dp.toPx(),
                                center = Offset(w * fx, tearEndY * fy),
                            )
                        }
                    }

                    // 2. Soft vintage warm starlight strand subtly along the far left margin.
                    val glowYs = listOf(0.14f, 0.28f, 0.43f)
                    val strandX = 11.dp.toPx()
                    drawLine(
                        color = p.inkSoft.copy(alpha = if (dark) 0.22f else 0.18f),
                        start = Offset(strandX, 0f),
                        end = Offset(strandX, h * 0.48f),
                        strokeWidth = 0.7.dp.toPx(),
                    )
                    for (fy in glowYs) {
                        val c = Offset(strandX, h * fy)
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(p.goldGlow.copy(alpha = if (dark) 0.30f else 0.44f), Color.Transparent),
                                center = c,
                                radius = 15.dp.toPx(),
                            ),
                            radius = 15.dp.toPx(),
                            center = c,
                        )
                        drawFourPointStar(c, 4.2.dp.toPx(), p.laceCream.copy(alpha = if (dark) 0.65f else 0.88f))
                    }

                    // 3. Delicate lace doily scallop peeking at the bottom-left corner.
                    val doilyCenter = Offset(8.dp.toPx(), h - 6.dp.toPx())
                    val doilyR = 88.dp.toPx()
                    val laceAlpha = if (dark) 0.11f else 0.38f
                    drawCircle(
                        color = p.laceCream.copy(alpha = laceAlpha * 0.55f),
                        radius = doilyR,
                        center = doilyCenter,
                    )
                    drawCircle(
                        color = p.laceCream.copy(alpha = laceAlpha),
                        radius = doilyR * 0.78f,
                        center = doilyCenter,
                        style = Stroke(width = 0.9.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 4f))),
                    )
                    val petals = 14
                    for (i in 0 until petals) {
                        val angle = (-PI / 2.0) + (PI / 2.0) * (i.toDouble() / (petals - 1))
                        val px = doilyCenter.x + (doilyR * cos(angle)).toFloat()
                        val py = doilyCenter.y + (doilyR * sin(angle)).toFloat()
                        drawCircle(
                            color = p.laceCream.copy(alpha = laceAlpha),
                            radius = 9.dp.toPx(),
                            center = Offset(px, py),
                            style = Stroke(width = 1.dp.toPx()),
                        )
                    }
                }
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

/** Semi-translucent handmade washi-tape strip with torn serrated ends (diagonal sheen clipped strictly inside). */
@Composable
internal fun WashiTapeStrip(
    tint: Color,
    modifier: Modifier = Modifier,
    rotationDegrees: Float = 0f,
    width: Dp = 54.dp,
    height: Dp = 14.dp,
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
        drawPath(path, tint.copy(alpha = 0.62f))
        clipPath(path) {
            val stripeColor = Color.White.copy(alpha = 0.17f)
            val stripeStep = 6.5.dp.toPx()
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
        drawPath(path, tint.copy(alpha = 0.30f), style = Stroke(width = 0.6.dp.toPx()))
    }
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
