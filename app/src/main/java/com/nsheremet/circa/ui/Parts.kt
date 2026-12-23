package com.nsheremet.circa.ui

import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.TextStyle
import androidx.compose.material3.LocalTextStyle
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.AlignmentLine
import androidx.compose.ui.layout.HorizontalAlignmentLine
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.time.LocalDate

/** The stock Material pieces every screen shares, set up once: connected buttons, chip, switch and grouped list. */

/** From [style] down to 10 dp, for a word in a button that cannot grow: at a large font it shrinks instead of losing its end. */
@Composable
internal fun shrinking(style: TextStyle) = TextAutoSize.StepBased(with(LocalDensity.current) { 10.dp.toSp() }, style.fontSize, 0.5.sp)

/** Connected button group: one of [options] is chosen. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun Segmented(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    val s = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)) {
        options.forEachIndexed { i, o ->
            ToggleButton(
                i == selected, { onSelect(i) },
                Modifier.weight(1f).semantics { role = Role.RadioButton; this.selected = i == selected },
                shapes = when (i) {
                    0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                    options.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                    else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                },
                // The default is the card's own tone, on which the group would vanish.
                colors = ToggleButtonDefaults.colors(containerColor = s.surfaceContainerHighest, contentColor = s.onSurfaceVariant),
                contentPadding = PaddingValues(horizontal = AppSpace.s),
            ) { Text(o, fontWeight = if (i == selected) FontWeight.SemiBold else null, maxLines = 1, softWrap = false, autoSize = shrinking(LocalTextStyle.current)) }
        }
    }
}

/** Filter chip: a check mark while [selected], else its [icon]; [trailing] is a small text after the name (the time it was logged). */
@Composable
internal fun Chip(text: String, selected: Boolean, onClick: () -> Unit, icon: ImageVector? = null, trailing: String? = null) = FilterChip(
    selected, onClick,
    label = {
        Row(horizontalArrangement = Arrangement.spacedBy(AppSpace.xs)) {
            Text(text)
            if (trailing != null) Text(trailing, fontWeight = FontWeight.Normal, modifier = Modifier.alpha(0.8f))
        }
    },
    leadingIcon = (if (selected) Icons.Rounded.Check else icon)?.let { { Icon(it, null, Modifier.size(FilterChipDefaults.IconSize)) } },
    colors = FilterChipDefaults.filterChipColors(labelColor = AppTheme.colors.label, iconColor = AppTheme.colors.tint),
)

/** The Material switch with a check or a cross in its thumb. It only shows the state: the row it ends is what is tapped, so that TalkBack reads both as one. */
@Composable
internal fun AppSwitch(checked: Boolean, enabled: Boolean = true) = Switch(
    checked, null, enabled = enabled,
    thumbContent = { Icon(if (checked) Icons.Rounded.Check else Icons.Rounded.Close, null, Modifier.size(SwitchDefaults.IconSize)) },
)

/** Icon in a tonal circle. */
@Composable
internal fun LeadIcon(icon: ImageVector, size: Dp = 40.dp) {
    val s = MaterialTheme.colorScheme
    Box(Modifier.size(size).background(s.secondaryContainer, CircleShape), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = s.onSecondaryContainer, modifier = Modifier.size(size / 2))
    }
}

/** Above this font scale a line that is short at the default size may need a second one, and the values of a table the whole width of its card. */
internal const val LARGE_FONT = 1.15f

/**
 * A [title] with its [figure] at the right of it, on one baseline or, when [centred], on each other's middle. When the longest word of the title does not fit
 * beside the figure, as at a large font, the figure stands under it: at the left, or when [centred] at the right, in one column with those of the other rows.
 */
@Composable
internal fun TitleAndFigure(title: @Composable () -> Unit, figure: @Composable () -> Unit, modifier: Modifier = Modifier, gap: Dp = AppSpace.m, centred: Boolean = false) =
    Layout({ title(); figure() }, modifier) { parts, limits ->
        val wide = limits.maxWidth
        val f = parts.getOrNull(1)?.measure(Constraints(maxWidth = wide))
        val room = if (f == null) wide else wide - f.width - gap.roundToPx()
        val under = parts[0].minIntrinsicWidth(Constraints.Infinity) > room
        val t = parts[0].measure(Constraints.fixedWidth(if (under) wide else room))
        when {
            f == null -> layout(wide, t.height) { t.placeRelative(0, 0) }
            under -> {
                val y = t.height + AppSpace.xs.roundToPx()
                layout(wide, y + f.height) { t.placeRelative(0, 0); f.placeRelative(if (centred) wide - f.width else 0, y) }
            }
            centred -> {
                val h = maxOf(t.height, f.height)
                layout(wide, h) { t.placeRelative(0, Alignment.CenterVertically.align(t.height, h)); f.placeRelative(wide - f.width, Alignment.CenterVertically.align(f.height, h)) }
            }
            else -> {
                val line = maxOf(t[FirstBaseline], f[FirstBaseline])
                val (ty, fy) = line - t[FirstBaseline] to line - f[FirstBaseline]
                layout(wide, maxOf(ty + t.height, fy + f.height)) { t.placeRelative(0, ty); f.placeRelative(wide - f.width, fy) }
            }
        }
    }

