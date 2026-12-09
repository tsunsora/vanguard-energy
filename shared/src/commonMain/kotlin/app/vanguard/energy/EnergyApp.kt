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
import androidx.compose.ui.draw.shadow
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
 * Bright and immersive, made for daylight. Each seat floods its panel with its own colour, pale when
 * empty and fully saturated when full, with heavy counts in a deep tone of the same hue, so the whole
 * table reads from across the room. The chrome around the seats is plain white and near-black: a dark
 * floating hub, and white sheets with bold pill buttons. One red marks the destructive New game action.
 * There is no dark mode.
 */
private val Background = Color(0xffffffff)      // the table between the seats
private val Panel = Color(0xffffffff)           // text and marks on dark fills
private val Surface = Color(0xffffffff)         // menu and Setup sheets
private val Raised = Color(0xfff2f4f7)          // grouped rows on a sheet
private val Tonal = Color(0xffe8ebf0)           // quiet buttons
private val Track = Color(0xffe3e6eb)
private val Outline = Color(0xff74777f)
private val Hairline = Color(0x14000000)
private val Ink = Color(0xff1b1b1f)
private val InkSecondary = Color(0xff45474d)
private val Muted = Color(0xff5d6067)
private val Danger = Color(0xffc5221f)
private val Scrim = Color(0x73101114)
/** One curve for every decorative transition; the timed hold stays linear. */
private val Ease = CubicBezierEasing(.22f, 1f, .36f, 1f)
/** Holding to charge +3 is quick; holding to reset to 0 takes longer, as it throws more away. */
private const val CHARGE_HOLD_MS = 600
private const val RESET_HOLD_MS = 1_000
/**
 * Each seat has a fixed colour in three tones: vivid fills a full seat, pale an empty one, and deep is
 * its text, at least 6:1 on either fill. A colour saved by an older version (see [PLAYER_COLORS]) is kept
 * in preferences but no longer shown, so two seats can never end up looking alike.
 */
private val SEAT_COLOR_NAMES = listOf("Lime", "Violet", "Coral", "Cyan")
private val SEAT_VIVID = listOf(Color(0xffb5ee3f), Color(0xffb3a1ff), Color(0xffffa07a), Color(0xff63dfe9))
private val SEAT_PALE = listOf(Color(0xffe8f9c8), Color(0xffece6ff), Color(0xffffe4d8), Color(0xffd6f6f9))
private val SEAT_DEEP = listOf(Color(0xff253d00), Color(0xff2a1380), Color(0xff5a1a00), Color(0xff00393e))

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

/** DM Sans is variable: the UI uses its text cut, the counts its heavy display cut (optical size 40). */
private class Type(val ui: FontFamily, val display: FontFamily)

