package app.vanguard.energy

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import app.vanguard.energy.resources.Res
import app.vanguard.energy.resources.dm_sans
import org.jetbrains.compose.resources.Font
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

/*
 * A light palette in the Material 3 Expressive manner, made for daylight. Each seat sits in its own tonal
 * container on a darker neutral table, so the seats are set apart by colour and a clear gap rather than
 * by outlines. The app's own chrome is neutral, with one red for the destructive New game confirmation.
 * There is no dark mode.
 */
private val Background = Color(0xffd9d7d0)      // surface dim: the table between the seats
private val Panel = Color(0xffffffff)           // on-primary: thumbs and marks on dark fills
private val Surface = Color(0xfff3f1ec)         // surface container: menu and Setup sheets
private val Raised = Color(0xffffffff)          // surface container lowest: list segments, buttons
private val Tonal = Color(0xffe6e3db)           // secondary container: quiet buttons, off switches
private val Track = Color(0xffe6e3db)
private val Outline = Color(0xff79766d)
private val Hairline = Color(0x14000000)
private val Ink = Color(0xff1c1b18)
private val InkSecondary = Color(0xff4a4842)
private val Muted = Color(0xff6c6a63)
private val Danger = Color(0xffc4243a)
private val Scrim = Color(0x6618181b)
/** One curve for every decorative transition; the timed hold stays linear. */
private val Ease = CubicBezierEasing(.22f, 1f, .36f, 1f)
/** Holding to charge +3 is quick; holding to reset to 0 takes longer, as it throws more away. */
private const val CHARGE_HOLD_MS = 600
private const val RESET_HOLD_MS = 1_000
/**
 * Each seat has a fixed colour. These are deeper shades of the first four [PLAYER_COLORS], dark enough
 * to read on white (about 4.5:1 or more), so seat names written in them stay legible. A colour saved by
 * an older version is kept in preferences but no longer shown, so two seats can never end up looking alike.
 */
private val SEAT_COLOR_NAMES = listOf("Lime", "Violet", "Coral", "Cyan")
private val SEAT_COLORS = listOf(Color(0xff477a00), Color(0xff7255f0), Color(0xffc8441c), Color(0xff007784))
private fun seatColor(id: Int) = SEAT_COLORS[id]
/** Each seat's tonal container: a pale tone of its colour that fills the seat's panel. */
private val SEAT_CONTAINERS = listOf(Color(0xffe4f2cb), Color(0xffebe5ff), Color(0xffffe4d9), Color(0xffd3eff2))

/** Material 3 Expressive motion: springs, a bouncy fast one for small parts and a calmer one for panels. */
private fun <T> fastSpatial() = spring<T>(dampingRatio = .6f, stiffness = 800f)
private fun <T> defaultSpatial() = spring<T>(dampingRatio = .8f, stiffness = 380f)
private fun <T> fastEffects() = spring<T>(dampingRatio = 1f, stiffness = 3800f)
/** Expressive list segments: grouped rows share a container, with large outer and small inner corners. */
private fun segment(index: Int, count: Int, outer: Dp = 24.dp, inner: Dp = 6.dp) = RoundedCornerShape(
    topStart = if (index == 0) outer else inner, topEnd = if (index == 0) outer else inner,
    bottomStart = if (index == count - 1) outer else inner, bottomEnd = if (index == count - 1) outer else inner)
/** Seats are named by where they sit, as seen with the phone upright (the way Setup reads). */
private fun seatName(id: Int, count: Int) =
    if (count == 2) (if (id == 0) "Top seat" else "Bottom seat")
    else listOf("Top left", "Top right", "Bottom left", "Bottom right")[id]
private typealias Feel = (HapticFeedbackType) -> Unit

/** DM Sans is variable: the UI uses its text cut, the counts its display cut (optical size 40). */
private class Type(val ui: FontFamily, val display: FontFamily)

