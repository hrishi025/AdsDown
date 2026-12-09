package com.adblockvpn.app.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** One stacked bar: segments drawn bottom-up in the order given. */
data class StackBar(val label: String, val segments: List<Pair<Color, Long>>) {
    val total get() = segments.sumOf { it.second }
}

/**
 * Stacked bar chart with touch scrubbing: dragging or tapping selects a bar and shows its breakdown
 * above the chart; [legend] names each segment color.
 */
@Composable
fun StackedBarChart(bars: List<StackBar>, legend: List<Pair<Color, String>>, modifier: Modifier = Modifier, height: Dp = 150.dp) {
    val track = MaterialTheme.colorScheme.surfaceVariant
    val reveal = remember { Animatable(0f) }
    LaunchedEffect(bars.size) { reveal.snapTo(0f); reveal.animateTo(1f, tween(800, easing = FastOutSlowInEasing)) }
    var selected by remember(bars.size) { mutableStateOf<Int?>(null) }
    val haptic = LocalHapticFeedback.current
    val max = (bars.maxOfOrNull { it.total } ?: 0L).coerceAtLeast(1L)

    Column(modifier) {
        val sel = selected?.let { bars.getOrNull(it) }
        Row(Modifier.fillMaxWidth().height(36.dp), verticalAlignment = Alignment.CenterVertically) {
            if (sel != null) {
                Text(sel.label, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                sel.segments.forEachIndexed { i, (color, v) ->
                    if (v > 0) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 10.dp)) {
                        Box(Modifier.size(8.dp).clip(CircleShape).background(color))
                        Text(" " + formatCompact(v), style = MaterialTheme.typography.labelMedium)
                    }
                }
            } else {
                legend.forEach { (c, l) -> Row(Modifier.padding(end = 14.dp)) { LegendDot(c, l) } }
            }
        }
        fun indexAt(x: Float, width: Float) = ((x / width) * bars.size).toInt().coerceIn(0, bars.lastIndex)
        Canvas(
            Modifier.fillMaxWidth().height(height)
                .pointerInput(bars.size) {
                    detectTapGestures { o -> if (bars.isNotEmpty()) { selected = indexAt(o.x, size.width.toFloat()).takeIf { it != selected } } }
                }
                .pointerInput(bars.size) {
                    detectDragGestures(onDragEnd = { selected = null }) { change, _ ->
                        if (bars.isEmpty()) return@detectDragGestures
                        val i = indexAt(change.position.x, size.width.toFloat())
                        if (i != selected) { selected = i; haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
                    }
                },
        ) {
            if (bars.isEmpty()) return@Canvas
            val gap = (size.width / bars.size * 0.28f).coerceIn(1.dp.toPx(), 6.dp.toPx())
            val w = (size.width - gap * (bars.size - 1)) / bars.size
            val r = CornerRadius(w / 3f)
            bars.forEachIndexed { i, bar ->
                val x = i * (w + gap)
                val dim = selected != null && selected != i
                drawRoundRect(track.copy(alpha = 0.5f), Offset(x, 0f), Size(w, size.height), r)
                var top = size.height
                bar.segments.forEach { (color, v) ->
                    if (v <= 0) return@forEach
                    val h = (v.toFloat() / max) * size.height * reveal.value
                    top -= h
                    drawRoundRect(if (dim) color.copy(alpha = 0.35f) else color, Offset(x, top), Size(w, h.coerceAtLeast(1.5f)), r)
                }
            }
        }
    }
}

/** One time bucket of [TrendChart]: everything processed and the blocked share of it. */
data class TrendPoint(val label: String, val total: Long, val blocked: Long)

private fun smoothPath(points: List<Offset>, close: Float? = null): Path = Path().apply {
    if (points.isEmpty()) return@apply
    if (close != null) { moveTo(points.first().x, close); lineTo(points.first().x, points.first().y) } else moveTo(points.first().x, points.first().y)
    for (i in 1 until points.size) {
        val p0 = points[i - 1]; val p1 = points[i]
        val cx = (p0.x + p1.x) / 2
        cubicTo(cx, p0.y, cx, p1.y, p1.x, p1.y)
    }
    if (close != null) { lineTo(points.last().x, close); close() }
}

/**
 * Smooth two-series area chart (processed vs blocked) with a dashed grid, axis labels, a reveal animation
 * and a scrub cursor: drag or tap to inspect a bucket; the header then shows its values.
 */
