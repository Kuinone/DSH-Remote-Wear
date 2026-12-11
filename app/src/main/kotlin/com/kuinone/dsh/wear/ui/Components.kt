package com.kuinone.dsh.wear.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.ScalingLazyColumnDefaults
import androidx.wear.compose.foundation.lazy.ScalingLazyListScope
import androidx.wear.compose.foundation.lazy.AutoCenteringParams
import androidx.wear.compose.foundation.lazy.ScalingLazyListState
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.Card
import androidx.wear.compose.material3.CardDefaults
import androidx.wear.compose.material3.CircularProgressIndicator
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.LocalContentColor
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.ScrollIndicator
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.TimeText
import com.kuinone.dsh.wear.R
import com.kuinone.dsh.wear.ui.theme.LocalWearSettings


/**
 * Single-line label styling.
 *
 * Compose lays text out inside a box that reserves line-height leading above and below the glyphs,
 * and for CJK the ink sits above that box's centre — which reads as "text too high in the button".
 * Collapsing the leading to the font size (and dropping legacy font padding) puts the ink back on
 * the vertical centre of the control.
 */
@Composable
fun tightStyle(base: TextStyle = MaterialTheme.typography.bodySmall): TextStyle =
    base.copy(
        lineHeight = base.fontSize * 1.02f,
        platformStyle = PlatformTextStyle(includeFontPadding = false),
    )

/**
 * A button label that actually sits in the middle of its box.
 *
 * Compose reserves a full line box for text: with the default `includeFontPadding` and a line
 * height above the font size, the glyphs drift upward and every Wear button looks top-heavy.
 */
@Composable
fun ButtonLabel(text: String) {
    val style = tightStyle(MaterialTheme.typography.labelMedium)
    val density = LocalDensity.current
    // Buttons put the label inside a fixed-height pill, so what has to be centred is the glyph ink,
    // not the line box: the box splits the font's ascent and descent, and a face whose ascent runs
    // long (the CJK fallback behind Device Default does) leaves the ink visibly high on a real watch.
    // Measuring the actual ink with android.graphics.Paint keeps this correct on any font, instead of
    // baking in an offset that only fits the emulator.
    val dy = remember(text, style, density) {
        runCatching {
            if (text.contains('\n')) return@runCatching 0f
            val sizePx = with(density) { style.fontSize.toPx() }
            val linePx = with(density) {
                if (style.lineHeight.isSp) style.lineHeight.toPx() else sizePx * 1.02f
            }
            val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                textSize = sizePx
                typeface = android.graphics.Typeface.DEFAULT
            }
            val ink = android.graphics.Rect()
            paint.getTextBounds(text, 0, text.length, ink)
            if (ink.isEmpty) return@runCatching 0f
            LabelInk.offsetPx(linePx, paint.fontMetrics.ascent, ink.top.toFloat(), ink.bottom.toFloat())
                .coerceIn(-2f * density.density, 2f * density.density) / density.density
        }.getOrDefault(0f)
    }
    Text(
        text = text,
        style = style,
        textAlign = TextAlign.Center,
        modifier = if (dy == 0f) Modifier else Modifier.offset(y = dy.dp),
    )
}

/**
 * Screen scaffold shared by every page: scaling list + clock + scroll indicator, all gated by the
 * user's interface settings so the watch UI can be stripped down to a bare list.
 */
