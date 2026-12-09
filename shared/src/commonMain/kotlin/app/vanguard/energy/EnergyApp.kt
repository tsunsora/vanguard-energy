package app.vanguard.energy

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.selectable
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
 * One neutral dark palette. Seat colours are the only hues on the table; the app's own chrome is
 * greyscale, with a single red reserved for the destructive New game confirmation.
 */
private val Background = Color(0xff08090a)
private val Panel = Color(0xff111214)
private val Surface = Color(0xff141518)
private val Raised = Color(0xff1c1d21)
private val Track = Color(0xff2a2c31)
private val Hairline = Color(0x12ffffff)
private val Divider = Color(0x0fffffff)
private val Ink = Color(0xfff4f4f5)
private val InkSecondary = Color(0xffa1a1aa)
private val Muted = Color(0xff71717a)
private val Danger = Color(0xffe5484d)
private val Scrim = Color(0xd9000000)
/** One curve for every decorative transition; the timed hold stays linear. */
private val Ease = CubicBezierEasing(.22f, 1f, .36f, 1f)
/** Holding to charge +3 is quick; holding to reset to 0 takes longer, as it throws more away. */
private const val CHARGE_HOLD_MS = 600
private const val RESET_HOLD_MS = 1_000
/**
 * Each seat has a fixed colour, the first four in [PLAYER_COLORS]. A colour saved by an older version is
 * kept in preferences but no longer shown, so two seats can never end up looking alike.
 */