@Composable
fun TrendChart(
    points: List<TrendPoint>,
    modifier: Modifier = Modifier,
    height: Dp = 170.dp,
    totalColor: Color = MaterialTheme.colorScheme.secondary,
    blockedColor: Color = com.adblockvpn.app.ui.theme.Brand.Coral,
    totalLabel: String = "Processed",
    blockedLabel: String = "Blocked",
) {
    val reveal = remember { Animatable(0f) }
    LaunchedEffect(points.size) { reveal.snapTo(0f); reveal.animateTo(1f, tween(1100, easing = FastOutSlowInEasing)) }
    var selected by remember(points.size) { mutableStateOf<Int?>(null) }
    val haptic = LocalHapticFeedback.current
    val grid = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
    val axis = MaterialTheme.colorScheme.onSurfaceVariant
    val surface = MaterialTheme.colorScheme.surface
    val measurer = rememberTextMeasurer()
    val axisStyle = MaterialTheme.typography.labelSmall.copy(color = axis.copy(alpha = 0.8f))
    val max = (points.maxOfOrNull { it.total } ?: 0L).coerceAtLeast(1L)
    val niceMax = remember(max) { niceCeil(max) }

    Column(modifier) {
        val sel = selected?.let { points.getOrNull(it) }
        Row(Modifier.fillMaxWidth().height(40.dp), verticalAlignment = Alignment.CenterVertically) {
            if (sel != null) {
                Column(Modifier.weight(1f)) {
                    Text(sel.label, style = MaterialTheme.typography.labelMedium, color = axis)
                    Text(
                        if (sel.total == 0L) "No traffic" else "%.0f%% blocked".format(sel.blocked * 100.0 / sel.total),
                        style = MaterialTheme.typography.labelSmall, color = blockedColor,
                    )
                }
                ValueBadge(totalColor, formatCompact(sel.total))
                ValueBadge(blockedColor, formatCompact(sel.blocked))
            } else {
                LegendDot(totalColor, "$totalLabel  ${formatCompact(points.sumOf { it.total })}")
                Spacer(Modifier.size(16.dp))
                LegendDot(blockedColor, "$blockedLabel  ${formatCompact(points.sumOf { it.blocked })}")
            }
        }
        fun indexAt(x: Float, width: Float) = if (points.size < 2) 0 else ((x / width) * (points.size - 1) + 0.5f).toInt().coerceIn(0, points.lastIndex)
        Canvas(
            Modifier.fillMaxWidth().height(height)
                .pointerInput(points.size) {
                    detectTapGestures { o -> if (points.isNotEmpty()) selected = indexAt(o.x, size.width.toFloat()).takeIf { it != selected } }
                }
                .pointerInput(points.size) {
                    detectDragGestures(onDragEnd = { selected = null }, onDragCancel = { selected = null }) { change, _ ->
                        if (points.isEmpty()) return@detectDragGestures
                        val i = indexAt(change.position.x, size.width.toFloat())
                        if (i != selected) { selected = i; haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
                    }
                },
        ) {
            val top = 6.dp.toPx()
            val chartH = size.height - top
            // Grid: 4 dashed lines with value labels on the right.
            val dash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 5.dp.toPx()))
            for (g in 0..3) {
                val y = top + chartH * g / 3f
                drawLine(grid, Offset(0f, y), Offset(size.width, y), 1.dp.toPx(), pathEffect = if (g == 3) null else dash)
                if (g < 3) {
                    val text = formatCompact(niceMax * (3 - g) / 3)
                    val layout = measurer.measure(text, axisStyle)
                    drawText(layout, topLeft = Offset(size.width - layout.size.width, y + 2.dp.toPx()))
                }
            }
            if (points.isEmpty()) return@Canvas
            val step = if (points.size > 1) size.width / (points.size - 1) else 0f
            fun y(v: Long) = top + chartH * (1f - v.toFloat() / niceMax)
            val totalPts = points.mapIndexed { i, p -> Offset(i * step, y(p.total)) }
            val blockedPts = points.mapIndexed { i, p -> Offset(i * step, y(p.blocked)) }
            val baseline = top + chartH
            clipRect(right = size.width * reveal.value) {
                drawPath(smoothPath(totalPts, baseline), Brush.verticalGradient(listOf(totalColor.copy(alpha = 0.30f), totalColor.copy(alpha = 0f)), startY = top, endY = baseline))
                drawPath(smoothPath(totalPts), totalColor.copy(alpha = 0.9f), style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
                drawPath(smoothPath(blockedPts, baseline), Brush.verticalGradient(listOf(blockedColor.copy(alpha = 0.45f), blockedColor.copy(alpha = 0f)), startY = top, endY = baseline))
                drawPath(smoothPath(blockedPts), blockedColor.copy(alpha = 0.25f), style = Stroke(7.dp.toPx(), cap = StrokeCap.Round))
                drawPath(smoothPath(blockedPts), blockedColor, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round))
            }
            selected?.let { i ->
                val x = i * step
                drawLine(axis.copy(alpha = 0.5f), Offset(x, top), Offset(x, baseline), 1.dp.toPx(), pathEffect = dash)
                listOf(totalPts[i] to totalColor, blockedPts[i] to blockedColor).forEach { (o, c) ->
                    drawCircle(c.copy(alpha = 0.25f), 9.dp.toPx(), o)
                    drawCircle(surface, 5.dp.toPx(), o)
                    drawCircle(c, 3.5.dp.toPx(), o)
                }
            }
        }
        // X axis: first, middle and last bucket labels.
        if (points.size > 1) Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
            Text(points.first().label, style = axisStyle, modifier = Modifier.weight(1f))
            Text(points[points.size / 2].label, style = axisStyle, modifier = Modifier.weight(1f), textAlign = TextAlign.Center)
            Text(points.last().label, style = axisStyle, modifier = Modifier.weight(1f), textAlign = TextAlign.End)
        }
    }
}