/** True inside a [Group]. */
internal val LocalInGroup = compositionLocalOf { false }

/** Grouped list: every direct child is a row on its own tone, 2 dp apart; only the group's outer corners are large, whichever rows are shown. */
@Composable
internal fun Group(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val c = AppTheme.colors
    var rows by remember { mutableStateOf(emptyList<Pair<Int, Int>>()) } // top and height of each row
    CompositionLocalProvider(LocalInGroup provides true) {
        Layout(
            content,
            modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).drawBehind {
                rows.forEachIndexed { i, (top, height) ->
                    // The edge line follows the group's own corners.
                    val (up, down) = (if (i == 0) 24.dp else 4.dp) to (if (i == rows.lastIndex) 24.dp else 4.dp)
                    pane(c, RoundedCornerShape(up, up, down, down), Offset(0f, top.toFloat()), Size(size.width, height.toFloat()))
                }
            },
        ) { measurables, constraints ->
            val shown = measurables.map { it.measure(constraints.copy(minHeight = 0)) }.filter { it.height > 0 }
            val gap = 2.dp.roundToPx()
            var y = 0
            val places = shown.map { p -> (y to p.height).also { y += p.height + gap } }
            // The tabs are laid out ahead too, where a part that opens is a row already: that pass places by its own list and leaves what is drawn alone.
            if (!isLookingAhead) rows = places
            layout(constraints.maxWidth, (y - gap).coerceAtLeast(0)) { shown.forEachIndexed { i, p -> p.placeRelative(0, places[i].first) } }
        }
    }
}

/** Row of a [Group]: [icon] in a circle (or any [lead]), title over [supporting], then [value] and [trailing]; a row that opens something ends in a chevron. With [checked] the whole row is a switch. */
@Composable
internal fun GroupRow(
    title: String,
    supporting: String? = null,
    icon: ImageVector? = null,
    lead: (@Composable () -> Unit)? = null,
    value: CharSequence? = null,
    trailing: (@Composable () -> Unit)? = null,
    enabled: Boolean = true,
    checked: Boolean? = null,
    onCheck: (Boolean) -> Unit = {},
    onClick: (() -> Unit)? = null,
) {
    val c = AppTheme.colors
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp))
            .then(
                if (checked != null) Modifier.toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onCheck)
                else if (onClick != null) Modifier.clickable(enabled, role = Role.Button, onClick = onClick) else Modifier,
            )
            .heightIn(min = 64.dp).padding(horizontal = AppSpace.l, vertical = AppSpace.s),
        horizontalArrangement = Arrangement.spacedBy(AppSpace.m), verticalAlignment = Alignment.CenterVertically,
    ) {
        if (lead != null) lead() else if (icon != null) LeadIcon(icon)
        TitleAndFigure({
            Column {
                Text(title, style = AppType.body, color = if (enabled) c.label else c.secondaryLabel)
                if (!supporting.isNullOrEmpty()) Text(supporting, style = AppType.subhead, color = c.secondaryLabel)
            }
        }, { if (value != null) Text(value as? AnnotatedString ?: AnnotatedString(value.toString()), style = AppType.headline) }, Modifier.weight(1f), centred = true)
        if (checked != null) AppSwitch(checked, enabled) else if (trailing != null) trailing() else if (onClick != null && enabled) Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = c.secondaryLabel)
    }
}

/** The day that a page with a day strip shows ([LargeTitleScaffold] provides it); null on any other page. */
internal val LocalPageDay = compositionLocalOf<LocalDate?> { null }

/** Whether a part is open: closed at first, and closed again on another [day], also where a list gives a state back by its place. */
@Composable
internal fun rememberOpen(day: LocalDate? = LocalPageDay.current): MutableState<Boolean> = key(day) { rememberSaveable { mutableStateOf(false) } }

/**
 * The one way to show more: a title row that opens a part in place. [head] is that row without its chevron (a text, a [BandRow] or a [GroupRow] without
 * a click of its own); all of it is the tap target. [more] is the part that opens, directly under that row, where the finger is; it holds only what the closed
 * card does not show. A short figure without a touch of its own stands in [head] too, with [underTitle]. [face] stays on the surface below, such as a chart that keeps its own touch, and moves down. All bring their own padding, as in any card. It starts closed on every day and survives a tab switch; pass [state] only to open it from outside.
 */