private val SEAT_COLOR_NAMES = listOf("Lime", "Violet", "Coral", "Cyan")
private fun seatColor(id: Int) = Color(0xff000000 or PLAYER_COLORS[id].removePrefix("#").toLong(16))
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
    MaterialTheme(colorScheme = darkColorScheme(primary = Ink, onPrimary = Background, background = Background,
        surface = Surface, onSurface = Ink), typography = typography) {
      CompositionLocalProvider(LocalContentColor provides Ink, LocalTextStyle provides typography.bodyMedium) {
        val haptics = LocalHapticFeedback.current
        val feel: Feel = { if (session.board.preferences.haptics) haptics.performHapticFeedback(it) }
        BoxWithConstraints(Modifier.fillMaxSize().background(Background).windowInsetsPadding(WindowInsets.safeDrawing).padding(6.dp)) {
            val board = session.board
            val overlay = session.menuOpen || session.setupOpen
            val hidden = if (overlay) Modifier.clearAndSetSemantics {} else Modifier
            Column(Modifier.fillMaxSize().then(hidden), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                repeat(2) { row ->
                    Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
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
            if (!overlay) QuickUndo(session, Modifier.align(Alignment.Center))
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
    val shape = RoundedCornerShape(24.dp)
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

    // The panel carries a trace of the seat colour, so seats read apart even from the far side.
    BoxWithConstraints(modifier.clip(shape).background(lerp(Panel, color, .035f))
        .border(1.dp, Hairline, shape)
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
            val strength = .035f + .15f * light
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
    val off = Color(0x17ffffff)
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

/**
 * Swallows touches in a margin of [inset] around the content, so the energy half underneath never sees
 * a near miss. Touches on the content itself are left alone: consuming them would cancel its own tap.
 */
private fun Modifier.consumeTouchesOutside(inset: Dp) = pointerInput(inset) {
    val edge = inset.toPx()
    awaitPointerEventScope {
        while (true) awaitPointerEvent().changes.forEach {
            val p = it.position
            val inside = p.x in edge..(size.width - edge) && p.y in edge..(size.height - edge)
            if (!inside) it.consume()
        }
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
    val flash = remember { Animatable(0f) }
    var pressedKey by remember { mutableStateOf<Key?>(null) }
    var keyTimer by remember { mutableStateOf<Job?>(null) }
    var flashAt by remember { mutableStateOf<Offset?>(null) }
    /** [at] is where the finger landed; keyboard and accessibility taps spread from the middle. */
    fun tap(at: Offset? = null) {
        latestTap()
        flashAt = at
        scope.launch { flash.snapTo(0f); flash.animateTo(1f, tween(520, easing = Ease)) }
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
        // Each tap sends a soft pulse of the seat colour out from the finger. It is not clipped to this
        // half, so it spreads across the zone the way a touch on a surface would.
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
private val HUB_WIDTH = 64.dp
private val HUB_HEIGHT = 28.dp
private val HUB_TOUCH_HEIGHT = 48.dp

@Composable
private fun Hub(open: Boolean, modifier: Modifier, onClick: () -> Unit) {
    // Not a button laid on the table but the gap itself, widening into a notch that holds the dots:
    // it is the table colour, with no fill or outline of its own. Pressed it lifts slightly; open, it
    // fills white behind the close mark. The touch area extends above and below the notch.
    val t by animateFloatAsState(if (open) 1f else 0f, spring(dampingRatio = .72f, stiffness = 520f), label = "hub")
    val press = remember { MutableInteractionSource() }
    val pressed by press.collectIsPressedAsState()
    val squeeze by animateFloatAsState(if (pressed) .92f else 1f, spring(dampingRatio = .5f, stiffness = 600f), label = "hub press")
    Box(modifier.size(HUB_WIDTH, HUB_TOUCH_HEIGHT).testTag("menu")
        .clickable(press, null, role = Role.Button, onClickLabel = if (open) "Close menu" else "Open menu", onClick = onClick)
        .semantics { contentDescription = if (open) "Close menu" else "Open menu" }, contentAlignment = Alignment.Center) {
    val lift by animateFloatAsState(if (pressed) 1f else 0f, tween(120), label = "hub lift")
    Box(Modifier.size(HUB_WIDTH, HUB_HEIGHT).graphicsLayer { scaleX = squeeze; scaleY = squeeze }.clip(CircleShape)
        .background(lerp(lerp(Background, Raised, lift), Ink, t.coerceIn(0f, 1f))),
        contentAlignment = Alignment.Center) {
        // The three dots turn into a close mark: the hub is chrome, so it never borrows a seat colour.
        Canvas(Modifier.size(16.dp).graphicsLayer { rotationZ = 90f * t }) {
            val s = size.width / 20f
            val shown = t.coerceIn(0f, 1f)
            if (shown < 1f) for (x in listOf(4f, 10f, 16f))
                drawCircle(lerp(InkSecondary, Ink, lift), 1.5f * s, Offset(x * s, 10f * s), alpha = 1f - shown)
            if (shown > 0f) {
                val e = 5f * s + (1f - shown) * 3f * s
                drawLine(Background, Offset(e, e), Offset(size.width - e, size.height - e), 1.6f * s, StrokeCap.Round, alpha = shown)
                drawLine(Background, Offset(size.width - e, e), Offset(e, size.height - e), 1.6f * s, StrokeCap.Round, alpha = shown)
            }
        }
    }
    }
}

/**
 * For a few seconds after a reset or New game, an Undo chip sits beside the hub, so a mistaken hold
 * is one tap from recovery. It names the seat by its shape and colour; any later change dismisses it.
 */
@Composable
private fun QuickUndo(session: TrackerSession, modifier: Modifier) {
    val history = session.history
    var shown by remember { mutableStateOf<UndoStep?>(null) }
    var seenSize by remember { mutableIntStateOf(history.size) }
    LaunchedEffect(history) {
        val last = history.lastOrNull()
        val added = history.size > seenSize || (history.size == 50 && last != shown)
        seenSize = history.size
        if (last != null && last.reset && added) {
            shown = last
            delay(5_000)
        }
        shown = null
    }
    val step = shown ?: return
    // It arrives with a small spring; it leaves at once, so a stale chip is never tapped by mistake.
    val appear = remember(step) { Animatable(0f) }
    LaunchedEffect(step) { appear.animateTo(1f, spring(dampingRatio = .68f, stiffness = 480f)) }
    val pill = RoundedCornerShape(50)
    // Faces the seat that was reset, and sits to that player's right of the hub.
    val faceAway = step.seat != null && session.board.rotated(step.seat)
    // It sits in the gap beside the hub at the hub's height, cut out of the zones the same way.
    Box(modifier.offset(x = if (faceAway) (-76).dp else 76.dp).graphicsLayer { rotationZ = if (faceAway) 180f else 0f }
        // A dead margin so a hurried miss doesn't change a neighbouring count.
        .consumeTouchesOutside(8.dp).padding(8.dp)) {
        Box(Modifier.height(HUB_TOUCH_HEIGHT).testTag("quick-undo")
            .clickable(role = Role.Button, onClickLabel = "Undo") { session.undo() }
            .semantics { contentDescription = "Undo ${step.description}" }, contentAlignment = Alignment.Center) {
            Box(Modifier.height(HUB_HEIGHT).graphicsLayer {
                    alpha = appear.value.coerceIn(0f, 1f); val k = .8f + .2f * appear.value; scaleX = k; scaleY = k
                    transformOrigin = TransformOrigin(0f, .5f)
                }.clip(pill).background(Background).padding(3.dp).clip(pill).background(Ink)
                .padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
                Text("Undo", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Background)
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
    val shape = RoundedCornerShape(20.dp)
    // While closing, the scrim stops taking touches so the table is live again at once.
    Box(Modifier.fillMaxSize().background(Scrim).then(if (open) Modifier
        .clickable(interactionSource = null, indication = null, onClickLabel = "Close menu") { session.showMenu(false) } else Modifier))
    Column(Modifier.align(Alignment.Center).fillMaxHeight().widthIn(max = 340.dp).fillMaxWidth(.86f)) {
        Spacer(Modifier.weight(1f))
        Spacer(Modifier.height(HUB_HEIGHT))
        Box(Modifier.weight(1f).fillMaxWidth().padding(top = 12.dp), contentAlignment = Alignment.TopCenter) {
            // The card grows out of the hub above it.
            Column(Modifier.animateEnterExit(
                    enter = scaleIn(spring(dampingRatio = .78f, stiffness = 520f), .9f, TransformOrigin(.5f, -.1f)) +
                        slideInVertically(spring(dampingRatio = .78f, stiffness = 520f)) { -it / 10 },
                    exit = scaleOut(tween(160), .96f, TransformOrigin(.5f, -.1f)))
                .fillMaxWidth().clip(shape).background(Surface).border(1.dp, Hairline, shape)
                .animateContentSize(spring(dampingRatio = .9f, stiffness = 600f))
                .verticalScroll(rememberScrollState())) {
                if (confirming) {
                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Start a new game?", fontWeight = FontWeight.SemiBold, fontSize = 16.sp,
                            modifier = Modifier.semantics { heading() })
                        Text("Everyone goes back to 0. Undo can bring the counts back.", color = InkSecondary,
                            fontSize = 14.sp, lineHeight = 20.sp)
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            PillButton("Cancel", Raised, Ink, Modifier.weight(1f)) { confirming = false }
                            PillButton("New game", Danger, Color.White, Modifier.weight(1f).testTag("confirm-new")) { session.newGame() }
                        }
                    }
                } else {
                    val last = session.history.lastOrNull()
                    // Plain words, no icons: three actions need no pictures to be told apart.
                    MenuRow("Undo", last?.label ?: "Nothing to undo", last != null, "menu-undo",
                        last?.seat?.let { SEAT_COLOR_NAMES[it] to seatColor(it) },
                        last?.let { "Undo ${it.description}" }) { session.undo() }
                    Box(Modifier.padding(horizontal = 20.dp).fillMaxWidth().height(1.dp).background(Divider))
                    MenuRow("New game", null, true, "menu-new") { confirming = true }
                    Box(Modifier.padding(horizontal = 20.dp).fillMaxWidth().height(1.dp).background(Divider))
                    MenuRow("Setup", null, true, "setup") { session.showSetup(true) }
                }
            }
        }
    }
    }
    }
}

@Composable
private fun MenuRow(title: String, detail: String?, enabled: Boolean, tag: String,
    seat: Pair<String, Color>? = null, description: String? = null, onClick: () -> Unit) {
    // Title over detail, so large text grows the row downwards instead of squeezing the title.
    Column(Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag(tag)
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
    Box(modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(50)).background(container)
        .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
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
            enter = slideInVertically(spring(dampingRatio = 1f, stiffness = 420f)) { it },
            exit = slideOutVertically(tween(240, easing = FastOutLinearInEasing)) { it })
        .widthIn(max = 480.dp).fillMaxWidth()
        .heightIn(max = (availableHeight * .92f).coerceAtLeast(160.dp)).clip(shape).background(Surface).border(1.dp, Hairline, shape)
        .semantics { paneTitle = "Setup" }) {
        // No close button or drag handle: Done, a tap outside and Back all close it.
        Text("Setup", Modifier.padding(start = 24.dp, end = 24.dp, top = 24.dp, bottom = 12.dp).semantics { heading() },
            fontSize = 24.sp, fontWeight = FontWeight.SemiBold, color = Ink, letterSpacing = (-0.02).em)
        Box(Modifier.weight(1f, fill = false)) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp)) {
            Section("Players") {
                BoxWithConstraints(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Background).padding(4.dp)) {
                    // One indicator slides between the two options rather than each option lighting up.
                    val segment = (maxWidth - 4.dp) / 2
                    val index = if (session.board.preferences.count == 4) 1 else 0
                    val x by animateDpAsState((segment + 4.dp) * index, spring(dampingRatio = .82f, stiffness = 620f), label = "segment")
                    Box(Modifier.matchParentSize()) {
                        Box(Modifier.offset(x = x).width(segment).fillMaxHeight().clip(RoundedCornerShape(12.dp))
                            .background(Raised).border(1.dp, Hairline, RoundedCornerShape(12.dp)))
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf(2, 4).forEach { count ->
                            val selected = session.board.preferences.count == count
                            val label by animateColorAsState(if (selected) Ink else Muted, tween(200), label = "segment label")
                            Box(Modifier.weight(1f).heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
                                .testTag("count-$count")
                                .selectable(selected, interactionSource = null, indication = null, role = Role.RadioButton) { session.setCount(count) }, contentAlignment = Alignment.Center) {
                                Text("$count players", fontWeight = FontWeight.Medium, color = label)
                            }
                        }
                    }
                }
            }
            Section("Seats", "Energy above 10 is for decks that can hold extra energy. Counts stop at 9,999.") {
                repeat(session.board.preferences.count) { id -> PlayerSettings(session, id) }
            }
            Section("Table") {
                Card {
                    SwitchRow("Vibrate on taps", "A light tick for each change, a firmer one at the limit.",
                        session.board.preferences.haptics, true, "haptics") {
                        session.setHaptics(it)
                        if (it) feel(HapticFeedbackType.ToggleOn)
                    }
                }
            }
        }
        // Fades the cut-off row so the list reads as scrollable.
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(24.dp)
            .background(Brush.verticalGradient(listOf(Color.Transparent, Surface))))
        }
        Box(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp)) {
            PillButton("Done", Ink, Background, Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("done")) { session.showSetup(false) }
        }
    }
    }
    }
}