@Composable
fun DshScreen(
    state: ScalingLazyListState = rememberScalingLazyListState(),
    autoCenter: Boolean = true,
    /** Extra bottom inset: the chat screen keeps a fixed action bar over the list. */
    bottomInset: Dp = 0.dp,
    content: ScalingLazyListScope.() -> Unit,
) {
    val settings = LocalWearSettings.current
    // "Fan" effect: on a round screen items shrink as they approach the bezel. Turning it off keeps
    // every row at full size, which is easier to read for tall cards.
    val scaling = remember(settings.fanListEffect) {
        if (settings.fanListEffect) {
            ScalingLazyColumnDefaults.scalingParams()
        } else {
            ScalingLazyColumnDefaults.scalingParams(
                edgeScale = 1f,
                minTransitionArea = 0f,
                maxTransitionArea = 0f,
            )
        }
    }
    ScreenScaffold(
        scrollState = state,
        timeText = { if (settings.showTimeText) TimeText() },
        scrollIndicator = { if (settings.showScrollIndicator) ScrollIndicator(state = state) },
    ) {
        ScalingLazyColumn(
            modifier = Modifier.fillMaxSize(),
            state = state,
            contentPadding = PaddingValues(
                start = 12.dp,
                end = 12.dp,
                top = 26.dp,
                bottom = 26.dp + bottomInset,
            ),
            verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
            scalingParams = scaling,
            // Long, scrollable content (a chat) reads better anchored to the top; a short settings
            // page looks better floating in the middle of the circle.
            autoCentering = if (autoCenter) AutoCenteringParams() else null,
        ) {
            content()
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}

@Composable
fun PageHeader(text: String) {
    ListHeader {
        Text(
            text = text,
            textAlign = TextAlign.Center,
        )
    }
}

/**
 * Primary action row: an icon followed by its label, per the M3 Expressive rule that every main
 * action carries a Material icon.
 */
@Composable
fun ActionRow(
    @DrawableRes icon: Int,
    label: String,
    secondary: String? = null,
    trailing: String? = null,
    /** Single-line label: used by one-row summaries where a wrapped label collides with the trailing glyph. */
    compact: Boolean = false,
    @DrawableRes trailingIcon: Int? = null,
    enabled: Boolean = true,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val settings = LocalWearSettings.current
    Card(
        onClick = onClick,
        // Wear's Card enforces a minimum container height and stacks its content at the top, which
        // reads as "text sits too high" on short rows. Pinning the height to the content's intrinsic
        // minimum keeps the row snug so the centred row lands in the middle of the pill.
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min),
        onLongClick = onLongClick,
        enabled = enabled,
        // High contrast keeps every control's edge visible on a black watch face.
        border = if (com.kuinone.dsh.wear.ui.theme.LocalHighContrast.current) {
            BorderStroke(1.dp, Color.White)
        } else {
            null
        },
    ) {
        // The Wear card stretches its content column to the card's minimum height; a plain
        // Column places children at the top, which is why single-line labels looked high.
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (settings.showIcons) {
                Icon(
                    painter = painterResource(icon),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    // CJK glyphs fill the em box, which sits above the Latin baseline; the ink
                    // therefore reads ~1dp high inside an otherwise centred row.
                    .offset(y = 1.dp),
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = if (compact) 1 else Int.MAX_VALUE,
                    softWrap = !compact,
                )
                if (secondary != null) {
                    Text(
                        text = secondary,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (trailingIcon != null) {
                Icon(
                    painter = painterResource(trailingIcon),
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (trailing != null) {
                Text(
                    text = trailing,
                    softWrap = false,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
    }
}

/** Big tappable action used for the one thing a screen is mostly about. */
@Composable
fun PrimaryAction(
    @DrawableRes icon: Int,
    label: String,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        // Wear M3's 52dp button is unnecessarily tall on a 400px round screen; 46dp still leaves a
        // comfortable hit area while keeping two buttons plus a label inside the safe circle.
        modifier = Modifier.fillMaxWidth().height(40.dp),
        icon = {
            Icon(
                painter = painterResource(icon),
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
        },
        label = { ButtonLabel(label) },
    )
}

enum class PillTone { Neutral, Live, Warn, Error }

@Composable
fun StatusPill(text: String, tone: PillTone = PillTone.Neutral) {
    val color = when (tone) {
        PillTone.Live -> MaterialTheme.colorScheme.primary
        PillTone.Warn -> MaterialTheme.colorScheme.tertiary
        PillTone.Error -> MaterialTheme.colorScheme.error
        PillTone.Neutral -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 6.dp)) {
        Canvas(Modifier.size(8.dp)) { drawCircle(color = color) }
        Spacer(Modifier.width(6.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
fun Loading(label: String? = null) {
    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(modifier = Modifier.size(28.dp))
            if (label != null) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
fun EmptyHint(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

@Composable
fun ErrorBanner(message: String) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
        ),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                painter = painterResource(R.drawable.ic_m3_info),
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}

/**
 * Rounded container used wherever a Material 3 `Surface` would be used on a phone. Wear M3 has no
 * `Surface` composable, so this is a coloured, optionally clickable panel.
 */
@Composable
fun Panel(
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.surfaceContainer,
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
    shape: Shape = MaterialTheme.shapes.large,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shaped = modifier.background(color, shape)
    val clickable = if (onClick != null) shaped.clickable(onClick = onClick) else shaped
    CompositionLocalProvider(LocalContentColor provides contentColor) {
        Column(modifier = clickable, content = content)
    }
}

/** A small on-watch chip; the Wear M3 set has no chip, so this mirrors the phone look. */
@Composable
fun DshChip(
    text: String,
    selected: Boolean = false,
    @DrawableRes icon: Int? = null,
    onClick: () -> Unit,
) {
    Panel(
        shape = CircleShape,
        color = if (selected) MaterialTheme.colorScheme.primaryContainer
        else MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
        else MaterialTheme.colorScheme.onSurface,
        onClick = onClick,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (icon != null) {
                Icon(
                    painter = painterResource(icon),
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                    tint = LocalContentColor.current,
                )
            }
            Text(text = text, style = MaterialTheme.typography.labelSmall, maxLines = 1)
        }
    }
}

/**
 * One-line meter for the numbers a long session lives on: how big the prompt is, how much of it was
 * served from the provider cache, and what this session has spent so far.
 *
 * The Host does not publish a model context window, so the prompt size is shown as an absolute
 * count instead of a percentage of an invented limit.
 */
@Composable
fun UsageBar(
    usage: com.kuinone.dsh.protocol.ChatReducer.Usage,
    contextTokens: Long,
    modifier: Modifier = Modifier,
) {
    // One line only: on a 400 px display the three numbers have to share ~46 characters, so the
    // Chinese labels stay short and the arrows stand in for "prompt" / "output".
    val label = MaterialTheme.typography.labelSmall
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val hit = usage.cacheHit
    val text = buildAnnotatedString {
        append("上下文")
        withStyle(SpanStyle(color = MaterialTheme.colorScheme.onSurface)) {
            append(formatTokens(contextTokens))
        }
        if (hit != null) {
            append("·")
            withStyle(
                SpanStyle(
                    color = if (hit >= 0.5f) MaterialTheme.colorScheme.primary else muted,
                ),
            ) { append("${(hit * 100).toInt()}%") }
        }
        append("·↑")
        append(formatTokens(usage.prompt))
        append("↓")
        append(formatTokens(usage.output))
    }
    Text(
        text = text,
        style = label,
        color = muted,
        textAlign = TextAlign.Center,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 2.dp),
    )
}

/** 1234 -> "1.2k", 1250000 -> "1.3M": readable on a 400 px screen. */
fun formatTokens(value: Long): String = when {
    value >= 1_000_000L -> String.format(java.util.Locale.US, "%.1fM", value / 1_000_000.0)
    value >= 1_000L -> String.format(java.util.Locale.US, "%.1fk", value / 1_000.0)
    else -> value.toString()
}

/**
 * On-demand speech for the last answer.
 *
 * The engine is created lazily and torn down with the screen: a watch has one audio focus and a
 * long-lived engine would keep it alive in the background for no reason.
 */

/**
 * Text that is never cut with an ellipsis: long content collapses to [collapsedLines]
 * and offers a one-tap 「展开全文」 instead of silently losing the rest.
 *
 * The overflow flag comes from `onTextLayout`, so short text costs nothing extra and
 * shows no toggle at all.
 */
@Composable
fun ExpandableText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.bodySmall,
    color: Color = LocalContentColor.current,
    collapsedLines: Int = 5,
    toggleStyle: TextStyle = MaterialTheme.typography.labelSmall,
) {
    var expanded by remember(text) { mutableStateOf(false) }
    var overflowing by remember(text) { mutableStateOf(false) }
    Column(modifier = modifier) {
        Text(
            text = text,
            style = style,
            color = color,
            maxLines = if (expanded) Int.MAX_VALUE else collapsedLines,
            overflow = if (expanded) TextOverflow.Clip else TextOverflow.Ellipsis,
            onTextLayout = { layout ->
                if (!expanded && layout.hasVisualOverflow && !overflowing) overflowing = true
            },
        )
        if (overflowing) {
            Text(
                text = if (expanded) "收起" else "展开全文",
                style = toggleStyle,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .padding(top = 2.dp)
                    .clickable { expanded = !expanded },
            )
        }
    }
}