@Composable
fun EnergyApp(session: TrackerSession) {
    val ui = FontFamily(
        Font(Res.font.dm_sans, FontWeight.Normal),
        Font(Res.font.dm_sans, FontWeight.Medium),
        Font(Res.font.dm_sans, FontWeight.SemiBold),
    )
    val display = FontFamily(Font(Res.font.dm_sans, FontWeight.Medium,
        variationSettings = FontVariation.Settings(FontVariation.weight(500), FontVariation.Setting("opsz", 40f))))
    val type = Type(ui, display)
    val typography = Typography().let { default ->
        default.copy(
            bodyLarge = default.bodyLarge.copy(fontFamily = ui),
            bodyMedium = default.bodyMedium.copy(fontFamily = ui, letterSpacing = 0.sp),
            labelLarge = default.labelLarge.copy(fontFamily = ui),
            titleLarge = default.titleLarge.copy(fontFamily = ui),
        )
    }
    MaterialTheme(colorScheme = lightColorScheme(primary = Ink, onPrimary = Panel, background = Background,
        surface = Surface, onSurface = Ink), typography = typography) {
      CompositionLocalProvider(LocalContentColor provides Ink, LocalTextStyle provides typography.bodyMedium) {
        val haptics = LocalHapticFeedback.current
        val feel: Feel = { if (session.board.preferences.haptics) haptics.performHapticFeedback(it) }
        BoxWithConstraints(Modifier.fillMaxSize().background(Background).windowInsetsPadding(WindowInsets.safeDrawing).padding(8.dp)) {
            val board = session.board
            val overlay = session.menuOpen || session.setupOpen
            val hidden = if (overlay) Modifier.clearAndSetSemantics {} else Modifier
            Column(Modifier.fillMaxSize().then(hidden), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                repeat(2) { row ->
                    Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        repeat(board.preferences.count / 2) { column ->
                            val id = row * (board.preferences.count / 2) + column
                            key(id) {
                                PlayerZone(board.player(id), board.rotated(id), session.limitBumps[id], !overlay, session, type, feel,
                                    Modifier.weight(1f).fillMaxHeight())
                            }
                        }
                    }
                }
            }
            Menu(session)
            Hub(session.menuOpen, Modifier.align(Alignment.Center).then(if (session.setupOpen) Modifier.clearAndSetSemantics {} else Modifier)) {
                session.showMenu(!session.menuOpen)
            }
            SetupSheet(session, maxHeight, feel)
            session.saveWarning?.let { warning ->
                Row(Modifier.align(Alignment.TopCenter).padding(12.dp).widthIn(max = 420.dp).clip(RoundedCornerShape(14.dp))
                    .background(Raised).border(1.dp, Hairline, RoundedCornerShape(14.dp)).padding(horizontal = 14.dp, vertical = 12.dp)
                    .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(warning, color = Ink, fontSize = 13.sp)
                }
            }
        }
      }
    }
}

