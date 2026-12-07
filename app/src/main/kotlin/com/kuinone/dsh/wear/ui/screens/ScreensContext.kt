package com.kuinone.dsh.wear.ui.screens

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.animation.core.Animatable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import com.kuinone.dsh.wear.ui.DshScreen
import com.kuinone.dsh.wear.ui.PageHeader
import com.kuinone.dsh.wear.ui.Panel

/**
 * 上下文详情: one big ring plus the numbers behind it.
 *
 * The Host never publishes the model's context window, so the ring is drawn against the largest
 * prompt this session has seen — a self-referential scale that still answers "am I near the top?".
 */
@Composable
fun ContextPage(
    usage: com.kuinone.dsh.protocol.ChatReducer.Usage,
    used: Long,
    ceiling: Long,
) {
    val u = usage
    val fraction = if (ceiling > 0) (used.toFloat() / ceiling).coerceIn(0f, 1f) else 0f
    // First open sweeps the ring from zero; later frames spring to the new value.
    val ring = remember { Animatable(0f) }
    LaunchedEffect(fraction) {
        ring.animateTo(fraction, spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessLow))
    }
    DshScreen {
        item { PageHeader("上下文详情") }
        item {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxWidth()) {
                ContextRing(progress = ring.value, used = used, ceiling = ceiling)
            }
        }
        item {
            Panel(modifier = Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surfaceContainer) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
                    DetailRow("已用上下文", formatTokens(used))
                    DetailRow("会话峰值", if (ceiling > 0) formatTokens(ceiling) else "—")
                    DetailRow("本回合提示", formatTokens(u.prompt))
                    DetailRow("本回合输出", formatTokens(u.output))
                    DetailRow("缓存命中", if ((u.cacheHit ?: 0.0) > 0) "${(((u.cacheHit ?: 0.0)) * 100).toInt()}%" else "—")
                    DetailRow("推理 token", formatTokens(u.reasoning))
                }
            }
        }
        item {
            Text(
                text = "电脑没有下发上下文窗口大小，环形图按本会话见过的最大提示量作为满量程。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 6.dp),
            )
        }
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Text(text = value, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun ContextRing(progress: Float, used: Long, ceiling: Long) {
    val track = MaterialTheme.colorScheme.surfaceContainerHigh
    val accent = MaterialTheme.colorScheme.primary
    Box(contentAlignment = Alignment.Center, modifier = Modifier.size(150.dp)) {
        Canvas(modifier = Modifier.size(150.dp)) {
            val stroke = 12.dp.toPx()
            val inset = stroke / 2
            val side = Size(size.width - stroke, size.height - stroke)
            drawArc(color = track, startAngle = 0f, sweepAngle = 360f, useCenter = false,
                topLeft = Offset(inset, inset), size = side, style = Stroke(stroke, cap = StrokeCap.Round))
            if (progress > 0f) {
                drawArc(color = accent, startAngle = -90f, sweepAngle = 360f * progress, useCenter = false,
                    topLeft = Offset(inset, inset), size = side, style = Stroke(stroke, cap = StrokeCap.Round))
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = if (ceiling > 0) "${(progress * 100).toInt()}%" else "—",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                text = formatTokens(used) + " / " + if (ceiling > 0) formatTokens(ceiling) else "?",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** 61,500 -> "61.5k" in the ring caption. */
private fun formatTokens(value: Long): String {
    val v = value.toDouble()
    return when {
        value >= 1_000_000L -> trimZero(v / 1_000_000.0) + "M"
        value >= 1_000L -> trimZero(v / 1_000.0) + "k"
        else -> value.toString()
    }
}

private fun trimZero(v: Double): String =
    String.format(java.util.Locale.US, "%.1f", v).removeSuffix(".0")
