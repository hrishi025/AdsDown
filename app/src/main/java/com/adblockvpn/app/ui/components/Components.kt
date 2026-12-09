package com.adblockvpn.app.ui.components

import android.graphics.Bitmap
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.adblockvpn.app.data.HourBucket
import com.adblockvpn.app.ui.theme.Brand
import com.adblockvpn.app.ui.theme.NumberStyle
import com.adblockvpn.app.ui.theme.extended
import java.text.NumberFormat
import kotlin.math.ln
import kotlin.math.pow

fun formatCount(n: Long): String = NumberFormat.getIntegerInstance().format(n)

fun formatCompact(n: Long): String = when {
    n >= 1_000_000 -> "%.1fM".format(n / 1_000_000.0)
    n >= 10_000 -> "%.1fK".format(n / 1_000.0)
    else -> formatCount(n)
}

fun formatBytes(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val exp = (ln(bytes.toDouble()) / ln(1024.0)).toInt().coerceAtMost(4)
    return "%.1f %sB".format(bytes / 1024.0.pow(exp), "KMGT"[exp - 1])
}

/** Card with a hairline border, used everywhere for a consistent, layered look. */
@Composable
fun AppCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    padding: Dp = 18.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = MaterialTheme.shapes.large
    Surface(
        modifier = modifier.then(if (onClick != null) Modifier.clip(shape).clickable(onClick = onClick) else Modifier),
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.extended.cardBorder),
    ) {
        Column(Modifier.padding(padding), content = content)
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, trailing: @Composable (() -> Unit)? = null) {
    Row(modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        trailing?.invoke()
    }
}

/** Rounded icon badge with a tinted background. */
@Composable
fun IconBadge(icon: ImageVector, tint: Color, size: Dp = 40.dp) {
    Box(
        Modifier.size(size).clip(RoundedCornerShape(size / 3)).background(tint.copy(alpha = 0.14f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(size * 0.55f))
    }
}

@Composable
fun Pill(text: String, color: Color, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier = modifier.clip(CircleShape).background(color.copy(alpha = 0.15f)).padding(horizontal = 10.dp, vertical = 4.dp),
        color = color,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
    )
}

/** Number that counts up smoothly whenever the value changes. */
@Composable
fun AnimatedNumber(value: Long, modifier: Modifier = Modifier, style: androidx.compose.ui.text.TextStyle = NumberStyle, color: Color = Color.Unspecified, compact: Boolean = false) {
    val anim = remember { Animatable(value.toFloat()) }
    LaunchedEffect(value) { anim.animateTo(value.toFloat(), tween(700, easing = FastOutSlowInEasing)) }
    val shown = anim.value.toLong()
    Text(if (compact) formatCompact(shown) else formatCount(shown), modifier = modifier, style = style, color = color, maxLines = 1)
}

@Composable
fun StatTile(icon: ImageVector, tint: Color, label: String, value: Long, modifier: Modifier = Modifier, suffix: String = "", text: String? = null) {
    AppCard(modifier, padding = 16.dp) {
        IconBadge(icon, tint, 34.dp)
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            if (text != null) Text(text, style = NumberStyle, maxLines = 1) else AnimatedNumber(value, compact = true)
            if (suffix.isNotEmpty()) Text(suffix, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 2.dp, bottom = 3.dp))
        }
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** App icon from a bitmap, falling back to a letter avatar. */
@Composable
fun AppIcon(bitmap: Bitmap?, label: String, size: Dp = 40.dp) {
    val image: ImageBitmap? = remember(bitmap) { bitmap?.asImageBitmap() }
    if (image != null) {
        Image(image, contentDescription = null, modifier = Modifier.size(size).clip(RoundedCornerShape(size / 4)))
    } else {
        Box(
            Modifier.size(size).clip(RoundedCornerShape(size / 4)).background(MaterialTheme.colorScheme.secondaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Text(label.firstOrNull()?.uppercase() ?: "?", color = MaterialTheme.colorScheme.onSecondaryContainer, fontWeight = FontWeight.Bold)
        }
    }
}

/** Horizontal proportion bar used in rankings. */
@Composable
fun RatioBar(fraction: Float, color: Color, modifier: Modifier = Modifier) {
    val animated by animateFloatAsState(fraction.coerceIn(0f, 1f), tween(800), label = "ratio")
    Box(modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant)) {
        Box(Modifier.fillMaxWidth(animated).height(6.dp).clip(CircleShape).background(color))
    }
}

/**
 * The main protection toggle: a large circular button with a rotating gradient ring and a breathing halo
 * while protection is on.
 */