@Composable
private fun PlayerZone(player: Player, rotated: Boolean, bumps: Int,
    interactive: Boolean, session: TrackerSession, type: Type, feel: Feel, modifier: Modifier) {
    val id = player.preference.id
    val name = player.preference.label
    val color = seatColor(id)
    val shape = RoundedCornerShape(32.dp)
    // Holding the lower half resets; holding the upper half charges +3. Both fill over the hold time.
    var holding by remember { mutableStateOf(false) }
    val holdProgress by animateFloatAsState(if (holding) 1f else 0f,
        if (holding) tween(RESET_HOLD_MS, easing = LinearEasing) else snap(), label = "hold")
    var charging by remember { mutableStateOf(false) }
    val chargeProgress by animateFloatAsState(if (charging) 1f else 0f,
        if (charging) tween(CHARGE_HOLD_MS, easing = LinearEasing) else snap(), label = "charge")

    // A running total of recent changes ("+5"), or why a tap did nothing ("Max 10").
    var previous by remember { mutableIntStateOf(player.energy) }
    var deltaSum by remember { mutableIntStateOf(0) }
    var deltaText by remember { mutableStateOf<String?>(null) }
    var deltaShown by remember { mutableIntStateOf(0) }
    var limitNotice by remember { mutableStateOf(false) }
    LaunchedEffect(player.energy) {
        val change = player.energy - previous
        previous = player.energy
        if (change != 0) {
            limitNotice = false
            deltaSum += change
            deltaText = when {
                deltaSum > 0 -> "+$deltaSum"
                deltaSum < 0 -> "−${abs(deltaSum)}"
                else -> null // A change and its undo cancel out.
            }
            deltaShown++
        }
    }
    val shake = remember { Animatable(0f) }
    var seenBumps by remember { mutableIntStateOf(bumps) }
    LaunchedEffect(bumps) {
        if (bumps == seenBumps) return@LaunchedEffect
        seenBumps = bumps
        deltaSum = 0
        deltaText = null
        limitNotice = true
        deltaShown++
        shake.snapTo(0f)
        // One short nudge, not a wobble; the haptic reject carries the rest.
        shake.animateTo(0f, keyframes { durationMillis = 150; 4f at 50 using Ease })
    }
    LaunchedEffect(deltaShown) {
        if (deltaShown == 0) return@LaunchedEffect
        delay(1_600)
        deltaText = null
        deltaSum = 0
        limitNotice = false
    }

    // Each seat fills its own tonal container, so neighbouring seats read apart even from the far side.
    BoxWithConstraints(modifier.clip(shape).background(SEAT_CONTAINERS[id])
        .testTag("player-$id")) {
        val zoneWidth = maxWidth
        val zoneHeight = maxHeight
        val density = LocalDensity.current
        fun Dp.sp() = with(density) { toSp() }
        // A quick tap also starts the hold timer, so feedback waits until it is clearly a hold.
        val drain = ((holdProgress - .15f) / .85f).coerceIn(0f, 1f)
        val charge = ((chargeProgress - .15f) / .85f).coerceIn(0f, 1f)
        // Cells fill and empty smoothly; the hold drains them directly, without lag.
        val shown by animateFloatAsState(minOf(player.energy, 10).toFloat(), tween(320, easing = Ease), label = "cells")
        val light = shown / 10f * (1f - drain)
        Box(Modifier.fillMaxSize().graphicsLayer { rotationZ = if (rotated) 180f else 0f }.drawBehind {
            // Seat light: a soft wash of the seat colour rising from the player's own edge, brighter
            // as energy builds, so the state of the whole table reads from the corner of an eye.
            val strength = .04f + .16f * light
            drawRect(Brush.radialGradient(listOf(color.copy(alpha = strength), color.copy(alpha = strength * .35f), Color.Transparent),
                Offset(size.width / 2, size.height * 1.08f), size.maxDimension * .95f))
        }) {
            Column(Modifier.fillMaxSize()) {
                EnergyHalf("Add 1 energy to $name", "Charge +3", CHARGE_HOLD_MS, true, player.energy < player.limit, interactive, color,
                    session.gestureEpoch, {
                        if (session.adjust(id, 1)) feel(HapticFeedbackType.SegmentTick) else feel(HapticFeedbackType.Reject)
                    }, { if (session.adjust(id, 3)) feel(HapticFeedbackType.Confirm) else feel(HapticFeedbackType.Reject) },
                    { charging = it }, Modifier.weight(1f).fillMaxWidth().testTag("add-$id"))
                EnergyHalf("Remove 1 energy from $name", "Reset energy to zero", RESET_HOLD_MS, false, player.energy > 0, interactive, color,
                    session.gestureEpoch, { if (session.adjust(id, -1)) feel(HapticFeedbackType.SegmentTick) },
                    { if (session.reset(id)) feel(HapticFeedbackType.LongPress) }, { holding = it },
                    Modifier.weight(1f).fillMaxWidth().testTag("remove-$id"))
            }

            // The readout: a notice line, the count, and ten cells, centred in the panel.
            val inset = 20.dp
            val numberDp = min(zoneHeight * .38f, zoneWidth * .6f).coerceAtLeast(24.dp)
            val noticeDp = (numberDp * .17f).coerceIn(14.dp, 24.dp)
            val full = player.limit == 10 && player.energy == 10
            val notice = when {
                drain > .1f -> "Reset"
                charge > .1f -> "+3"
                limitNotice -> "Max ${player.limit}"
                deltaText != null -> deltaText
                full -> "Max 10"
                else -> null
            }
            Column(Modifier.align(Alignment.TopCenter).padding(top = inset).fillMaxWidth()
                .height((zoneHeight - inset * 2).coerceAtLeast(1.dp))
                .offset { IntOffset(shake.value.dp.roundToPx(), 0) },
                verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                val noticeColor = when {
                    drain > .1f -> Ink
                    charge > .1f -> color
                    limitNotice || (deltaText == null && full) -> color
                    else -> InkSecondary
                }
                Box(Modifier.height(noticeDp * 1.4f).fillMaxWidth().clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
                    // The notice fades through, rising slightly as it arrives; a running total just updates.
                    AnimatedContent(notice?.let { it to noticeColor }, transitionSpec = {
                        val replace = initialState != null && targetState != null
                        val change = if (replace) EnterTransition.None togetherWith ExitTransition.None
                        else (fadeIn(tween(180)) + slideInVertically(tween(260, easing = Ease)) { it / 3 }) togetherWith
                            fadeOut(tween(160))
                        // Never clipped: a wider notice ("+10" to "Max 10") must not be cut while it settles.
                        change using SizeTransform(clip = false)
                    }, contentAlignment = Alignment.Center, label = "notice") { shownNotice ->
                        if (shownNotice != null) BasicText(shownNotice.first,
                            style = TextStyle(fontFamily = type.ui, fontWeight = FontWeight.Medium,
                                fontSize = noticeDp.sp(), letterSpacing = 0.sp, color = shownNotice.second), maxLines = 1)
                    }
                }
                Spacer(Modifier.height(numberDp * .06f))
                // Laid out at the digits' visible height so the notice and the cells sit evenly around them;
                // only the font's empty line spacing overflows. Width alone decides how far long counts shrink.
                val numberSize = numberDp.sp()
                val countColor by animateColorAsState(if (player.energy == 0) InkSecondary else Ink, tween(240), label = "count colour")
                Box(Modifier.widthIn(max = zoneWidth * .82f).height(numberDp * .72f).testTag("energy-$id")
                    .clearAndSetSemantics { contentDescription = "$name: ${player.energy} energy"; liveRegion = LiveRegionMode.Polite }
                    .graphicsLayer {
                        // Alpha is applied per draw, not through an offscreen layer the size of this box,
                        // which would cut off the parts of the digits that overflow it.
                        compositingStrategy = CompositingStrategy.ModulateAlpha
                        alpha = 1f - drain * .6f; val s = 1f - drain * .04f; scaleX = s; scaleY = s
                    },
                    contentAlignment = Alignment.Center) {
                    // The count rolls: up when it rises, down when it falls, so a glance also says which way it went.
                    AnimatedContent(player.energy, Modifier.wrapContentHeight(unbounded = true).offset(y = numberDp * .015f),
                        transitionSpec = {
                            val up = targetState > initialState
                            val motion = tween<IntOffset>(300, easing = Ease)
                            (slideInVertically(motion) { if (up) it / 3 else -it / 3 } + fadeIn(tween(220))) togetherWith
                                (slideOutVertically(motion) { if (up) -it / 3 else it / 3 } + fadeOut(tween(140))) using
                                SizeTransform(clip = false)
                        }, contentAlignment = Alignment.Center, label = "count") { value ->
                        BasicText(value.toString(),
                            style = TextStyle(fontFamily = type.display, fontWeight = FontWeight.Medium, fontSize = numberSize,
                                letterSpacing = (-0.03).em, textAlign = TextAlign.Center), color = { countColor }, maxLines = 1,
                            autoSize = TextAutoSize.StepBased(minFontSize = 1.sp, maxFontSize = numberSize, stepSize = .5.sp))
                    }
                }
                Spacer(Modifier.height(numberDp * .2f))
                // The cells always sit under the count in this seat's own orientation, so they also tell
                // a 6 from a 9 when the zone is seen upside down from across the table.
                val cellsWidth = min(zoneWidth * .7f, 220.dp)
                val cellsHeight = (numberDp * .055f).coerceIn(4.dp, 7.dp)
                Canvas(Modifier.size(cellsWidth, cellsHeight).clearAndSetSemantics {}) {
                    // While +3 charges, the cells it will light fill in ahead of the count, faintly.
                    val target = minOf(player.energy + 3, player.limit, 10).toFloat()
                    drawCells(shown * (1f - drain), color, shown + (target - shown).coerceAtLeast(0f) * charge)
                }
            }

        }
    }
}