@Composable
private fun Section(title: String, footnote: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(title, Modifier.padding(horizontal = 8.dp).semantics { heading() }, fontSize = 13.sp,
            fontWeight = FontWeight.Medium, color = Muted)
        content()
        if (footnote != null) Text(footnote, Modifier.padding(horizontal = 8.dp), fontSize = 13.sp, color = Muted, lineHeight = 18.sp)
    }
}

@Composable
private fun Card(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Raised).padding(horizontal = 16.dp, vertical = 6.dp),
        content = content)
}

@Composable
private fun PlayerSettings(session: TrackerSession, id: Int) {
    val player = session.board.player(id)
    val color = seatColor(id)
    val seat = seatName(id, session.board.preferences.count)
    Card {
        Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 6.dp).semantics(mergeDescendants = true) { heading() },
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(seat, Modifier.weight(1f), fontSize = 15.sp, fontWeight = FontWeight.Medium, color = Ink)
            Text(SEAT_COLOR_NAMES[id], fontSize = 13.sp, fontWeight = FontWeight.Medium, color = color)
        }
        Box(Modifier.padding(top = 6.dp).fillMaxWidth().height(1.dp).background(Divider))
        SwitchRow("Allow energy above 10",
            if (player.energy > 10) "Lower energy to 10 before switching off." else null,
            player.preference.allowAbove10, player.energy <= 10, "limit-$id",
            "Allow energy above 10 for $seat") { session.setLimit(id, it) }
    }
}