@Composable
fun PowerButton(on: Boolean, busy: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, size: Dp = 168.dp) {
    val transition = rememberInfiniteTransition(label = "power")
    val rotation by transition.animateFloat(0f, 360f, infiniteRepeatable(tween(if (busy) 900 else 6000, easing = LinearEasing)), label = "ring")
    val breath by transition.animateFloat(0.85f, 1f, infiniteRepeatable(tween(1800, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "halo")
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val pressScale by animateFloatAsState(if (pressed) 0.94f else 1f, label = "press")
    val glow by animateFloatAsState(if (on) 1f else 0f, tween(600), label = "glow")
    val ringBrush = Brush.sweepGradient(listOf(Brand.Teal, Brand.Indigo, Brand.Violet, Brand.Teal))
    val idleRing = MaterialTheme.colorScheme.outline
    val core = MaterialTheme.colorScheme.surfaceContainerHighest

    Box(modifier.size(size * 1.35f), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize().scale(breath)) {
            if (glow > 0f) {
                drawCircle(
                    Brush.radialGradient(listOf(Brand.Teal.copy(alpha = 0.35f * glow), Brand.Indigo.copy(alpha = 0.12f * glow), Color.Transparent)),
                    radius = this.size.minDimension / 2,
                )
            }
        }
        Box(
            Modifier
                .size(size)
                .scale(pressScale)
                .clip(CircleShape)
                .clickable(interactionSource = interaction, indication = null, onClick = onClick)
                .drawBehind {
                    val stroke = 6.dp.toPx()
                    drawCircle(core, radius = this.size.minDimension / 2 - stroke)
                    if (on || busy) {
                        rotate(rotation) {
                            drawArc(ringBrush, 0f, if (busy) 110f else 360f, false, style = Stroke(stroke, cap = StrokeCap.Round),
                                topLeft = Offset(stroke / 2, stroke / 2), size = Size(this.size.width - stroke, this.size.height - stroke))
                        }
                    } else {
                        drawCircle(idleRing, radius = this.size.minDimension / 2 - stroke / 2, style = Stroke(stroke))
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Rounded.PowerSettingsNew,
                contentDescription = null,
                tint = if (on) Brand.Teal else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(size * 0.36f),
            )
        }
    }
}

/** 24-hour stacked bar chart: all requests behind, blocked in the accent color. */
@Composable
fun HourlyChart(buckets: List<HourBucket>, modifier: Modifier = Modifier) {
    val ext = MaterialTheme.extended
    val reveal = remember { Animatable(0f) }
    LaunchedEffect(Unit) { reveal.animateTo(1f, tween(900, easing = FastOutSlowInEasing)) }
    val max = (buckets.maxOfOrNull { it.requests } ?: 0L).coerceAtLeast(1L)
    Canvas(modifier.fillMaxWidth().height(120.dp)) {
        val gap = 3.dp.toPx()
        val barWidth = (size.width - gap * (buckets.size - 1)) / buckets.size.coerceAtLeast(1)
        val radius = CornerRadius(barWidth / 2.5f)
        buckets.forEachIndexed { i, b ->
            val x = i * (barWidth + gap)
            val hReq = (b.requests.toFloat() / max) * size.height * reveal.value
            val hBlk = (b.blocked.toFloat() / max) * size.height * reveal.value
            drawRoundRect(ext.chartRequests, Offset(x, size.height - hReq.coerceAtLeast(2f)), Size(barWidth, hReq.coerceAtLeast(2f)), radius)
            if (hBlk > 0f) drawRoundRect(ext.chartBlocked, Offset(x, size.height - hBlk), Size(barWidth, hBlk), radius)
        }
    }
}

@Composable
fun LegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(color))
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Small pulsing dot that signals live data. */
@Composable
fun LiveDot(color: Color, modifier: Modifier = Modifier) {
    val t = rememberInfiniteTransition(label = "live")
    val a by t.animateFloat(0.3f, 1f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "alpha")
    Box(modifier.size(8.dp).clip(CircleShape).background(color.copy(alpha = a)))
}

@Composable
fun EmptyState(icon: ImageVector, title: String, body: String, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(40.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        IconBadge(icon, MaterialTheme.colorScheme.primary, 56.dp)
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

/** Gradient-outlined container for highlights. */
fun Modifier.gradientBorder(brush: Brush, shape: androidx.compose.ui.graphics.Shape = RoundedCornerShape(24.dp)) = border(1.dp, brush, shape)

@Composable
fun Divider() = Spacer(Modifier.fillMaxWidth().height(1.dp).background(MaterialTheme.colorScheme.outlineVariant))

@Composable
fun HSpace(w: Dp) = Spacer(Modifier.width(w))