/**
 * Ten flat cells, one per point, with a wider break after five so a count reads without counting.
 * Holding to reset drains the lit cells from the end, and holding to charge fills [preview] ahead of
 * them, so the bar itself is the progress indicator.
 */
private fun DrawScope.drawCells(lit: Float, color: Color, preview: Float = lit) {
    val gap = 3.dp.toPx()
    val groupGap = 10.dp.toPx()
    val cell = (size.width - gap * 8 - groupGap) / 10
    val radius = CornerRadius(size.height / 2)
    val off = Color(0x1f000000)
    // Above 10 the bar simply stays full; the number carries the rest. Between whole values (while
    // animating or draining) the edge cell fills partially, so the bar moves rather than blinks.
    for (i in 0 until 10) {
        val x = i * (cell + gap) + if (i >= 5) groupGap - gap else 0f
        drawRoundRect(off, Offset(x, 0f), Size(cell, size.height), radius)
        val ahead = (preview - i).coerceIn(0f, 1f)
        if (ahead > 0f) drawRoundRect(color, Offset(x, 0f), Size(maxOf(cell * ahead, size.height), size.height), radius,
            alpha = .4f * minOf(1f, ahead * 2f))
        val fill = (lit - i).coerceIn(0f, 1f)
        if (fill > 0f) drawRoundRect(color, Offset(x, 0f), Size(maxOf(cell * fill, size.height), size.height), radius,
            alpha = minOf(1f, fill * 2f))
    }
}