@Composable
fun EnergyApp(session: TrackerSession) {
    val ui = FontFamily(
        Font(Res.font.dm_sans, FontWeight.Normal),
        Font(Res.font.dm_sans, FontWeight.Medium),
        Font(Res.font.dm_sans, FontWeight.SemiBold),
        Font(Res.font.dm_sans, FontWeight.Bold),
        Font(Res.font.dm_sans, FontWeight.ExtraBold),
    )
    // Counts are set heavy, in the display cut, so they hold up from across a table in sunlight.
    val display = FontFamily(Font(Res.font.dm_sans, FontWeight.Bold,
        variationSettings = FontVariation.Settings(FontVariation.weight(700), FontVariation.Setting("opsz", 40f))))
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
        BoxWithConstraints(Modifier.fillMaxSize().background(Background).windowInsetsPadding(WindowInsets.safeDrawing).padding(10.dp)) {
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
    val vivid = SEAT_VIVID[id]
    val pale = SEAT_PALE[id]
    val deep = SEAT_DEEP[id]
    val shape = RoundedCornerShape(36.dp)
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

    // Each seat floods its panel with its own colour, so neighbouring seats read apart from the far side.
    BoxWithConstraints(modifier.clip(shape).background(pale)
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
            // Seat light: the panel saturates as energy builds, most strongly at the player's own edge,
            // so the state of the whole table reads from the corner of an eye.
            drawRect(Brush.verticalGradient(listOf(lerp(pale, vivid, .55f * light), lerp(pale, vivid, .2f + .8f * light))))
        }) {
            Column(Modifier.fillMaxSize()) {
                EnergyHalf("Add 1 energy to $name", "Charge +3", CHARGE_HOLD_MS, true, player.energy < player.limit, interactive, Color.White,
                    session.gestureEpoch, {
                        if (session.adjust(id, 1)) feel(HapticFeedbackType.SegmentTick) else feel(HapticFeedbackType.Reject)
                    }, { if (session.adjust(id, 3)) feel(HapticFeedbackType.Confirm) else feel(HapticFeedbackType.Reject) },
                    { charging = it }, Modifier.weight(1f).fillMaxWidth().testTag("add-$id"))
                EnergyHalf("Remove 1 energy from $name", "Reset energy to zero", RESET_HOLD_MS, false, player.energy > 0, interactive, Color.White,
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
                    drain > .1f || charge > .1f || limitNotice || (deltaText == null && full) -> deep
                    else -> deep.copy(alpha = .72f)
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
                            style = TextStyle(fontFamily = type.ui, fontWeight = FontWeight.Bold,
                                fontSize = noticeDp.sp(), letterSpacing = 0.sp, color = shownNotice.second), maxLines = 1)
                    }
                }
                Spacer(Modifier.height(numberDp * .06f))
                // Laid out at the digits' visible height so the notice and the cells sit evenly around them;
                // only the font's empty line spacing overflows. Width alone decides how far long counts shrink.
                val numberSize = numberDp.sp()
                val countColor by animateColorAsState(if (player.energy == 0) deep.copy(alpha = .45f) else deep, tween(240), label = "count colour")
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
                            style = TextStyle(fontFamily = type.display, fontWeight = FontWeight.Bold, fontSize = numberSize,
                                letterSpacing = (-0.04).em, textAlign = TextAlign.Center), color = { countColor }, maxLines = 1,
                            autoSize = TextAutoSize.StepBased(minFontSize = 1.sp, maxFontSize = numberSize, stepSize = .5.sp))
                    }
                }
                Spacer(Modifier.height(numberDp * .2f))
                // The cells always sit under the count in this seat's own orientation, so they also tell
                // a 6 from a 9 when the zone is seen upside down from across the table.
                val cellsWidth = min(zoneWidth * .7f, 220.dp)
                val cellsHeight = (numberDp * .07f).coerceIn(5.dp, 9.dp)
                Canvas(Modifier.size(cellsWidth, cellsHeight).clearAndSetSemantics {}) {
                    // While +3 charges, the cells it will light fill in ahead of the count, faintly.
                    val target = minOf(player.energy + 3, player.limit, 10).toFloat()
                    drawCells(shown * (1f - drain), deep, shown + (target - shown).coerceAtLeast(0f) * charge)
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
    val off = color.copy(alpha = .16f)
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
            drawCircle(Brush.radialGradient(listOf(color.copy(alpha = .4f * (1f - p)), Color.Transparent), origin, radius),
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
private val HUB_WIDTH = 76.dp
private val HUB_HEIGHT = 40.dp
private val HUB_TOUCH_HEIGHT = 48.dp

@Composable
private fun Hub(open: Boolean, modifier: Modifier, onClick: () -> Unit) {
    // A dark pill floating over the gap between the seats, like a mini player. Pressed, it squeezes and
    // its corners tighten (the Expressive shape morph); open, it settles into a rounded square around the
    // close mark. The touch area extends above and below the pill.
    val t by animateFloatAsState(if (open) 1f else 0f, fastSpatial(), label = "hub")
    val press = remember { MutableInteractionSource() }
    val pressed by press.collectIsPressedAsState()
    val squeeze by animateFloatAsState(if (pressed) .92f else 1f, fastSpatial(), label = "hub press")
    val corner by animateIntAsState(if (pressed || open) 32 else 50, fastSpatial(), label = "hub shape")
    Box(modifier.size(HUB_WIDTH, HUB_TOUCH_HEIGHT).testTag("menu")
        .clickable(press, null, role = Role.Button, onClickLabel = if (open) "Close menu" else "Open menu", onClick = onClick)
        .semantics { contentDescription = if (open) "Close menu" else "Open menu" }, contentAlignment = Alignment.Center) {
    val lift by animateFloatAsState(if (pressed) 1f else 0f, tween(120), label = "hub lift")
    val width by animateDpAsState(if (open) HUB_HEIGHT + 12.dp else HUB_WIDTH, fastSpatial(), label = "hub width")
    Box(Modifier.size(width, HUB_HEIGHT).graphicsLayer { scaleX = squeeze; scaleY = squeeze }
        .shadow(8.dp, RoundedCornerShape(corner), ambientColor = Ink, spotColor = Ink).clip(RoundedCornerShape(corner))
        .background(lerp(Ink, Color(0xff3a3b40), lift)),
        contentAlignment = Alignment.Center) {
        // The three dots turn into a close mark: the hub is chrome, so it never borrows a seat colour.
        Canvas(Modifier.size(18.dp).graphicsLayer { rotationZ = 90f * t }) {
            val s = size.width / 20f
            val shown = t.coerceIn(0f, 1f)
            if (shown < 1f) for (x in listOf(4f, 10f, 16f))
                drawCircle(Panel, 1.8f * s, Offset(x * s, 10f * s), alpha = 1f - shown)
            if (shown > 0f) {
                val e = 5f * s + (1f - shown) * 3f * s
                drawLine(Panel, Offset(e, e), Offset(size.width - e, size.height - e), 2f * s, StrokeCap.Round, alpha = shown)
                drawLine(Panel, Offset(size.width - e, e), Offset(e, size.height - e), 2f * s, StrokeCap.Round, alpha = shown)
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
    val shape = RoundedCornerShape(32.dp)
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
                .fillMaxWidth().shadow(16.dp, shape).clip(shape).background(Surface)
                .animateContentSize(defaultSpatial())
                .verticalScroll(rememberScrollState())) {
                if (confirming) {
                    Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("New game?", fontWeight = FontWeight.Bold, fontSize = 28.sp, letterSpacing = (-0.02).em,
                            modifier = Modifier.semantics { heading() })
                        Text("Everyone goes back to 0. Undo can bring the counts back.", color = InkSecondary,
                            fontSize = 15.sp, lineHeight = 21.sp)
                        Spacer(Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            PillButton("Cancel", Tonal, Ink, Modifier.weight(1f).heightIn(min = 56.dp), RoundedCornerShape(28.dp, 8.dp, 8.dp, 28.dp)) { confirming = false }
                            PillButton("Reset all", Danger, Color.White, Modifier.weight(1f).heightIn(min = 56.dp).testTag("confirm-new"),
                                RoundedCornerShape(8.dp, 28.dp, 28.dp, 8.dp)) { session.newGame() }
                        }
                    }
                } else {
                    val last = session.history.lastOrNull()
                    // Plain words, no icons: three actions need no pictures to be told apart. Undo is the big
                    // primary button, as it is used most; the other two share a connected button group below.
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        UndoButton(last, Modifier.testTag("menu-undo")) { session.undo() }
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            PillButton("New game", Tonal, Ink, Modifier.weight(1f).heightIn(min = 60.dp).testTag("menu-new"),
                                RoundedCornerShape(30.dp, 8.dp, 8.dp, 30.dp)) { confirming = true }
                            PillButton("Setup", Tonal, Ink, Modifier.weight(1f).heightIn(min = 60.dp).testTag("setup"),
                                RoundedCornerShape(8.dp, 30.dp, 30.dp, 8.dp)) { session.showSetup(true) }
                        }
                    }
                }
            }
        }
    }
    }
    }
}