@Composable
private fun SwitchRow(title: String, detail: String?, checked: Boolean, enabled: Boolean, tag: String,
    description: String = title, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().testTag(tag).toggleable(checked, enabled = enabled, role = Role.Switch,
            interactionSource = null, indication = null, onValueChange = onChange)
        .semantics { contentDescription = description }.heightIn(min = 56.dp).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, fontSize = 15.sp, color = if (enabled) Ink else InkSecondary)
            if (detail != null) Text(detail, fontSize = 13.sp, color = Muted, lineHeight = 18.sp)
        }
        Toggle(checked, enabled)
    }
}

/** A plain two-state switch: light track when on, dark when off; the thumb slides. */
@Composable
private fun Toggle(checked: Boolean, enabled: Boolean) {
    val t by animateFloatAsState(if (checked) 1f else 0f, tween(180, easing = Ease), label = "toggle")
    Canvas(Modifier.size(44.dp, 26.dp).graphicsLayer { alpha = if (enabled) 1f else .4f }) {
        val r = size.height / 2
        drawRoundRect(lerp(Track, Ink, t), cornerRadius = CornerRadius(r))
        val x = r + (size.width - 2 * r) * t
        drawCircle(lerp(InkSecondary, Background, t), r - 3.dp.toPx(), Offset(x, r))
    }
}