@Composable
private fun EnergyHalf(description: String, holdDescription: String, holdMs: Int, up: Boolean, enabled: Boolean, interactive: Boolean,
    color: Color, epoch: Int, onTap: () -> Unit, onHold: () -> Unit, onHolding: (Boolean) -> Unit, modifier: Modifier) {
    val latestTap by rememberUpdatedState(onTap)
    val latestHold by rememberUpdatedState(onHold)
    val latestHolding by rememberUpdatedState(onHolding)
    // Adding stays live at the limit so the tap can explain itself; removing at zero does nothing.
    val active = interactive && (enabled || up)
    val slop = with(LocalDensity.current) { 14.dp.toPx() }
    val keyGesture = remember { EnergyGesture(0f) }
    val scope = rememberCoroutineScope()
    var pressedKey by remember { mutableStateOf<Key?>(null) }
    var keyTimer by remember { mutableStateOf<Job?>(null) }
    val flash = remember { Animatable(0f) }
    var flashAt by remember { mutableStateOf<Offset?>(null) }
    /** [at] is where the finger landed; keyboard and accessibility taps spread from the middle. */
    fun tap(at: Offset? = null) {
        latestTap()
        flashAt = at
        scope.launch { flash.snapTo(0f); flash.animateTo(1f, tween(1_100, easing = LinearOutSlowInEasing)) }
    }
    fun cancelKeyGesture() {
        keyTimer?.cancel()
        keyTimer = null
        keyGesture.cancel()
        pressedKey = null
        latestHolding(false)
    }
    DisposableEffect(active, epoch) { onDispose { cancelKeyGesture() } }
    Box(modifier.drawBehind {
        // Each tap sends a soft pulse of the seat colour out from the finger, slow enough to read as a
        // ripple rather than a flash. It is not clipped to this half, so it spreads across the zone.
        val p = flash.value
        if (p > 0f && p < 1f) {
            val origin = flashAt ?: center
            val radius = size.maxDimension * (.25f + .95f * p)
            drawCircle(Brush.radialGradient(listOf(color.copy(alpha = .2f * (1f - p)), Color.Transparent), origin, radius),
                radius, origin)
        }
    }.semantics {
        role = Role.Button
        contentDescription = description
        if (!enabled) disabled()
        onClick { if (enabled) latestTap(); enabled }
        onLongClick(holdDescription) { if (enabled) latestHold(); enabled }
    }.onKeyEvent { event ->
        if (!active || (event.key != Key.Enter && event.key != Key.Spacebar)) false
        else when (event.type) {
            KeyEventType.KeyDown -> {
                // Native key-repeat events must not start additional timers.
                if (pressedKey == null) {
                    pressedKey = event.key
                    keyGesture.start(0f, 0f)
                    if (enabled) {
                        latestHolding(true)
                        keyTimer = scope.launch { delay(holdMs.toLong()); latestHolding(false); if (keyGesture.hold()) latestHold() }
                    }
                }
                true
            }
            KeyEventType.KeyUp -> {
                if (pressedKey == event.key) {
                    keyTimer?.cancel()
                    latestHolding(false)
                    if (keyGesture.release()) tap()
                    pressedKey = null
                    keyTimer = null
                }
                true
            }
            else -> false
        }
    }.onFocusChanged { if (!it.isFocused) cancelKeyGesture() }.focusable(enabled && interactive).pointerInput(active, epoch, slop) {
        if (!active) return@pointerInput
        coroutineScope {
            val gesture = EnergyGesture(slop)
            var pointer: PointerId? = null
            var timer: Job? = null
            var downAt = Offset.Zero
            fun stopTimer() { timer?.cancel(); timer = null; latestHolding(false) }
            try {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        if (pointer == null) {
                            val down = event.changes.firstOrNull { it.changedToDown() && it.position.x in 0f..size.width.toFloat() && it.position.y in 0f..size.height.toFloat() }
                                ?: continue
                            pointer = down.id
                            downAt = down.position
                            gesture.start(down.position.x, down.position.y)
                            down.consume()
                            if (enabled) {
                                latestHolding(true)
                                timer = launch { delay(holdMs.toLong()); latestHolding(false); if (gesture.hold()) latestHold() }
                            }
                        } else {
                            val change = event.changes.firstOrNull { it.id == pointer } ?: continue
                            gesture.move(change.position.x, change.position.y,
                                !change.isConsumed && change.position.x in 0f..size.width.toFloat() && change.position.y in 0f..size.height.toFloat())
                            if (!gesture.canHold) stopTimer()
                            change.consume()
                            if (!change.pressed) {
                                stopTimer()
                                if (gesture.release()) tap(downAt)
                                pointer = null
                            }
                        }
                    }
                }
            } finally { timer?.cancel(); latestHolding(false); gesture.cancel() }
        }
    })
}