@Composable
private fun ValueBadge(color: Color, text: String) {
    Row(
        Modifier.padding(start = 8.dp).clip(RoundedCornerShape(10.dp)).background(color.copy(alpha = 0.14f)).padding(horizontal = 9.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(color))
        Text(" $text", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
    }
}

/** Rounds up to a multiple of 3 that is 1.2–10 × 10ⁿ, so the three grid labels are round numbers. */
private fun niceCeil(v: Long): Long {
    if (v <= 3) return 3
    var mag = 1L
    while (mag * 10 <= v) mag *= 10
    return listOf(12L, 15L, 21L, 30L, 45L, 60L, 75L, 90L, 120L).map { it * mag / 10 }.first { it >= v }.let { (it + 2) / 3 * 3 }
}

/** Tiny line + fill sparkline for tiles. */
@Composable
fun Sparkline(values: List<Long>, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        if (values.size < 2) return@Canvas
        val max = values.max().coerceAtLeast(1L).toFloat()
        val step = size.width / (values.size - 1)
        val pts = values.mapIndexed { i, v -> Offset(i * step, size.height * (1f - v / max) * 0.9f + size.height * 0.05f) }
        drawPath(smoothPath(pts, size.height), Brush.verticalGradient(listOf(color.copy(alpha = 0.35f), color.copy(alpha = 0f))))
        drawPath(smoothPath(pts), color, style = Stroke(1.8.dp.toPx(), cap = StrokeCap.Round))
    }
}

/** Animated donut with segments and a centered label. */
@Composable
fun RingChart(segments: List<Pair<Color, Long>>, center: @Composable () -> Unit, modifier: Modifier = Modifier, size: Dp = 132.dp, stroke: Dp = 14.dp) {
    val track = MaterialTheme.colorScheme.surfaceVariant
    val sweep = remember { Animatable(0f) }
    LaunchedEffect(segments.sumOf { it.second }) { sweep.snapTo(0f); sweep.animateTo(1f, tween(900, easing = FastOutSlowInEasing)) }
    val total = segments.sumOf { it.second }.coerceAtLeast(1L)
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(size)) {
            val s = stroke.toPx()
            val arcSize = Size(this.size.width - s, this.size.height - s)
            val tl = Offset(s / 2, s / 2)
            drawArc(track, 0f, 360f, false, tl, arcSize, style = Stroke(s))
            var start = -90f
            segments.forEach { (c, v) ->
                val a = 360f * v / total * sweep.value
                if (a > 0.5f) drawArc(c, start, (a - 1.5f).coerceAtLeast(0.5f), false, tl, arcSize, style = Stroke(s, cap = StrokeCap.Round))
                start += a
            }
        }
        center()
    }
}

/** Pill-style segmented control. */
@Composable
fun <T> SegmentedSelector(options: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceContainer).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        options.forEach { o ->
            val on = o == selected
            val bg by animateColorAsState(if (on) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f) else Color.Transparent, label = "seg")
            Text(
                label(o),
                Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).background(bg).clickable { onSelect(o) }.padding(vertical = 9.dp),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 1,
            )
        }
    }
}

/** Ranking row: leading visual, title/subtitle, proportional bar, trailing value. */
@Composable
fun RankRow(
    title: String,
    subtitle: String?,
    value: String,
    fraction: Float,
    barColor: Color,
    leading: @Composable () -> Unit,
    onClick: (() -> Unit)? = null,
) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(vertical = 8.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        leading()
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(6.dp))
            RatioBar(fraction, barColor)
        }
        Text(value, style = MaterialTheme.typography.labelLarge)
    }
}

/** Letter avatar with a tinted background (companies, domains). */
@Composable
fun LetterAvatar(text: String, tint: Color, size: Dp = 36.dp) {
    Box(Modifier.size(size).clip(RoundedCornerShape(size / 3)).background(tint.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
        Text(text.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "?", color = tint, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
    }
}

/** Label + value pair used in breakdown legends. */
@Composable
fun MetricLine(color: Color, label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(color))
        Text(label, Modifier.weight(1f).padding(start = 10.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleSmall)
    }
}
