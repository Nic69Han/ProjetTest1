package app.grappin.ui

import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.imePadding
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.res.stringResource
import app.grappin.R
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeChild
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

val CardRadius = 22.dp

/** Height reserved at the bottom of scrolling screens for the floating navigation bar. */
val LocalBottomBarInset = staticCompositionLocalOf { 0.dp }

/** Performs a light haptic cue. */
@Composable
fun rememberHaptic(): (HapticFeedbackType) -> Unit {
    val h = LocalHapticFeedback.current
    return remember(h) { { t -> runCatching { h.performHapticFeedback(t) } ; Unit } }
}

/** A white (light) / #14161E (dark) card, 22dp radius, very soft shadow in light mode only. */
@Composable
fun GCard(modifier: Modifier = Modifier, radius: Dp = CardRadius, color: Color = grappin.card, content: @Composable () -> Unit) {
    val g = grappin
    val shape = RoundedCornerShape(radius)
    Box(
        modifier
            .then(if (g.dark) Modifier else Modifier.shadow(10.dp, shape, ambientColor = g.ink.copy(alpha = 0.06f), spotColor = g.ink.copy(alpha = 0.08f)))
            .clip(shape)
            .background(color)
    ) { content() }
}

/** Round checkbox: filled circle with a check when on; 48dp touch target. */
@Composable
fun RoundCheck(checked: Boolean, onCheckedChange: (Boolean) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, description: String? = null) {
    val g = grappin
    Box(
        modifier
            .size(48.dp)
            .toggleable(value = checked, enabled = enabled, role = Role.Checkbox, onValueChange = onCheckedChange)
            .then(if (description != null) Modifier.semantics { contentDescription = description } else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        val fill by animateFloatAsState(if (checked) 1f else 0f, spring(stiffness = Spring.StiffnessMedium), label = "check")
        Box(
            Modifier.size(22.dp).clip(CircleShape)
                .background(g.accent.copy(alpha = fill))
                .border(2.dp, if (checked) g.accent else g.muted.copy(alpha = if (enabled) 0.5f else 0.25f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (checked) Icon(Icons.Filled.Check, null, Modifier.size(14.dp), tint = g.onAccent)
        }
    }
}

/** Rounded pill used for filters; the visual is compact but the touch target is 48dp high. */
@Composable
fun Pill(label: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, leading: (@Composable () -> Unit)? = null) {
    val g = grappin
    Box(
        modifier.heightIn(min = 48.dp).selectable(selected = selected, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier.clip(RoundedCornerShape(99.dp)).background(if (selected) g.chipSelected else g.chip).padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            leading?.invoke()
            Text(label, color = if (selected) g.onChipSelected else g.onChip, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}

/** Small non-interactive tag ("MP4 · 1080p", "Verified"...). */
@Composable
fun Tag(text: String, background: Color, color: Color, modifier: Modifier = Modifier) {
    Text(
        text, color = color, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
        modifier = modifier.clip(RoundedCornerShape(99.dp)).background(background).padding(horizontal = 10.dp, vertical = 4.dp),
    )
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(text.uppercase(), style = GrappinType.SectionLabel, color = grappin.muted, modifier = modifier)
}

/** Circular progress (52dp by default) around a label. A null [fraction] spins. */
@Composable
fun ProgressRing(fraction: Float?, modifier: Modifier = Modifier, size: Dp = 52.dp, stroke: Dp = 5.dp, dim: Boolean = false, content: @Composable () -> Unit) {
    val g = grappin
    val animated by animateFloatAsState(fraction ?: 0f, spring(stiffness = Spring.StiffnessLow), label = "ring")
    val spin = rememberInfiniteTransition(label = "spin")
    val angle by spin.animateFloat(0f, 360f, infiniteRepeatable(tween(1100, easing = LinearEasing), RepeatMode.Restart), label = "angle")
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val s = stroke.toPx()
            val inset = s / 2
            val arcSize = Size(this.size.width - s, this.size.height - s)
            drawArc(g.surface2, 0f, 360f, false, Offset(inset, inset), arcSize, style = Stroke(s))
            val color = if (dim) g.muted else g.amber
            if (fraction != null) {
                drawArc(color, -90f, 360f * animated.coerceIn(0f, 1f), false, Offset(inset, inset), arcSize, style = Stroke(s, cap = StrokeCap.Round))
            } else {
                drawArc(color, angle - 90f, 90f, false, Offset(inset, inset), arcSize, style = Stroke(s, cap = StrokeCap.Round))
            }
        }
        content()
    }
}

/** Number that glides to its new value instead of jumping. */
@Composable
fun animatedFloat(target: Float): Float = animateFloatAsState(target, spring(stiffness = Spring.StiffnessLow), label = "num").value

// ------------------------------------------------------------------ large title that collapses into the top bar

@Composable
fun LargeTitleHeader(title: String, subtitle: String?, modifier: Modifier = Modifier, trailing: (@Composable () -> Unit)? = null) {
    Row(
        modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(Modifier.weight(1f)) {
            if (subtitle != null) Text(subtitle, style = GrappinType.Subtitle, color = grappin.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(title, style = GrappinType.LargeTitle, color = grappin.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        trailing?.invoke()
    }
}

/** 0 while the large title is fully visible, 1 once it has scrolled away. */
@Composable
fun rememberCollapseFraction(state: LazyListState, thresholdDp: Int = 56): Float {
    val px = with(LocalDensity.current) { thresholdDp.dp.toPx() }
    val f by remember(state, px) {
        derivedStateOf {
            if (state.firstVisibleItemIndex > 0) 1f else (state.firstVisibleItemScrollOffset / px).coerceIn(0f, 1f)
        }
    }
    return f
}

/** Small top bar that fades in (background and centred title) as the large title collapses. */
@Composable
fun CollapsedTopBar(
    title: String, fraction: Float, modifier: Modifier = Modifier, titleAlignment: Alignment = Alignment.Center,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val g = grappin
    Box(modifier.fillMaxWidth().background(g.ground.copy(alpha = 0.94f * fraction))) {
        Column {
            Spacer(Modifier.windowInsetsTopHeight(WindowInsets.statusBars))
            Box(Modifier.fillMaxWidth().height(56.dp), contentAlignment = Alignment.Center) {
                Text(
                    title, color = g.ink, fontSize = 17.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.align(titleAlignment).alpha(fraction).then(if (titleAlignment == Alignment.Center) Modifier else Modifier.padding(horizontal = 20.dp)),
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically, content = actions)
            }
        }
    }
}

// ------------------------------------------------------------------ floating, frosted navigation bar

val NavBarHeight = 64.dp
val NavBarBottomGap = 12.dp

/** Frosted glass where the platform can blur (Android 12+); a more opaque translucent tint elsewhere. Shared by the nav bar and the mini-player. */
@Composable
fun frostedStyle(): HazeStyle {
    val g = grappin
    val tint = if (g.dark) Color(0xFF1E212D) else Color.White
    return HazeStyle(
        backgroundColor = g.ground,
        tint = HazeTint(tint.copy(alpha = 0.62f)),
        blurRadius = 24.dp,
        noiseFactor = 0.04f,
        fallbackTint = HazeTint(tint.copy(alpha = 0.94f)),
    )
}

/**
 * Bars of a fixed height (navigation bar, selection bar, mini-player) keep their labels inside at the largest font sizes: the text
 * grows with the font scale only up to [max]. The rest of the screen follows the scale in full.
 */
@Composable
fun CappedFontScale(max: Float = 1.3f, content: @Composable () -> Unit) {
    val d = androidx.compose.ui.platform.LocalDensity.current
    androidx.compose.runtime.CompositionLocalProvider(
        androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(d.density, minOf(d.fontScale, max)), content = content,
    )
}

/**
 * The navigation bar: Downloads on the left, the amber "+" (add links, raised above the bar) in the middle, the Bibliothèque on the
 * right. Labels sit under the two side icons; the one that is shown is amber (navy on the light theme). [selected] is null when no tab
 * is shown (nothing is highlighted).
 */
@Composable
fun FloatingNavBar(
    selected: Tab?, downloadsBadge: Int, onSelect: (Tab) -> Unit, onAdd: () -> Unit, hazeState: HazeState, modifier: Modifier = Modifier,
) = CappedFontScale { FloatingNavBarBody(selected, downloadsBadge, onSelect, onAdd, hazeState, modifier) }

@Composable
private fun FloatingNavBarBody(selected: Tab?, badge: Int, onSelect: (Tab) -> Unit, onAdd: () -> Unit, hazeState: HazeState, modifier: Modifier) {
    val g = grappin
    val shape = RoundedCornerShape(32.dp)
    val style = frostedStyle()
    val active = if (g.dark) g.amber else g.navy
    Box(
        modifier
            .padding(horizontal = 20.dp)
            .navigationBarsPadding()
            .padding(bottom = NavBarBottomGap)
            .fillMaxWidth()
            .height(NavBarHeight),
    ) {
        Box(
            Modifier.matchParentSize()
                .shadow(if (g.dark) 0.dp else 14.dp, shape, ambientColor = g.ink.copy(alpha = 0.08f), spotColor = g.ink.copy(alpha = 0.10f))
                .clip(shape)
                .hazeChild(hazeState, shape, style)
                .border(1.dp, g.ink.copy(alpha = 0.08f), shape),
        )
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            NavSide(Tab.DOWNLOADS, LibGlyphs.Download, stringResource(R.string.tab_downloads), selected == Tab.DOWNLOADS, active, badge, onSelect, Modifier.weight(1f))
            Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                val addLabel = stringResource(R.string.add_title)
                Box(
                    Modifier.offset(y = (-9).dp).size(56.dp)
                        .shadow(14.dp, CircleShape, ambientColor = g.amber.copy(alpha = 0.35f), spotColor = g.amber.copy(alpha = 0.55f))
                        .clip(CircleShape).background(g.amber)
                        .clickable(role = Role.Button, onClickLabel = addLabel, onClick = onAdd)
                        .semantics { contentDescription = addLabel },
                    contentAlignment = Alignment.Center,
                ) { app.grappin.ui.settings.GlyphIcon(LibGlyphs.Plus, Color(0xFF12141F), 26.dp) }
            }
            NavSide(Tab.LIBRARY, LibGlyphs.Library, stringResource(R.string.tab_library), selected == Tab.LIBRARY, active, 0, onSelect, Modifier.weight(1f))
        }
    }
}

@Composable
private fun NavSide(
    tab: Tab, glyph: app.grappin.ui.settings.Glyph, label: String, selected: Boolean, activeColor: Color, badge: Int, onSelect: (Tab) -> Unit, modifier: Modifier,
) {
    val g = grappin
    val color = if (selected) activeColor else g.muted
    Column(
        modifier.fillMaxHeight().clip(RoundedCornerShape(32.dp)).selectable(selected = selected, role = Role.Tab, onClick = { onSelect(tab) }),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
    ) {
        Box(contentAlignment = Alignment.Center) {
            app.grappin.ui.settings.GlyphIcon(glyph, color, 22.dp)
            if (badge > 0) {
                Text(
                    badge.coerceAtMost(99).toString(), color = g.onAmber, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold,
                    modifier = Modifier.align(Alignment.TopEnd).offset(x = 12.dp, y = (-6).dp).clip(RoundedCornerShape(99.dp)).background(g.amber).padding(horizontal = 5.dp),
                )
            }
        }
        Text(label, fontSize = 11.sp, fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.SemiBold, color = color, maxLines = 1)
    }
}

// ------------------------------------------------------------------ swipe to reveal actions

class SwipeAction(val label: String, val icon: ImageVector, val color: Color, val onClick: () -> Unit)

@Composable
fun SwipeActionsRow(
    actions: List<SwipeAction>, modifier: Modifier = Modifier, radius: Dp = 20.dp,
    shape: androidx.compose.ui.graphics.Shape = RoundedCornerShape(radius), content: @Composable () -> Unit,
) {
    if (actions.isEmpty()) { Box(modifier.clip(shape)) { content() }; return }
    val actionWidth = 88.dp
    val totalPx = with(LocalDensity.current) { (actionWidth * actions.size).toPx() }
    val offset = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    fun close() { scope.launch { offset.animateTo(0f, spring(stiffness = Spring.StiffnessMediumLow)) } }
    Box(
        modifier.clip(shape).semantics { customActions = actions.map { a -> CustomAccessibilityAction(a.label) { a.onClick(); true } } },
    ) {
        // Drawn only while the row is moved: at rest the coloured buttons must not show at the anti-aliased clip edge.
        val revealed by remember { derivedStateOf { offset.value < -1f } }
        if (revealed) Row(Modifier.matchParentSize(), horizontalArrangement = Arrangement.End) {
            actions.forEach { a ->
                Column(
                    Modifier.width(actionWidth).fillMaxHeight().background(a.color).clickable { close(); a.onClick() }.padding(horizontal = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                ) {
                    Icon(a.icon, null, Modifier.size(22.dp), tint = Color.White)
                    Text(a.label, color = Color.White, fontSize = 12.sp, lineHeight = 14.sp, fontWeight = FontWeight.Bold, maxLines = 2, textAlign = TextAlign.Center, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        Box(
            Modifier
                .offset { IntOffset(offset.value.roundToInt(), 0) }
                .draggable(
                    orientation = Orientation.Horizontal,
                    state = rememberDraggableState { d -> scope.launch { offset.snapTo((offset.value + d).coerceIn(-totalPx, 0f)) } },
                    onDragStopped = { v ->
                        val target = if (offset.value < -totalPx / 2 || v < -900f) -totalPx else 0f
                        offset.animateTo(target, spring(stiffness = Spring.StiffnessMediumLow))
                    },
                )
        ) { content() }
    }
}

// ------------------------------------------------------------------ segmented control

@Composable
fun SegmentedControl(options: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier, minHeight: Dp = 40.dp, role: Role = Role.RadioButton) {
    val g = grappin
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(g.surface2).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        options.forEachIndexed { i, label ->
            val sel = i == selected
            Box(
                Modifier.weight(1f).heightIn(min = minHeight).clip(RoundedCornerShape(9.dp))
                    .background(if (sel) (if (g.dark) g.card else Color.White) else Color.Transparent)
                    .selectable(selected = sel, role = role, onClick = { onSelect(i) }),
                contentAlignment = Alignment.Center,
            ) {
                Text(label, fontSize = 13.sp, fontWeight = if (sel) FontWeight.Bold else FontWeight.SemiBold, color = if (sel) g.ink else g.muted, textAlign = TextAlign.Center, maxLines = 1)
            }
        }
    }
}

/** Big pill button (navy "Analyse" / amber "Download N files"). */
@Composable
fun BigPillButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, amber: Boolean = false, enabled: Boolean = true, icon: ImageVector? = null) {
    val g = grappin
    // Disabled: a quiet surface with a readable muted label (a faded amber or navy fill made the label unreadable).
    val bg = if (!enabled) g.surface2 else if (amber) g.amber else g.accent
    val fg = if (!enabled) g.muted else if (amber) g.onAmber else g.onAccent
    Row(
        modifier.fillMaxWidth().heightIn(min = 54.dp).clip(RoundedCornerShape(27.dp))
            .background(bg)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) { Icon(icon, null, Modifier.size(20.dp), tint = fg); Spacer(Modifier.width(10.dp)) }
        Text(text, color = fg, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold)
    }
}

@Composable
fun StatTile(label: String, value: String, unit: String?, modifier: Modifier = Modifier) {
    val g = grappin
    Column(modifier.clip(RoundedCornerShape(16.dp)).background(g.card).padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, color = g.muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value, color = g.ink, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
            if (unit != null) Text(" $unit", color = g.muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}

fun listContentPadding(top: Dp = 0.dp, bottom: Dp) = PaddingValues(start = 20.dp, end = 20.dp, top = top, bottom = bottom)

/** The navigation bar's height at the bottom (0 with gesture navigation on some devices; 48dp or so with the three buttons). */
@Composable
fun navBarBottom(): Dp = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

/**
 * Content of a bottom sheet: it keeps clear of the keyboard, scrolls when it does not fit (small screen, big font) and its
 * last row ends above the navigation bar. ModalBottomSheet may already have consumed some of these insets, which is harmless.
 */
@Composable
fun Modifier.sheetBody(): Modifier = this.imePadding().verticalScroll(rememberScrollState()).navigationBarsPadding()

@Composable
fun ProvideBottomInset(inset: Dp, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalBottomBarInset provides inset, content = content)
}

/**
 * Artwork from a URL. The app loads it with Coil; previews and screenshot tests can install [LocalArtworkResolver] to draw
 * local images instead (it is null in the app).
 */
val LocalArtworkResolver = staticCompositionLocalOf<((Any?) -> androidx.compose.ui.graphics.painter.Painter?)?> { null }

@Composable
fun ArtImage(
    model: Any?, contentDescription: String?, modifier: Modifier = Modifier,
    contentScale: androidx.compose.ui.layout.ContentScale = androidx.compose.ui.layout.ContentScale.Fit,
    /** Drawn when [model] is null or cannot be loaded (an expired address): the picture made from the local file. */
    fallback: Any? = null,
    /** Called with the loaded picture (not for the artwork resolver of the previews). */
    onLoaded: ((android.graphics.drawable.Drawable) -> Unit)? = null,
) {
    var failed by remember(model) { mutableStateOf(false) }
    val shown = if (model != null && !failed) model else fallback
    val painter = LocalArtworkResolver.current?.invoke(shown)
    if (painter != null) androidx.compose.foundation.Image(painter, contentDescription, modifier, contentScale = contentScale)
    else if (shown != null) coil.compose.AsyncImage(
        shown, contentDescription, modifier, contentScale = contentScale,
        onError = { if (model != null && shown === model && fallback != null) failed = true },
        onSuccess = if (onLoaded != null) ({ st -> onLoaded(st.result.drawable) }) else null,
    )
}