/** The hub is drawn as a thin notch; its touch area is taller, so it stays an easy 48dp target. */
private val HUB_WIDTH = 68.dp
private val HUB_HEIGHT = 32.dp
private val HUB_TOUCH_HEIGHT = 48.dp

@Composable
private fun Hub(open: Boolean, modifier: Modifier, onClick: () -> Unit) {
    // A small pill button sitting in the gap between the seats. Pressed, it squeezes and its corners
    // tighten (the Expressive shape morph); open, it fills dark behind the close mark. The touch area
    // extends above and below the pill.
    val t by animateFloatAsState(if (open) 1f else 0f, fastSpatial(), label = "hub")
    val press = remember { MutableInteractionSource() }
    val pressed by press.collectIsPressedAsState()
    val squeeze by animateFloatAsState(if (pressed) .92f else 1f, fastSpatial(), label = "hub press")
    val corner by animateIntAsState(if (pressed || open) 34 else 50, fastSpatial(), label = "hub shape")
    Box(modifier.size(HUB_WIDTH, HUB_TOUCH_HEIGHT).testTag("menu")
        .clickable(press, null, role = Role.Button, onClickLabel = if (open) "Close menu" else "Open menu", onClick = onClick)
        .semantics { contentDescription = if (open) "Close menu" else "Open menu" }, contentAlignment = Alignment.Center) {
    val lift by animateFloatAsState(if (pressed) 1f else 0f, tween(120), label = "hub lift")
    Box(Modifier.size(HUB_WIDTH, HUB_HEIGHT).graphicsLayer { scaleX = squeeze; scaleY = squeeze }.clip(RoundedCornerShape(corner))
        .background(lerp(lerp(Raised, Tonal, lift), Ink, t.coerceIn(0f, 1f))),
        contentAlignment = Alignment.Center) {
        // The three dots turn into a close mark: the hub is chrome, so it never borrows a seat colour.
        Canvas(Modifier.size(16.dp).graphicsLayer { rotationZ = 90f * t }) {
            val s = size.width / 20f
            val shown = t.coerceIn(0f, 1f)
            if (shown < 1f) for (x in listOf(4f, 10f, 16f))
                drawCircle(lerp(InkSecondary, Ink, lift), 1.5f * s, Offset(x * s, 10f * s), alpha = 1f - shown)
            if (shown > 0f) {
                val e = 5f * s + (1f - shown) * 3f * s
                drawLine(Panel, Offset(e, e), Offset(size.width - e, size.height - e), 1.6f * s, StrokeCap.Round, alpha = shown)
                drawLine(Panel, Offset(size.width - e, e), Offset(e, size.height - e), 1.6f * s, StrokeCap.Round, alpha = shown)
            }
        }
    }
    }
}

/** Shared actions as one short list below the hub. Undo keeps the menu open so several steps can be undone. */
@Composable
private fun BoxScope.Menu(session: TrackerSession) {
    val open = session.menuOpen
    AnimatedVisibility(open, Modifier.matchParentSize(), enter = fadeIn(tween(180)), exit = fadeOut(tween(160))) {
    Box(Modifier.fillMaxSize()) {
    var confirming by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(28.dp)
    // While closing, the scrim stops taking touches so the table is live again at once.
    Box(Modifier.fillMaxSize().background(Scrim).then(if (open) Modifier
        .clickable(interactionSource = null, indication = null, onClickLabel = "Close menu") { session.showMenu(false) } else Modifier))
    Column(Modifier.align(Alignment.Center).fillMaxHeight().widthIn(max = 340.dp).fillMaxWidth(.86f)) {
        Spacer(Modifier.weight(1f))
        Spacer(Modifier.height(HUB_HEIGHT))
        Box(Modifier.weight(1f).fillMaxWidth().padding(top = 12.dp), contentAlignment = Alignment.TopCenter) {
            // The card grows out of the hub above it.
            Column(Modifier.animateEnterExit(
                    enter = scaleIn(defaultSpatial(), .9f, TransformOrigin(.5f, -.1f)) +
                        slideInVertically(defaultSpatial()) { -it / 10 },
                    exit = scaleOut(tween(160), .96f, TransformOrigin(.5f, -.1f)))
                .fillMaxWidth().clip(shape).background(Surface)
                .animateContentSize(defaultSpatial())
                .verticalScroll(rememberScrollState())) {
                if (confirming) {
                    Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Start a new game?", fontWeight = FontWeight.SemiBold, fontSize = 22.sp, letterSpacing = (-0.01).em,
                            modifier = Modifier.semantics { heading() })
                        Text("Everyone goes back to 0. Undo can bring the counts back.", color = InkSecondary,
                            fontSize = 14.sp, lineHeight = 20.sp)
                        Spacer(Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            PillButton("Cancel", Tonal, Ink, Modifier.weight(1f)) { confirming = false }
                            PillButton("New game", Danger, Color.White, Modifier.weight(1f).testTag("confirm-new")) { session.newGame() }
                        }
                    }
                } else {
                    val last = session.history.lastOrNull()
                    // Plain words, no icons: three actions need no pictures to be told apart. The rows are
                    // segments of one group, set apart by small gaps rather than divider lines.
                    Column(Modifier.padding(6.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        MenuRow("Undo", last?.label ?: "Nothing to undo", last != null, "menu-undo", segment(0, 3, 22.dp),
                            last?.seat?.let { SEAT_COLOR_NAMES[it] to seatColor(it) },
                            last?.let { "Undo ${it.description}" }) { session.undo() }
                        MenuRow("New game", null, true, "menu-new", segment(1, 3, 22.dp)) { confirming = true }
                        MenuRow("Setup", null, true, "setup", segment(2, 3, 22.dp)) { session.showSetup(true) }
                    }
                }
            }
        }
    }
    }
    }
}

