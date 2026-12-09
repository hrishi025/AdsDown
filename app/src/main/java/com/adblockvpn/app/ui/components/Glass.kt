package com.adblockvpn.app.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.adblockvpn.app.ui.theme.Brand
import kotlin.math.cos
import kotlin.math.sin

private val isDark @Composable get() = MaterialTheme.colorScheme.background.luminanceApprox() < 0.5f

private fun Color.luminanceApprox() = 0.2126f * red + 0.7152f * green + 0.0722f * blue

/** Slowly drifting colour glows behind content ("aurora"). Cheap: three radial gradients on one Canvas. */
@Composable
fun AuroraBackground(modifier: Modifier = Modifier, intensity: Float = 1f, content: @Composable BoxScope.() -> Unit) {
    val t = rememberInfiniteTransition(label = "aurora")
    val phase by t.animateFloat(0f, 6.2832f, infiniteRepeatable(tween(24_000, easing = LinearEasing)), label = "phase")
    val a = (if (isDark) 0.22f else 0.14f) * intensity
    Box(modifier.background(MaterialTheme.colorScheme.background)) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width; val h = size.height
            fun glow(c: Color, cx: Float, cy: Float, r: Float) =
                drawCircle(Brush.radialGradient(listOf(c.copy(alpha = a), Color.Transparent), Offset(cx, cy), r), r, Offset(cx, cy))
            glow(Brand.Teal, w * (0.15f + 0.08f * cos(phase)), h * (0.06f + 0.03f * sin(phase)), w * 0.75f)
            glow(Brand.Indigo, w * (0.9f + 0.06f * sin(phase)), h * (0.18f + 0.04f * cos(phase)), w * 0.8f)
            glow(Brand.Violet, w * (0.5f + 0.1f * sin(phase * 0.5f)), h * (0.62f + 0.05f * cos(phase)), w * 0.9f)
        }
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onBackground) { content() }
    }
}

/** Frosted card: translucent surface, hairline light edge, generous radius. */
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    padding: Dp = 18.dp,
    radius: Dp = 26.dp,
    tint: Color = Color.Transparent,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(radius)
    val dark = isDark
    val base = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = if (dark) 0.72f else 0.92f)
    val edge = Brush.linearGradient(
        listOf(Color.White.copy(alpha = if (dark) 0.16f else 0.7f), Color.White.copy(alpha = if (dark) 0.03f else 0.2f), tint.copy(alpha = 0.18f)),
    )
    val haptic = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.975f else 1f, spring(stiffness = Spring.StiffnessMediumLow), label = "press")
    Column(
        modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(shape)
            .background(base)
            .background(Brush.linearGradient(listOf(tint.copy(alpha = if (dark) 0.20f else 0.10f), Color.Transparent), start = Offset.Zero, end = Offset(900f, 900f)))
            // Soft top sheen, like light falling on glass.
            .background(Brush.verticalGradient(listOf(Color.White.copy(alpha = if (dark) 0.05f else 0.35f), Color.Transparent), endY = 160f))
            .border(BorderStroke(1.dp, edge), shape)
            .then(
                if (onClick != null) Modifier.clickable(interaction, indication = androidx.compose.material3.ripple()) {
                    haptic.performHapticFeedback(HapticFeedbackType.ContextClick); onClick()
                } else Modifier,
            )
            .padding(padding),
        content = content,
    )
}

/** Text filled with the brand gradient. */
@Composable
fun GradientText(text: String, style: TextStyle, modifier: Modifier = Modifier, brush: Brush = Brush.linearGradient(listOf(Brand.Teal, Brand.Indigo, Brand.Violet))) {
    Text(text, modifier, style = style.copy(brush = brush), maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** Icon in a soft gradient squircle. */
@Composable
fun GlowIcon(icon: ImageVector, tint: Color, size: Dp = 40.dp) {
    Box(
        Modifier.size(size).clip(RoundedCornerShape(size * 0.36f))
            .background(Brush.linearGradient(listOf(tint.copy(alpha = 0.32f), tint.copy(alpha = 0.10f)))),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, tint = tint, modifier = Modifier.size(size * 0.52f)) }
}

/** Bento tile: icon, big animated number, caption, optional sparkline; shows an arrow when it opens something. */
@Composable
fun BentoTile(
    icon: ImageVector,
    tint: Color,
    value: Long,
    caption: String,
    modifier: Modifier = Modifier,
    valueText: String? = null,
    spark: List<Long> = emptyList(),
    onClick: (() -> Unit)? = null,
) {
    GlassCard(modifier, onClick = onClick, padding = 16.dp, radius = 24.dp, tint = tint) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            GlowIcon(icon, tint, 36.dp)
            Spacer(Modifier.weight(1f))
            if (onClick != null) Box(Modifier.size(26.dp).clip(CircleShape).background(tint.copy(alpha = 0.12f)), contentAlignment = Alignment.Center) {
                Icon(Icons.AutoMirrored.Rounded.ArrowForward, null, tint = tint, modifier = Modifier.size(14.dp))
            }
        }
        Spacer(Modifier.height(12.dp))
        if (valueText != null) Text(valueText, style = com.adblockvpn.app.ui.theme.NumberStyle, maxLines = 1)
        else AnimatedNumber(value, compact = true)
        Text(caption, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (spark.size > 1 && spark.any { it > 0 }) {
            Spacer(Modifier.height(8.dp))
            Sparkline(spark, tint, Modifier.fillMaxWidth().height(28.dp))
        }
    }
}

/** Compact status chip: coloured dot + label, optionally pulsing. */
@Composable
fun StatusChip(text: String, color: Color, live: Boolean = false, modifier: Modifier = Modifier) {
    Row(
        modifier.clip(CircleShape).background(color.copy(alpha = 0.14f)).border(1.dp, color.copy(alpha = 0.25f), CircleShape).padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        if (live) LiveDot(color) else Box(Modifier.size(8.dp).clip(CircleShape).background(color))
        Text(text, style = MaterialTheme.typography.labelMedium, color = color, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

data class NavDestination(val label: String, val icon: ImageVector)

/** Floating pill navigation bar; the selected item expands into a gradient capsule with its label. */
@Composable
fun FloatingNavBar(items: List<NavDestination>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    val haptic = LocalHapticFeedback.current
    Surface(
        modifier.navigationBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp).fillMaxWidth(),
        shape = RoundedCornerShape(30.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.94f),
        border = BorderStroke(1.dp, Color.White.copy(alpha = if (isDark) 0.08f else 0.5f)),
        shadowElevation = 12.dp,
    ) {
        Row(Modifier.padding(6.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            items.forEachIndexed { i, item ->
                val on = i == selected
                val fg by animateColorAsState(if (on) Color.White else MaterialTheme.colorScheme.onSurfaceVariant, label = "navfg")
                Row(
                    Modifier
                        .clip(CircleShape)
                        .then(if (on) Modifier.background(Brush.linearGradient(listOf(Brand.Teal, Brand.Indigo))) else Modifier)
                        .clickable { if (!on) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); onSelect(i) }
                        .padding(horizontal = if (on) 16.dp else 13.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(item.icon, item.label, tint = fg, modifier = Modifier.size(22.dp))
                    if (on) Text(item.label, Modifier.padding(start = 7.dp), color = fg, style = MaterialTheme.typography.labelLarge, maxLines = 1)
                }
            }
        }
    }
}