@Composable
internal fun Opening(
    head: @Composable () -> Unit, modifier: Modifier = Modifier, state: MutableState<Boolean> = rememberOpen(),
    face: @Composable ColumnScope.() -> Unit = {}, more: @Composable ColumnScope.() -> Unit,
) {
    val ctx = LocalContext.current
    val haptic = LocalHapticFeedback.current
    var open by state
    val still = LocalReduceMotion.current || remember(open) { still(ctx) }
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().clickable(role = Role.Button) { haptic.tick(); open = !open }
                .semantics { stateDescription = if (open) "Open" else "Closed" }.padding(end = AppSpace.l),
        ) {
            // The chevron is centred on the title row, which ends where a figure under it begins.
            Box(
                Modifier.weight(1f).alignBy { (if (it[TitleEnd] == AlignmentLine.Unspecified) it.measuredHeight else it[TitleEnd]) / 2 }.heightIn(min = 48.dp),
                contentAlignment = Alignment.CenterStart,
            ) { head() }
            ExpandChevron(open, Modifier.alignBy { it.measuredHeight / 2 }.clearAndSetSemantics {}, still)
        }
        AnimatedVisibility(
            open,
            enter = if (still) EnterTransition.None else expandVertically(tween(OPENING_MS)) + fadeIn(tween(OPENING_MS)),
            exit = if (still) ExitTransition.None else shrinkVertically(tween(OPENING_MS)) + fadeOut(tween(OPENING_MS)),
        ) { Column(Modifier.padding(bottom = AppSpace.xs), content = more) } // with a [Note]'s own 12 dp the space a title has below it, which a [Plot] counts on
        face()
    }
}

/** [Opening] of a card: [title] is its one title line. */
@Composable
internal fun Opening(
    title: String, modifier: Modifier = Modifier, state: MutableState<Boolean> = rememberOpen(),
    face: @Composable ColumnScope.() -> Unit = {}, more: @Composable ColumnScope.() -> Unit,
) = Opening({ OpeningTitle(title) }, modifier, state, face, more)

/** The one title line of a card that opens. */
@Composable
internal fun OpeningTitle(title: String) = Text(title, Modifier.padding(AppSpace.l).semantics { heading() }, style = AppType.headline)

private val TitleEnd = HorizontalAlignmentLine(::minOf)

/** For a short figure under the title in the head of an [Opening]: it is as wide as the card, also under the chevron, which stays level with the title. */
internal fun Modifier.underTitle() = layout { figure, room ->
    val placed = figure.measure(room.copy(maxWidth = room.maxWidth + (20.dp + AppSpace.l).roundToPx())) // the chevron and the space after it
    layout(room.maxWidth, placed.height, mapOf(TitleEnd to 0)) { placed.placeRelative(0, 0) }
}

/** A paragraph of an opened part: plain small text. */
@Composable
internal fun Note(text: String) =
    Text(text, Modifier.padding(start = AppSpace.l, end = AppSpace.l, bottom = AppSpace.m), style = AppType.footnote, color = AppTheme.colors.secondaryLabel)

private val TABLE_VALUE = 84.dp

/** One line of a table: the name, two values and an [end] column of its own. Above [LARGE_FONT] the name stands over the two values, with the end beside it. */
@Composable
private fun TableLine(
    modifier: Modifier, name: @Composable (Modifier) -> Unit, with: @Composable (Modifier) -> Unit, without: @Composable (Modifier) -> Unit, end: (@Composable (Modifier) -> Unit)?,
) {
    if (LocalDensity.current.fontScale > LARGE_FONT) Column(modifier) {
        Row { name(Modifier.weight(1f)); end?.invoke(Modifier) }
        Row { with(Modifier.weight(1f)); without(Modifier.weight(1f)) }
    } else Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        name(Modifier.weight(1f))
        with(Modifier.width(TABLE_VALUE))
        without(Modifier.width(TABLE_VALUE))
        end?.invoke(Modifier.width(64.dp))
    }
}

/** The names of the columns of a table of [TableRow]s; [end] is that of its third one. */
@Composable
internal fun TableHead(modifier: Modifier = Modifier, end: String? = null) {
    fun column(name: String): @Composable (Modifier) -> Unit = { Text(name, it, style = AppType.footnote, color = AppTheme.colors.secondaryLabel, textAlign = TextAlign.End) }
    TableLine(modifier, { Box(it) }, column("With"), column("Without"), end?.let { column(it) })
}

/** One measure with and without something, in [color]; [change] is the third column in its own colour. */
@Composable
internal fun TableRow(
    name: String, with: AnnotatedString, without: AnnotatedString, modifier: Modifier = Modifier, color: Color = Color.Unspecified, change: Pair<String, Color>? = null,
) = TableLine(
    modifier,
    { Text(name, it, style = AppType.subhead, color = color) },
    { Text(with, it, style = AppType.subhead, color = color, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.End) },
    { Text(without, it, style = AppType.subhead, color = AppTheme.colors.secondaryLabel, textAlign = TextAlign.End) },
    change?.let { (text, tone) -> { Text(text, it, style = AppType.subhead, color = tone, textAlign = TextAlign.End) } },
)

/** One choice of a dialog's list: the chosen one is in primary with a check. */
@Composable
internal fun PickRow(text: String, chosen: Boolean, onClick: () -> Unit) {
    val color = if (chosen) AppTheme.colors.tint else AppTheme.colors.label
    Row(
        Modifier.fillMaxWidth().selectable(chosen, role = Role.RadioButton, onClick = onClick).padding(vertical = AppSpace.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, style = AppType.body, color = color, modifier = Modifier.weight(1f))
        if (chosen) Icon(Icons.Rounded.Check, null, tint = color)
    }
}