@Composable
private fun MenuRow(title: String, detail: String?, enabled: Boolean, tag: String, shape: Shape,
    seat: Pair<String, Color>? = null, description: String? = null, onClick: () -> Unit) {
    // Title over detail, so large text grows the row downwards instead of squeezing the title.
    Column(Modifier.fillMaxWidth().heightIn(min = 60.dp).clip(shape).background(Raised).testTag(tag)
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        .then(if (description != null) Modifier.semantics { contentDescription = description } else Modifier)
        .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically)) {
        Text(title, fontSize = 16.sp, fontWeight = FontWeight.Medium, color = if (enabled) Ink else Muted)
        if (detail != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            // The seat is named by its colour, written in that colour, so colour is never the only signal.
            if (seat != null) Text(seat.first, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = seat.second)
            Text(detail, fontSize = 13.sp, color = if (enabled) InkSecondary else Muted)
        }
    }
}

@Composable
private fun PillButton(label: String, container: Color, content: Color, modifier: Modifier = Modifier, onClick: () -> Unit) {
    // Expressive buttons change shape when pressed: the pill's corners tighten, then spring back.
    val press = remember { MutableInteractionSource() }
    val pressed by press.collectIsPressedAsState()
    val corner by animateIntAsState(if (pressed) 22 else 50, fastSpatial(), label = "button shape")
    Box(modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(corner)).background(container)
        .clickable(press, LocalIndication.current, role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center) {
        Text(label, color = content, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
    }
}

@Composable
private fun BoxScope.SetupSheet(session: TrackerSession, availableHeight: Dp, feel: Feel) {
    val open = session.setupOpen
    AnimatedVisibility(open, Modifier.matchParentSize(), enter = fadeIn(tween(220)), exit = fadeOut(tween(200, 60))) {
    Box(Modifier.fillMaxSize()) {
    val shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    Box(Modifier.fillMaxSize().background(Scrim).then(if (open) Modifier
        .clickable(interactionSource = null, indication = null, onClickLabel = "Close setup") { session.showSetup(false) } else Modifier))
    // The sheet rises from the bottom edge and settles without bouncing.
    Column(Modifier.align(Alignment.BottomCenter).animateEnterExit(
            enter = slideInVertically(spring(dampingRatio = .9f, stiffness = 380f)) { it },
            exit = slideOutVertically(tween(240, easing = FastOutLinearInEasing)) { it })
        .widthIn(max = 480.dp).fillMaxWidth()
        .heightIn(max = (availableHeight * .92f).coerceAtLeast(160.dp)).clip(shape).background(Surface)
        .semantics { paneTitle = "Setup" }) {
        // No close button or drag handle: Done, a tap outside and Back all close it.
        Text("Setup", Modifier.padding(start = 24.dp, end = 24.dp, top = 28.dp, bottom = 12.dp).semantics { heading() },
            fontSize = 32.sp, fontWeight = FontWeight.SemiBold, color = Ink, letterSpacing = (-0.02).em)
        Box(Modifier.weight(1f, fill = false)) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp)) {
            Section("Players") {
                // An Expressive connected button group: the chosen option fills and rounds fully, the
                // other keeps its inner corners tight against it.
                Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    listOf(2, 4).forEachIndexed { index, count ->
                        val selected = session.board.preferences.count == count
                        val inner by animateDpAsState(if (selected) 28.dp else 8.dp, fastSpatial(), label = "group shape")
                        val fill by animateColorAsState(if (selected) Ink else Raised, fastEffects(), label = "group fill")
                        val label by animateColorAsState(if (selected) Panel else Ink, fastEffects(), label = "group label")
                        val shape = if (index == 0) RoundedCornerShape(28.dp, inner, inner, 28.dp) else RoundedCornerShape(inner, 28.dp, 28.dp, inner)
                        Box(Modifier.weight(1f).heightIn(min = 56.dp).clip(shape).background(fill)
                            .testTag("count-$count")
                            .selectable(selected, role = Role.RadioButton) { session.setCount(count) }, contentAlignment = Alignment.Center) {
                            Text("$count players", fontWeight = FontWeight.Medium, fontSize = 15.sp, color = label)
                        }
                    }
                }
            }
            Section("Seats", "Energy above 10 is for decks that can hold extra energy. Counts stop at 9,999.") {
                repeat(session.board.preferences.count) { id -> PlayerSettings(session, id) }
            }
            Section("Table") {
                SwitchRow("Vibrate on taps", "A light tick for each change, a firmer one at the limit.",
                    session.board.preferences.haptics, true, "haptics", segment(0, 1)) {
                    session.setHaptics(it)
                    if (it) feel(HapticFeedbackType.ToggleOn)
                }
            }
        }
        // Fades the cut-off row so the list reads as scrollable.
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(24.dp)
            .background(Brush.verticalGradient(listOf(Surface.copy(alpha = 0f), Surface))))
        }
        Box(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp)) {
            PillButton("Done", Ink, Panel, Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("done")) { session.showSetup(false) }
        }
    }
    }
    }
}