/**
 * The menu's main action, as a large dark pill. It names the change it will undo, with the seat named by
 * its colour and written in that colour, so colour is never the only signal.
 */
@Composable
private fun UndoButton(last: UndoStep?, modifier: Modifier, onClick: () -> Unit) {
    val enabled = last != null
    val press = remember { MutableInteractionSource() }
    val pressed by press.collectIsPressedAsState()
    val corner by animateDpAsState(if (pressed) 20.dp else 36.dp, fastSpatial(), label = "undo shape")
    Column(modifier.fillMaxWidth().heightIn(min = 72.dp).clip(RoundedCornerShape(corner)).background(if (enabled) Ink else Tonal)
        .clickable(press, LocalIndication.current, enabled = enabled, role = Role.Button, onClick = onClick)
        .then(if (last != null) Modifier.semantics { contentDescription = "Undo ${last.description}" } else Modifier)
        .padding(horizontal = 24.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically)) {
        Text("Undo", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = if (enabled) Panel else Muted)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            last?.seat?.let { Text(SEAT_COLOR_NAMES[it], fontSize = 14.sp, fontWeight = FontWeight.Bold, color = SEAT_VIVID[it]) }
            Text(last?.label ?: "Nothing to undo", fontSize = 14.sp, color = if (enabled) Color(0xffc4c6cc) else Muted)
        }
    }
}