@Composable
private fun Section(title: String, footnote: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(title, Modifier.padding(horizontal = 16.dp).semantics { heading() }, fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold, color = InkSecondary)
        content()
        if (footnote != null) Text(footnote, Modifier.padding(horizontal = 16.dp), fontSize = 13.sp, color = Muted, lineHeight = 18.sp)
    }
}

@Composable
private fun PlayerSettings(session: TrackerSession, id: Int) {
    val player = session.board.player(id)
    val color = seatColor(id)
    val seat = seatName(id, session.board.preferences.count)
    // Two segments of one group: the seat, shown in its own tonal colour, then its setting.
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(Modifier.fillMaxWidth().clip(segment(0, 2)).background(SEAT_CONTAINERS[id]).heightIn(min = 56.dp)
            .padding(horizontal = 20.dp, vertical = 12.dp).semantics(mergeDescendants = true) { heading() },
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(seat, Modifier.weight(1f), fontSize = 16.sp, fontWeight = FontWeight.Medium, color = Ink)
            Text(SEAT_COLOR_NAMES[id], fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = color)
        }
        SwitchRow("Allow energy above 10",
            if (player.energy > 10) "Lower energy to 10 before switching off." else null,
            player.preference.allowAbove10, player.energy <= 10, "limit-$id", segment(1, 2),
            "Allow energy above 10 for $seat") { session.setLimit(id, it) }
    }
}

@Composable
private fun SwitchRow(title: String, detail: String?, checked: Boolean, enabled: Boolean, tag: String, shape: Shape,
    description: String = title, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clip(shape).background(Raised).testTag(tag).toggleable(checked, enabled = enabled, role = Role.Switch,
            onValueChange = onChange)
        .semantics { contentDescription = description }.heightIn(min = 64.dp).padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, fontSize = 16.sp, color = if (enabled) Ink else InkSecondary)
            if (detail != null) Text(detail, fontSize = 13.sp, color = Muted, lineHeight = 18.sp)
        }
        Toggle(checked, enabled)
    }
}

/**
 * A Material 3 switch: off, an outlined track with a small outlined thumb; on, a filled track with a
 * larger white thumb. The thumb travels and grows on a bouncy spring.
 */
@Composable
private fun Toggle(checked: Boolean, enabled: Boolean) {
    val t by animateFloatAsState(if (checked) 1f else 0f, fastSpatial(), label = "toggle")
    Canvas(Modifier.size(52.dp, 32.dp).graphicsLayer { alpha = if (enabled) 1f else .38f }) {
        val r = size.height / 2
        val on = t.coerceIn(0f, 1f)
        drawRoundRect(lerp(Track, Ink, on), cornerRadius = CornerRadius(r))
        if (on < 1f) drawRoundRect(Outline, cornerRadius = CornerRadius(r), alpha = 1f - on,
            style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
        val thumb = (8.dp + 4.dp * t).toPx()
        val x = r + (size.width - 2 * r) * t
        drawCircle(lerp(Outline, Panel, on), thumb, Offset(x, r))
    }
}