@Composable
private fun PillButton(label: String, container: Color, content: Color, modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(50), onClick: () -> Unit) {
    // Expressive buttons change shape when pressed: the corners tighten, then spring back.
    val press = remember { MutableInteractionSource() }
    val pressed by press.collectIsPressedAsState()
    val squeeze by animateFloatAsState(if (pressed) .96f else 1f, fastSpatial(), label = "button press")
    Box(modifier.heightIn(min = 48.dp).graphicsLayer { scaleX = squeeze; scaleY = squeeze }
        .clip(if (pressed) RoundedCornerShape(16.dp) else shape).background(container)
        .clickable(press, LocalIndication.current, role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center) {
        Text(label, color = content, fontSize = 16.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
    }
}

@Composable
private fun BoxScope.SetupSheet(session: TrackerSession, availableHeight: Dp, feel: Feel) {
    val open = session.setupOpen
    AnimatedVisibility(open, Modifier.matchParentSize(), enter = fadeIn(tween(220)), exit = fadeOut(tween(200, 60))) {
    Box(Modifier.fillMaxSize()) {
    val shape = RoundedCornerShape(topStart = 36.dp, topEnd = 36.dp)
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
            fontSize = 36.sp, fontWeight = FontWeight.Bold, color = Ink, letterSpacing = (-0.03).em)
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
                        val fill by animateColorAsState(if (selected) Ink else Tonal, fastEffects(), label = "group fill")
                        val label by animateColorAsState(if (selected) Panel else Ink, fastEffects(), label = "group label")
                        val shape = if (index == 0) RoundedCornerShape(28.dp, inner, inner, 28.dp) else RoundedCornerShape(inner, 28.dp, 28.dp, inner)
                        Box(Modifier.weight(1f).heightIn(min = 60.dp).clip(shape).background(fill)
                            .testTag("count-$count")
                            .selectable(selected, role = Role.RadioButton) { session.setCount(count) }, contentAlignment = Alignment.Center) {
                            // With very large text the label shrinks to fit rather than breaking a word.
                            BasicText("$count players", Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                style = TextStyle(fontWeight = FontWeight.Bold, fontSize = 16.sp, textAlign = TextAlign.Center),
                                color = { label }, maxLines = 1,
                                autoSize = TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = 16.sp, stepSize = .5.sp))
                        }
                    }
                }
            }
            Section("Seats", "Energy above 10 is for decks that can hold extra energy. Counts stop at 9,999.") {
                repeat(session.board.preferences.count) { id -> PlayerSettings(session, id) }
            }
            Section("Table") {
                SwitchRow("Vibrate on taps", "A light tick for each change, a firmer one at the limit.",
                    session.board.preferences.haptics, true, "haptics", segment(0, 1, 28.dp)) {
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
            PillButton("Done", Ink, Panel, Modifier.fillMaxWidth().heightIn(min = 60.dp).testTag("done")) { session.showSetup(false) }
        }
    }
    }
    }
}

@Composable
private fun Section(title: String, footnote: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(title, Modifier.padding(horizontal = 8.dp).semantics { heading() }, fontSize = 18.sp,
            fontWeight = FontWeight.Bold, color = Ink)
        content()
        if (footnote != null) Text(footnote, Modifier.padding(horizontal = 8.dp), fontSize = 13.sp, color = Muted, lineHeight = 18.sp)
    }
}

@Composable
private fun PlayerSettings(session: TrackerSession, id: Int) {
    val player = session.board.player(id)
    val seat = seatName(id, session.board.preferences.count)
    // Two segments of one group: the seat, filled with its own colour as on the table, then its setting.
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(Modifier.fillMaxWidth().clip(segment(0, 2, 28.dp)).background(SEAT_VIVID[id]).heightIn(min = 64.dp)
            .padding(horizontal = 22.dp, vertical = 12.dp).semantics(mergeDescendants = true) { heading() },
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(seat, Modifier.weight(1f), fontSize = 18.sp, fontWeight = FontWeight.Bold, color = SEAT_DEEP[id])
            Text(SEAT_COLOR_NAMES[id], fontSize = 14.sp, fontWeight = FontWeight.Bold, color = SEAT_DEEP[id].copy(alpha = .75f))
        }
        SwitchRow("Allow energy above 10",
            if (player.energy > 10) "Lower energy to 10 before switching off." else null,
            player.preference.allowAbove10, player.energy <= 10, "limit-$id", segment(1, 2, 28.dp),
            "Allow energy above 10 for $seat") { session.setLimit(id, it) }
    }
}

@Composable
private fun SwitchRow(title: String, detail: String?, checked: Boolean, enabled: Boolean, tag: String, shape: Shape,
    description: String = title, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clip(shape).background(Raised).testTag(tag).toggleable(checked, enabled = enabled, role = Role.Switch,
            onValueChange = onChange)
        .semantics { contentDescription = description }.heightIn(min = 68.dp).padding(horizontal = 22.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, fontSize = 16.sp, fontWeight = FontWeight.Medium, color = if (enabled) Ink else InkSecondary)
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
