package app.vanguard.energy

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.draw.drawWithCache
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
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.pow

/*
 * Energy is the one visual language. Everything else is a quiet grayscale frame: white table, grey
 * seats, near-black type and hub. A seat's energy is light rising from the player's own edge, deep
 * colour at the edge shifting into a brighter neighbouring hue as it rises, then dissolving into the
 * panel; the more energy, the higher it reaches, so the whole table reads at a glance. Colour appears
 * only where energy is. Touches bloom in the seat's light. One red marks the destructive New game
 * action. Made for daylight; there is no dark mode.
 */
private val Background = Color(0xffffffff)      // the table between the seats
private val Seat = Color(0xfff0f2f5)            // an empty seat: neutral, so energy is the only colour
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
/**
 * Anticipation, then release: a brief gathering start and a long, soft settle, for motion that answers
 * a touch (the count rolling, a ripple leaving the finger).
 */
private val Release = CubicBezierEasing(.35f, 0f, .1f, 1f)
/** Arrives a little past its size and settles back, for the hub popping in as the app opens. */
private val Pop = CubicBezierEasing(.34f, 1.56f, .64f, 1f)
/** Holding to charge +3 is quick; holding to reset to 0 takes longer, as it throws more away. */
private const val CHARGE_HOLD_MS = 500
/** A press this short is a tap, so a hold shows nothing of itself until it has lasted longer. */
private const val HOLD_QUIET_MS = 180f
/** How long a hold's effect takes to ease away once it is let go. */
private const val HOLD_RELEASE_MS = 200
/** Longer for +3, whose light has some way to glide back down. */
private const val CHARGE_RELEASE_MS = 340
private const val RESET_HOLD_MS = 1_000
/**
 * Each seat's energy is a hand-picked, hue-shifted ramp rather than one colour mixed lighter: a core at
 * the player's edge, a meeting colour chosen so the blend never turns muddy, and a luminous end that
 * rotates into the neighbouring hue as it brightens. Green rises to lime, violet blooms to pink, red
 * burns to amber like a flame, and blue turns electric cyan. Near-black text stays at least 4.5:1 on the
 * meeting and luminous tones, where the count and cells sit. A colour saved by an older version (see
 * [PLAYER_COLORS]) is kept in preferences but no longer shown, so two seats never look alike.
 */
private val SEAT_COLOR_NAMES = listOf("Green", "Violet", "Red", "Blue")
private val SEAT_CORE = listOf(Color(0xff0e9f4f), Color(0xff7a3cf0), Color(0xffe6392b), Color(0xff1d68ef))
private val SEAT_MEET = listOf(Color(0xff63d65a), Color(0xffbe64f6), Color(0xffff7b30), Color(0xff2fa6ff))
private val SEAT_GLOW = listOf(Color(0xffd9f86c), Color(0xffff9fd6), Color(0xffffcf5c), Color(0xff72ecff))
/** A seat's energy, from its edge (core) to where it fades out (luminous, then clear). */
private fun energyStops(id: Int, alpha: Float = 1f, fade: Float = .3f, depth: Float = 1f): Array<Pair<Float, Color>> {
    // The fade eases in (smoothstep) over several stops: a straight alpha ramp shows a faint line
    // where it starts.
    val haze = (0..5).map { i -> val t = i / 5f; fade * t to SEAT_GLOW[id].copy(alpha = alpha * t * t * (3f - 2f * t)) }
    // With little energy the deeper tones give way to the luminous one, so an ember is all haze.
    return (haze + listOf((fade + (1f - fade) * .5f) to lerp(SEAT_GLOW[id], SEAT_MEET[id], depth).copy(alpha = alpha),
        1f to lerp(SEAT_GLOW[id], SEAT_CORE[id], depth).copy(alpha = alpha))).toTypedArray()
}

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
    if (count <= 2) (if (id == 0) "Top seat" else "Bottom seat")
    else listOf("Top left", "Top right", "Bottom left", "Bottom right")[id]

/** DM Sans is variable: the UI uses its text cut, the counts its heavy display cut (optical size 40). */
private class Type(val ui: FontFamily, val display: FontFamily)

private val Colors = lightColorScheme(primary = Ink, onPrimary = Panel, background = Background, surface = Surface, onSurface = Ink)

/*
 * Opening. The system's launch screen shows the app's mark, a violet bolt, centred on white. The first
 * frame drawn here is that same picture, so nothing jumps; then the bolt draws in to the hub while the
 * seats settle into place one after another, and each seat's light surges up once in its colour and
 * falls back to its ember. It plays once per launch, takes under a second, and never blocks a touch.
 */
private const val INTRO_MS = 900
/** The launch screens (Android's splash and window background, iOS's launch image) use this size too. */
private val MARK_SIZE = 288.dp
/** The share of the opening, from 0 to 1, that a part starting at [start] and lasting [length] has done. */
private fun part(progress: Float, start: Float, length: Float) = ((progress - start) / length).coerceIn(0f, 1f)
/** A seat's opening surge at [t]: a quick rise and a long, soft fall back to nothing. */
private fun surgeOf(t: Float) = if (t <= 0f || t >= 1f) 0f
    else if (t < .3f) Ease.transform(t / .3f) else 1f - Release.transform((t - .3f) / .7f)

/** The app icon's bolt, drawn as on the icon's 512-unit grid. */
private fun DrawScope.drawMark() {
    val s = size.minDimension / 512f
    val bolt = Path().apply { moveTo(300f * s, 146f * s); lineTo(206f * s, 262f * s); lineTo(316f * s, 250f * s); lineTo(212f * s, 366f * s) }
    drawPath(bolt, SEAT_CORE[1], style = Stroke(42f * s, cap = StrokeCap.Round, join = StrokeJoin.Round))
}

/** The launch screen's picture, for a host to show while the tracker is not ready yet. */
@Composable
fun LaunchScreen() {
    Box(Modifier.fillMaxSize().background(Background), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(MARK_SIZE)) { drawMark() }
    }
}

@Composable
fun EnergyApp(session: TrackerSession, updates: AppUpdates? = null) {
    val update = updates?.available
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
    val type = remember(ui, display) { Type(ui, display) }
    val typography = remember(ui) {
        Typography().let { default ->
            default.copy(
                bodyLarge = default.bodyLarge.copy(fontFamily = ui),
                bodyMedium = default.bodyMedium.copy(fontFamily = ui, letterSpacing = 0.sp),
                labelLarge = default.labelLarge.copy(fontFamily = ui),
                titleLarge = default.titleLarge.copy(fontFamily = ui),
            )
        }
    }
    // The opening, as one linear clock; each part reads its own stretch of it while drawing, so it
    // costs no recomposition. A rebuilt screen (the session outlives it) starts already open.
    val intro = remember { Animatable(if (session.introShown) 1f else 0f) }
    LaunchedEffect(intro) {
        session.introShown = true
        intro.animateTo(1f, tween(INTRO_MS, easing = LinearEasing))
    }
    val opening by remember { derivedStateOf { intro.value < 1f } }
    MaterialTheme(colorScheme = Colors, typography = typography) {
      CompositionLocalProvider(LocalContentColor provides Ink, LocalTextStyle provides typography.bodyMedium) {
        // Three layers: the table inside the safe area, one scrim over the whole screen edge to edge, and
        // the hub, menu and Setup above it. The table and the hub share the same padding, so the hub
        // stays centred on the gap between the seats.
        val board = session.board
        val overlay = session.menuOpen || session.setupOpen
        val safe = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(10.dp)
        BoxWithConstraints(Modifier.fillMaxSize().background(Background)) {
          val screenHeight = maxHeight
          Box(safe) {
            val hidden = if (overlay) Modifier.clearAndSetSemantics {} else Modifier
            // Switching between two and four players fades through: the old table recedes, then the new
            // one settles in from slightly smaller, rather than seats jumping to new places.
            AnimatedContent(board.preferences.count, Modifier.fillMaxSize().then(hidden), transitionSpec = {
                (fadeIn(tween(260, delayMillis = 110, easing = Ease)) + scaleIn(tween(320, delayMillis = 110, easing = Ease), .94f)) togetherWith
                    fadeOut(tween(110))
            }, label = "table") { count ->
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                repeat(2) { row ->
                    Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        repeat(count / 2) { column ->
                            val id = row * (count / 2) + column
                            key(id) {
                                // Seats arrive in reading order, each from slightly smaller.
                                val arrive = if (!opening) Modifier else Modifier.graphicsLayer {
                                    val p = part(intro.value, .06f + id * .07f, .42f)
                                    alpha = (p * 2.5f).coerceAtMost(1f)
                                    val s = .9f + .1f * Ease.transform(p); scaleX = s; scaleY = s
                                }
                                PlayerZone(board.player(id), board.rotated(id), session.limitBumps[id], !overlay, session, type,
                                    { part(intro.value, .2f + id * .07f, .59f) }, Modifier.weight(1f).fillMaxHeight().then(arrive))
                            }
                        }
                    }
                }
            }
            }
          }
          // While closing, the scrim stops taking touches so the table is live again at once.
          AnimatedVisibility(overlay, Modifier.matchParentSize(), enter = fadeIn(tween(200)), exit = fadeOut(tween(180))) {
              Box(Modifier.fillMaxSize().background(Scrim).then(if (overlay) Modifier.clickable(interactionSource = null,
                  indication = null, onClickLabel = if (session.setupOpen) "Close setup" else "Close menu") {
                  if (session.setupOpen) session.showSetup(false) else session.showMenu(false)
              } else Modifier))
          }
          Box(safe) {
            Menu(session, update)
            // The hub sits above the scrim to close the menu, but steps aside while Setup is open, which
            // has its own ways out: Done, a tap outside, and Back.
            // In the opening, the hub pops out of the bolt as it draws in.
            val pop = if (!opening) Modifier else Modifier.graphicsLayer {
                val p = part(intro.value, .14f, .36f)
                alpha = (p * 3f).coerceAtMost(1f)
                val s = .4f + .6f * Pop.transform(p); scaleX = s; scaleY = s
            }
            AnimatedVisibility(!session.setupOpen, Modifier.align(Alignment.Center).then(pop), enter = fadeIn(tween(200)), exit = fadeOut(tween(120))) {
                Hub(session.menuOpen, update != null, Modifier) { session.showMenu(!session.menuOpen) }
            }
          }
          SetupSheet(session, screenHeight, updates)
          // The launch screen's bolt, in the same place and size, gathering into the hub.
          if (opening) Canvas(Modifier.align(Alignment.Center).size(MARK_SIZE).graphicsLayer {
              val p = part(intro.value, 0f, .3f)
              alpha = 1f - p * p
              val s = 1f - .72f * Release.transform(p); scaleX = s; scaleY = s
          }) { drawMark() }
          Box(safe) {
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
}

@Composable
private fun PlayerZone(player: Player, rotated: Boolean, bumps: Int,
    interactive: Boolean, session: TrackerSession, type: Type, opening: () -> Float, modifier: Modifier) {
    val id = player.preference.id
    val name = player.preference.label
    val deep = Ink
    val shape = RoundedCornerShape(36.dp)
    // Holding the lower half resets; holding the upper half charges +3. Both fill over the hold time.
    var holding by remember { mutableStateOf(false) }
    val hold = remember { Animatable(0f) }
    var charging by remember { mutableStateOf(false) }
    val chargeHold = remember { Animatable(0f) }
    // The light and the cells, as animated values the holds can hand over to (see below).
    val levelTarget = minOf(player.energy, 10) / 10f
    val level = remember { Animatable(levelTarget) }
    val cellsTarget = minOf(player.energy, 10).toFloat()
    val cells = remember { Animatable(cellsTarget) }
    val levelSpring = spring<Float>(dampingRatio = .85f, stiffness = 260f)
    val cellsMotion = spring<Float>(dampingRatio = 1f, stiffness = 320f)
    follow(level, levelTarget, levelSpring)
    follow(cells, cellsTarget, cellsMotion)
    val latestCells by rememberUpdatedState(cellsTarget)
    // The light and the cells are never moved by hand when a hold ends. A hold only scales what is
    // drawn (see the draw code), the count's own animation runs underneath, and the hold's share eases
    // away once that has arrived, or at once if the hold was let go early. Nothing snaps.
    LaunchedEffect(holding) {
        if (holding) {
            hold.snapTo(0f)
            hold.animateTo(1f, tween(RESET_HOLD_MS, easing = LinearEasing))
            return@LaunchedEffect
        }
        if (resetReach(hold.value) <= 0f) { hold.snapTo(0f); return@LaunchedEffect }
        // After a reset, stay drained until the light and cells are really at 0, so they never show again.
        // If the count moves on meanwhile, the wait ends and the hold just eases away.
        snapshotFlow { latestCells != 0f || (cells.value <= .02f && level.value <= .002f) }.first { it }
        hold.animateTo(0f, tween(HOLD_RELEASE_MS, easing = Ease))
    }
    // Holding +3 raises the light and fills the cells from where the count stands towards where it
    // will end, so when the charge lands both are already there. Let go early and they glide back.
    var chargeTo by remember { mutableFloatStateOf(0f) }
    val motion = rememberCoroutineScope()
    LaunchedEffect(charging) {
        if (charging) {
            // If the last charge is still holding the light up, the real light takes over from exactly
            // there before this one starts from nothing; otherwise the glow would drop back first.
            val before = chargeLight(chargeHold.value)
            if (before > 0f) {
                level.snapTo(level.value + (chargeTo / 10f - level.value).coerceAtLeast(0f) * before)
                if (latestCells >= chargeTo) cells.snapTo(maxOf(cells.value, chargeTo))
                // Outlives this hold, which may be only a tap.
                motion.launch { level.animateTo(latestCells / 10f, levelSpring) }
                motion.launch { cells.animateTo(latestCells, cellsMotion) }
                chargeHold.snapTo(0f)
            }
            chargeTo = minOf(player.energy + 3, player.limit, 10).toFloat()
            chargeHold.snapTo(0f)
            chargeHold.animateTo(1f, tween(CHARGE_HOLD_MS, easing = LinearEasing))
            return@LaunchedEffect
        }
        if (chargeReach(chargeHold.value) <= 0f) { chargeHold.snapTo(0f); return@LaunchedEffect }
        // After a charge, keep them raised until the real light and cells have come up underneath.
        snapshotFlow { latestCells < chargeTo || (cells.value >= chargeTo - .02f && level.value >= chargeTo / 10f - .002f) }.first { it }
        chargeHold.animateTo(0f, tween(CHARGE_RELEASE_MS, easing = FastOutSlowInEasing))
    }

    // A running total of recent changes ("+5"), or why a tap did nothing ("Max 10"). It is kept as the
    // seat is composed, so it can never fall a frame behind the count or miss a change between frames.
    val tally = remember { Tally(player.energy, bumps) }
    tally.note(player.energy, bumps)
    var tallyCleared by remember { mutableIntStateOf(0) }
    tallyCleared // Read so that clearing the tally redraws the notice.
    val deltaText = tally.text
    val limitNotice = tally.atLimit
    LaunchedEffect(tally.changes) {
        if (tally.changes == 0) return@LaunchedEffect
        delay(1_600)
        tally.clear()
        tallyCleared++
    }
    val shake = remember { Animatable(0f) }
    var seenBumps by remember { mutableIntStateOf(bumps) }
    LaunchedEffect(bumps) {
        if (bumps == seenBumps) return@LaunchedEffect
        seenBumps = bumps
        shake.snapTo(0f)
        // One short nudge, not a wobble, with the limit notice saying why.
        shake.animateTo(0f, keyframes { durationMillis = 150; 4f at 50 using Ease })
    }

    // Reaching 10, the seat's light runs up both sides of the panel and meets at the far edge.
    val charged = player.energy >= 10
    // A neutral panel; only the energy inside it carries the seat's colour.
    BoxWithConstraints(modifier.clip(shape).background(Seat)
        .edgeGlow(id, charged, rotated) { resetReach(hold.value) }
        .testTag("player-$id")) {
        val zoneWidth = maxWidth
        val zoneHeight = maxHeight
        val density = LocalDensity.current
        fun Dp.sp() = with(density) { toSp() }
        // Everything that moves every frame (the light, the cells, a hold's progress) is read where it
        // is drawn, not here, so a seat in motion redraws without being recomposed. Only the moments
        // that change what the seat says are read here.
        // A quick tap also starts the hold timer, so feedback waits until it is clearly a hold.
        // The notices wait a little longer still, so quick taps never flash "+3" or "Reset" over the total.
        val resetting by remember { derivedStateOf { holding && resetReach(hold.value) > .15f } }
        val chargeShowing by remember { derivedStateOf { charging && chargeReach(chargeHold.value) > .25f } }
        // The light itself rises on a spring, so a change gathers and settles rather than snapping.
        // While it moves, the light's leading edge sharpens into a crest, then softens back into haze
        // once it settles: concentrated in motion, diffuse at rest.
        // A +3 hold gets the bright edge alone (the spark): closing the haze up as well means opening
        // it again when the charge lands, which reads as a bounce.
        val crest = remember { Animatable(0f) }
        LaunchedEffect(crest) {
            snapshotFlow {
                // Speed is not observable by itself; the value and the running flag change with it.
                level.value; level.isRunning
                (abs(level.velocity) * 2.5f).coerceAtMost(1f) * (1f - chargeLight(chargeHold.value))
            }.collect { target -> launch { crest.animateTo(target, tween(220, easing = LinearEasing)) } }
        }
        // It brightens as the charge builds, and flares out as it lands or is let go.
        val spark = remember { Animatable(0f) }
        LaunchedEffect(charging) {
            if (charging) snapshotFlow { chargeReach(chargeHold.value) }.collect { spark.snapTo(it) }
            else spark.animateTo(0f, tween(420, easing = Ease))
        }
        Box(Modifier.fillMaxSize().graphicsLayer { rotationZ = if (rotated) 180f else 0f }.drawBehind {
            val drain = resetReach(hold.value)
            val raised = level.value + (chargeTo / 10f - level.value).coerceAtLeast(0f) * chargeLight(chargeHold.value)
            val light = raised.coerceIn(0f, 1f) * (1f - drain)
            // Energy light rises from the player's own edge. An ember always glows there, so an empty
            // seat still shows whose it is; full, the light reaches the far edge.
            fun rise(amount: Float, alpha: Float, sharp: Float, bright: Float) {
                // Low down the light is mostly haze: a long, soft fade and a fainter core, so an empty
                // seat glows from its edge instead of showing a band of colour. In motion the fade
                // tightens, giving the light a near-opaque leading edge and a diffuse tail behind it.
                val reach = size.height * (.02f + .83f * amount)
                // Moderate, so the haze opening up again once the light stops doesn't read as a bounce.
                val fade = size.height * (.34f - .16f * amount) * (1f - .45f * sharp)
                val top = size.height - reach - fade
                val depth = minOf(1f, amount * 4f)
                drawRect(Brush.verticalGradient(colorStops = energyStops(id, alpha * (.55f + .45f * depth),
                    fade / (reach + fade), depth), startY = top, endY = size.height), Offset(0f, top.coerceAtLeast(0f)),
                    Size(size.width, size.height - top.coerceAtLeast(0f)))
                if (bright > .01f) {
                    // The crest: a bright line at the leading edge, trailing off behind it.
                    val crest = size.height * .14f
                    val edge = top + fade * .35f
                    val hot = lerp(SEAT_GLOW[id], Color.White, .6f)
                    drawRect(Brush.verticalGradient(colorStops = arrayOf(0f to hot.copy(alpha = 0f), .06f to hot,
                        .3f to SEAT_GLOW[id].copy(alpha = .6f), 1f to SEAT_GLOW[id].copy(alpha = 0f)),
                        startY = edge - crest * .06f, endY = edge + crest), Offset(0f, edge - crest * .06f),
                        Size(size.width, crest * 1.06f), alpha = alpha * bright * depth)
                }
            }
            // As the app opens, the light comes on from nothing and surges up once before settling.
            val boot = opening()
            val surge = surgeOf(boot)
            rise((light + .2f * surge).coerceAtMost(1f), (boot * 4f).coerceAtMost(1f),
                sharp = maxOf(crest.value, .7f * surge), bright = maxOf(crest.value, .7f * surge, spark.value))
        }) {
            Column(Modifier.fillMaxSize()) {
                EnergyHalf("Add 1 energy to $name", "Charge +3", CHARGE_HOLD_MS, true, player.energy < player.limit, interactive, SEAT_GLOW[id],
                    session.gestureEpoch, {
                        session.adjust(id, 1)
                    }, { session.adjust(id, 3) },
                    { charging = it }, Modifier.weight(1f).fillMaxWidth().testTag("add-$id"))
                EnergyHalf("Remove 1 energy from $name", "Reset energy to zero", RESET_HOLD_MS, false, player.energy > 0, interactive, SEAT_GLOW[id],
                    session.gestureEpoch, { session.adjust(id, -1) },
                    { session.reset(id) }, { holding = it },
                    Modifier.weight(1f).fillMaxWidth().testTag("remove-$id"))
            }

            // The readout: a notice line, the count, and ten cells, centred in the panel.
            val inset = 20.dp
            val numberDp = min(zoneHeight * .38f, zoneWidth * .6f).coerceAtLeast(24.dp)
            val noticeDp = (numberDp * .17f).coerceIn(14.dp, 24.dp)
            val full = player.limit == 10 && player.energy == 10
            val notice = when {
                resetting -> "Reset"
                // The total is worked out as the count changes, so in the frame the charge lands "+3"
                // carries straight on into the running total with no gap.
                chargeShowing -> "+3"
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
                    resetting || (charging && chargeShowing) || limitNotice || (deltaText == null && full) -> deep
                    else -> deep.copy(alpha = .72f)
                }
                // Keyed by its words alone: when only the emphasis changes, the colour eases instead.
                val noticeTint by animateColorAsState(noticeColor, tween(240), label = "notice colour")
                Box(Modifier.height(noticeDp * 1.4f).fillMaxWidth().clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
                    // The notice fades through, rising slightly as it arrives; a running total just updates.
                    // Totals ("+1", "+2"…, and "+3" while charging) share a key, so they update in place.
                    AnimatedContent(notice, contentKey = { if (it != null && (it.startsWith("+") || it.startsWith("−"))) "total" else it }, transitionSpec = {
                        val replace = initialState != null && targetState != null && initialState != targetState
                        val change = if (replace) EnterTransition.None togetherWith ExitTransition.None
                        else (fadeIn(tween(180)) + slideInVertically(tween(260, easing = Ease)) { it / 3 }) togetherWith
                            fadeOut(tween(160))
                        // Never clipped: a wider notice ("+10" to "Max 10") must not be cut while it settles.
                        change using SizeTransform(clip = false)
                    }, contentAlignment = Alignment.Center, label = "notice") { shownNotice ->
                        if (shownNotice != null) BasicText(shownNotice,
                            style = TextStyle(fontFamily = type.ui, fontWeight = FontWeight.Bold,
                                fontSize = noticeDp.sp(), letterSpacing = 0.sp), color = { noticeTint }, maxLines = 1)
                    }
                }
                Spacer(Modifier.height(numberDp * .06f))
                // Laid out at the digits' visible height so the notice and the cells sit evenly around them;
                // only the font's empty line spacing overflows. Width alone decides how far long counts shrink.
                val numberSize = numberDp.sp()
                val countColor by animateColorAsState(if (player.energy == 0) deep.copy(alpha = .35f) else deep, tween(240), label = "count colour")
                Box(Modifier.widthIn(max = zoneWidth * .82f).height(numberDp * .72f).testTag("energy-$id")
                    .clearAndSetSemantics { contentDescription = "$name: ${player.energy} energy"; liveRegion = LiveRegionMode.Polite }
                    .graphicsLayer {
                        // Alpha is applied per draw, not through an offscreen layer the size of this box,
                        // which would cut off the parts of the digits that overflow it.
                        compositingStrategy = CompositingStrategy.ModulateAlpha
                        val dim = resetReach(hold.value)
                        alpha = 1f - dim * .6f; val s = 1f - dim * .04f; scaleX = s; scaleY = s
                    },
                    contentAlignment = Alignment.Center) {
                    // The count rolls: up when it rises, down when it falls, so a glance also says which way it went.
                    // Each change moves it one place along a strip of numbers and a spring follows, so quick
                    // taps run smoothly through them instead of starting a new roll over an unfinished one.
                    val strip = remember { CountStrip(player.energy) }
                    strip.moveTo(player.energy)
                    val roll = remember { Animatable(0f) }
                    follow(roll, strip.at.toFloat(), spring(dampingRatio = 1f, stiffness = 420f))
                    val rollPx = with(LocalDensity.current) { (numberDp * .55f).toPx() }
                    for ((place, value) in strip.values.entries.sortedBy { it.key }) key(place) {
                        BasicText(value.toString(), Modifier.wrapContentHeight(unbounded = true).offset(y = numberDp * .015f)
                            .graphicsLayer {
                                val away = place - roll.value
                                translationY = away * rollPx
                                // Fades faster than it slides, so two numbers passing barely overlap.
                                val near = (1f - abs(away)).coerceIn(0f, 1f)
                                alpha = near * near
                            },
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
                    // While +3 charges, the cells it will light fill in ahead of the count, faint at first
                    // and solid by the time it lands, so the real cells arrive underneath without a change.
                    // The reset hold drains them directly. Both are worked out here from the same values
                    // the light uses, so nothing is handed over between frames.
                    val reach = chargeReach(chargeHold.value)
                    val lit = cells.value * (1f - resetReach(hold.value))
                    drawCells(lit, deep, lit + (chargeTo - cells.value).coerceAtLeast(0f) * reach, .35f + .65f * reach)
                }
            }

        }
    }
}

/** How far a hold has come, from 0 to 1, ignoring the first moments, which are those of a plain tap. */
private fun reachOf(hold: Float, holdMs: Int): Float {
    val quiet = HOLD_QUIET_MS / holdMs
    return ((hold - quiet) / (1f - quiet)).coerceIn(0f, 1f)
}
private fun resetReach(hold: Float) = reachOf(hold, RESET_HOLD_MS)
private fun chargeReach(hold: Float) = reachOf(hold, CHARGE_HOLD_MS)
/** How far a +3 hold has raised the light: off at once, then easing to rest just as it lands. */
private fun chargeLight(hold: Float) = 1f - (1f - chargeReach(hold)).pow(1.6f)

/** The running total of recent changes to one count, kept as the count changes, not a frame later. */
private class Tally(private var energy: Int, private var bumps: Int) {
    private var sum = 0
    /** A tap just met the limit, which is said in place of the total. */
    var atLimit = false
        private set
    /** Counts every change, so the notice's timer starts again with each one. */
    var changes = 0
        private set
    fun note(nextEnergy: Int, nextBumps: Int) {
        if (nextEnergy != energy) { sum += nextEnergy - energy; energy = nextEnergy; atLimit = false; changes++ }
        if (nextBumps != bumps) { bumps = nextBumps; sum = 0; atLimit = true; changes++ }
    }
    fun clear() { sum = 0; atLimit = false }
    /** A change and its opposite cancel out, and then nothing is shown. */
    val text get() = when { sum > 0 -> "+$sum"; sum < 0 -> "−${-sum}"; else -> null }
}

/**
 * A full seat's edge. Once, when the seat reaches 10, the seat's light rises up both sides from the
 * player's own edge, a bright head leading each, and the two meet across the far edge; the heads fade
 * and a steady glow stays on the rim, sharp at the edge and hazing inwards. Nothing moves after that.
 * [dim] is how far a reset hold has drained the seat, read as the rim is drawn.
 */
@Composable
private fun Modifier.edgeGlow(id: Int, charged: Boolean, rotated: Boolean, dim: () -> Float): Modifier {
    val rise = remember { Animatable(if (charged) 1f else 0f) }
    val settle = remember { Animatable(if (charged) 1f else 0f) }
    // A reset that empties a full seat has already dimmed the rim; it then goes out without returning.
    val latestDim by rememberUpdatedState(dim)
    val shownAnim = remember { Animatable(if (charged) 1f else 0f) }
    LaunchedEffect(charged) {
        if (charged) shownAnim.animateTo(1f, tween(120, easing = Ease))
        else if (latestDim() > .5f) shownAnim.snapTo(0f)
        else shownAnim.animateTo(0f, tween(400, easing = Ease))
    }
    // Plays each time the seat newly reaches 10, not when it is already full as the screen appears.
    var wasCharged by remember { mutableStateOf(charged) }
    LaunchedEffect(charged) {
        val replay = charged && !wasCharged
        wasCharged = charged
        if (!replay) return@LaunchedEffect
        rise.snapTo(0f); settle.snapTo(0f)
        rise.animateTo(1f, tween(850, easing = CubicBezierEasing(.3f, 0f, .2f, 1f)))
        settle.animateTo(1f, tween(900, easing = Ease))
    }
    return drawWithCache {
        val radius = 36.dp.toPx()
        val glow = SEAT_GLOW[id]
        val hot = lerp(glow, Color.White, .7f)
        val rings = 10
        // The rings are cut once for this size, the first time the rim lights, not on every frame.
        var cut: List<Path>? = null
        fun cutRings(): List<Path> {
            val outer = Path().apply { addRoundRect(RoundRect(0f, 0f, size.width, size.height, CornerRadius(radius))) }
            return List(rings) { i ->
                val t = i / (rings - 1f)
                val width = (30.dp * (1f - t) + 3.dp * t).toPx()
                val inner = Path().apply { addRoundRect(RoundRect(width, width, size.width - width, size.height - width,
                    CornerRadius((radius - width).coerceAtLeast(0f)))) }
                Path.combine(PathOperation.Difference, outer, inner)
            }
        }
        onDrawWithContent {
        drawContent()
        val strength = shownAnim.value * (1f - dim())
        if (strength <= 0f) return@onDrawWithContent
        val paths = cut ?: cutRings().also { cut = it }
        // The lit part runs from the player's edge up to the leading line; above it the rim is dark.
        val h = size.height
        val lead = h * (1f - rise.value)
        val head = h * .3f
        val headAlpha = 1f - settle.value
        // The light comes from the player's side: for a seat facing the other way, that is the top.
        scale(1f, if (rotated) -1f else 1f, center) {
            for (i in 0 until rings) {
                val t = i / (rings - 1f)
                val alpha = (if (i == rings - 1) .95f else .07f + .05f * t) * strength
                // The rim's front is crisp; the haze inside it feathers, so the glow never cuts off square.
                val feather = h * (.02f + .18f * (1f - t))
                val front = .05f + .4f * (1f - t)
                clipPath(paths[i]) {
                    drawRect(Brush.verticalGradient(listOf(glow.copy(alpha = 0f), glow), startY = lead, endY = lead + feather),
                        Offset(0f, lead), Size(size.width, h - lead), alpha = alpha)
                    if (headAlpha > 0f) drawRect(Brush.verticalGradient(
                        // A crisp, near-opaque front and a long tail fading behind it.
                        colorStops = arrayOf(0f to hot.copy(alpha = 0f), front to hot, (front + .25f) to glow, 1f to glow.copy(alpha = 0f)),
                        startY = lead - head * .05f, endY = lead + head),
                        Offset(0f, lead - head * .05f), Size(size.width, head * 1.05f), alpha = alpha * headAlpha)
                }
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
/**
 * Keeps [anim] moving toward [target]. A new target picks up from the current speed: restarting the
 * animation for each change (as a keyed LaunchedEffect would) cancels it first, which zeroes its
 * velocity, so quick taps would brake and restart the motion each time.
 */
@Composable
private fun follow(anim: Animatable<Float, AnimationVector1D>, target: Float, spec: AnimationSpec<Float>) {
    val latest by rememberUpdatedState(target)
    val latestSpec by rememberUpdatedState(spec)
    LaunchedEffect(anim) {
        snapshotFlow { latest }.collect { next ->
            // Started while the previous run is still going, so animateTo reads its live velocity.
            if (next != anim.targetValue) launch { anim.animateTo(next, latestSpec) }
        }
    }
}

/** The numbers the count has shown, one place apart, so it can run through them like a strip. */
private class CountStrip(value: Int) {
    var at = 0
    var value = value
    val values = mutableMapOf(0 to value)
    /** Moves one place for any change, up or down, keeping just the numbers near it. */
    fun moveTo(next: Int) {
        if (next == value) return
        at += if (next > value) 1 else -1
        value = next
        values[at] = next
        values.keys.removeAll { abs(it - at) > 3 }
    }
}

private fun DrawScope.drawCells(lit: Float, color: Color, preview: Float = lit, previewAlpha: Float = 1f) {
    val gap = 3.dp.toPx()
    val groupGap = 10.dp.toPx()
    val cell = (size.width - gap * 8 - groupGap) / 10
    val radius = CornerRadius(size.height / 2)
    val off = color.copy(alpha = .14f)
    // Above 10 the bar simply stays full; the number carries the rest. Between whole values (while
    // animating or draining) the edge cell fills partially, so the bar moves rather than blinks.
    for (i in 0 until 10) {
        val x = i * (cell + gap) + if (i >= 5) groupGap - gap else 0f
        drawRoundRect(off, Offset(x, 0f), Size(cell, size.height), radius)
        val ahead = (preview - i).coerceIn(0f, 1f)
        if (ahead > 0f) drawRoundRect(color, Offset(x, 0f), Size(maxOf(cell * ahead, size.height), size.height), radius,
            alpha = minOf(1f, ahead * 2f) * previewAlpha)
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
        scope.launch { flash.snapTo(0f); flash.animateTo(1f, tween(TAP_RIPPLE_MS, easing = LinearEasing)) }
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
        // Each tap answers in the seat's own light: energy gathers into a bright point at the finger,
        // then releases as a ripple with a sharp leading edge and a soft tail. Adding sends it outward;
        // removing draws it in to the finger. It is not clipped to this half.
        val p = flash.value
        if (p > 0f && p < 1f) drawTapRipple(flashAt ?: center, p, up, color)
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

private const val TAP_RIPPLE_MS = 950
/** The first part of a tap's ripple, while energy gathers at the finger. */
private const val GATHER = .14f

/** See [EnergyHalf]: a tap's gather-and-release ripple at progress [p]. */
private fun DrawScope.drawTapRipple(origin: Offset, p: Float, outward: Boolean, color: Color) {
    val hot = lerp(color, Color.White, .55f)
    val point = 22.dp.toPx()
    if (p < GATHER) {
        // Anticipation: a small, intense point tightening at the touch.
        val g = p / GATHER
        val r = point * (1.3f - .5f * g)
        drawCircle(Brush.radialGradient(listOf(hot.copy(alpha = .9f * g), color.copy(alpha = .5f * g), Color.Transparent), origin, r), r, origin)
        return
    }
    // Release: the ring travels, its leading edge sharp and its tail fading behind it.
    val e = Release.transform((p - GATHER) / (1f - GATHER))
    val far = size.maxDimension * 1.05f
    val fade = (1f - e) * (1f - e)
    // The gathered point blossoms away as the ring leaves.
    if (e < .4f) {
        val r = point * (.8f + 1.6f * e)
        drawCircle(Brush.radialGradient(listOf(hot.copy(alpha = .9f * (1f - e / .4f)), Color.Transparent), origin, r), r, origin)
    }
    val tail = size.maxDimension * .28f
    if (outward) {
        val r = point * .8f + (far - point * .8f) * e
        val stops = arrayOf(((r - tail) / r).coerceAtLeast(0f) to color.copy(alpha = 0f),
            .86f to color.copy(alpha = .3f * fade), .975f to hot.copy(alpha = .95f * fade), .99f to hot.copy(alpha = .95f * fade), 1f to hot.copy(alpha = 0f))
        drawCircle(Brush.radialGradient(colorStops = stops, center = origin, radius = r), r, origin)
    } else {
        // Inward: the leading edge is the inner one, closing on the finger; the tail trails outside it.
        val r = (far - (far - point * .8f) * e).coerceAtLeast(1f)
        val outer = r + tail
        val inner = r / outer
        val stops = arrayOf((inner - .01f).coerceAtLeast(0f) to hot.copy(alpha = 0f), inner to hot.copy(alpha = .95f * fade),
            (inner + .01f) to hot.copy(alpha = .95f * fade), (inner + (1f - inner) * .15f) to color.copy(alpha = .3f * fade),
            1f to color.copy(alpha = 0f))
        drawCircle(Brush.radialGradient(colorStops = stops, center = origin, radius = outer), outer, origin)
    }
}

/** The hub is drawn as a thin notch; its touch area is taller, so it stays an easy 48dp target. */
private val HUB_WIDTH = 76.dp
private val HUB_HEIGHT = 40.dp
private val HUB_TOUCH_HEIGHT = 48.dp

@Composable
private fun Hub(open: Boolean, updateReady: Boolean, modifier: Modifier, onClick: () -> Unit) {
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
        .semantics { contentDescription = if (open) "Close menu" else if (updateReady) "Open menu, update available" else "Open menu" },
        contentAlignment = Alignment.Center) {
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
    // A small spark on the pill's corner says an update is waiting in the menu.
    val dot by animateFloatAsState(if (updateReady && !open) 1f else 0f, fastSpatial(), label = "update dot")
    if (dot > 0f) Box(Modifier.align(Alignment.Center).offset(x = HUB_WIDTH / 2 - 6.dp, y = -HUB_HEIGHT / 2 + 4.dp)
        .size(12.dp).graphicsLayer { scaleX = dot; scaleY = dot }.clip(RoundedCornerShape(50)).background(Panel).padding(2.dp)
        .clip(RoundedCornerShape(50)).background(SEAT_CORE[0]))
    }
}

/** The shared actions, New game and Setup, as one card below the hub. */
@Composable
private fun BoxScope.Menu(session: TrackerSession, update: AppUpdate?) {
    val open = session.menuOpen
    AnimatedVisibility(open, Modifier.matchParentSize(), enter = fadeIn(tween(180)), exit = fadeOut(tween(160))) {
    Box(Modifier.fillMaxSize()) {
    var confirming by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(32.dp)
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
                        Text("Everyone goes back to 0. This can't be undone.", color = InkSecondary,
                            fontSize = 15.sp, lineHeight = 21.sp)
                        Spacer(Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            PillButton("Cancel", Tonal, Ink, Modifier.weight(1f).heightIn(min = 56.dp), RoundedCornerShape(28.dp, 8.dp, 8.dp, 28.dp)) { confirming = false }
                            PillButton("Reset all", Danger, Color.White, Modifier.weight(1f).heightIn(min = 56.dp).testTag("confirm-new"),
                                RoundedCornerShape(8.dp, 28.dp, 28.dp, 8.dp)) { session.newGame() }
                        }
                    }
                } else {
                    // Plain words, no icons: two actions need no pictures to be told apart. They share a
                    // connected button group.
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            PillButton("New game", Tonal, Ink, Modifier.weight(1f).heightIn(min = 60.dp).testTag("menu-new"),
                                RoundedCornerShape(30.dp, 8.dp, 8.dp, 30.dp)) { confirming = true }
                            PillButton("Setup", Tonal, Ink, Modifier.weight(1f).heightIn(min = 60.dp).testTag("setup"),
                                RoundedCornerShape(8.dp, 30.dp, 30.dp, 8.dp)) { session.showSetup(true) }
                        }
                        if (update != null) UpdateRow(update)
                    }
                }
            }
        }
    }
    }
    }
}

/**
 * Offers a newer version. Choosing it downloads and installs it, showing how far along it is;
 * installing restarts the app, so it says that counts start again at 0.
 */
@Composable
private fun UpdateRow(update: AppUpdate) {
    val enabled = update.working == null
    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).clip(RoundedCornerShape(30.dp)).background(Raised).testTag("menu-update")
        .clickable(enabled = enabled, role = Role.Button, onClickLabel = "Install update") { update.install() }
        .padding(horizontal = 18.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(10.dp).clip(RoundedCornerShape(50)).background(SEAT_CORE[0]))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(update.working ?: "Update to ${update.version}",
                fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Ink)
            Text(update.problem ?: "The app restarts and counts go back to 0.", fontSize = 12.sp, lineHeight = 16.sp,
                color = if (update.problem != null) Danger else Muted)
        }
    }
}

/**
 * A small button beside Setup's title: Check for updates, or Update once a newer version has been
 * found. Its visible pill is compact; the touch area stays 48dp tall.
 */
@Composable
private fun UpdateButton(updates: AppUpdates) {
    val update = updates.available
    val label = when {
        update != null -> update.working ?: "Update to ${update.version}"
        updates.busy -> "Checking…"
        else -> "Check for updates"
    }
    val ready = update != null
    val enabled = !updates.busy && update?.working == null
    val press = remember { MutableInteractionSource() }
    val pressed by press.collectIsPressedAsState()
    val squeeze by animateFloatAsState(if (pressed) .94f else 1f, fastSpatial(), label = "update press")
    val fill by animateColorAsState(if (ready) SEAT_CORE[0] else Tonal, fastEffects(), label = "update fill")
    val text by animateColorAsState(if (ready) Panel else Ink, fastEffects(), label = "update label")
    Box(Modifier.heightIn(min = 48.dp).testTag(if (ready) "setup-update" else "check-updates")
        .clickable(press, null, enabled = enabled, role = Role.Button) { if (update != null) update.install() else updates.check() },
        contentAlignment = Alignment.Center) {
        Box(Modifier.graphicsLayer { scaleX = squeeze; scaleY = squeeze }.heightIn(min = 34.dp)
            .clip(RoundedCornerShape(if (pressed) 12.dp else 17.dp)).background(fill)
            .padding(horizontal = 14.dp, vertical = 7.dp), contentAlignment = Alignment.Center) {
            // With very large text the label wraps onto a second line rather than being cut off.
            BasicText(label, style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center),
                color = { text.copy(alpha = if (enabled || ready) 1f else .6f) }, maxLines = 2,
                autoSize = TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = 13.sp, stepSize = .5.sp))
        }
    }
}

/** One line under the title, only when there is something to say about updates. */
private fun updateNote(updates: AppUpdates): Pair<String, Boolean>? {
    val update = updates.available
    return when {
        update?.problem != null -> update.problem to true
        update != null -> "The app restarts to update, and counts go back to 0." to false
        updates.busy -> null
        updates.status == "Up to date" -> "Version ${updates.installed} is up to date." to false
        updates.status != null && updates.status != "Checking…" -> updates.status to true
        else -> null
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
private fun BoxScope.SetupSheet(session: TrackerSession, availableHeight: Dp, updates: AppUpdates?) {
    val open = session.setupOpen
    AnimatedVisibility(open, Modifier.matchParentSize(), enter = fadeIn(tween(220)), exit = fadeOut(tween(200, 60))) {
    Box(Modifier.fillMaxSize()) {
    val shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp)
    // The sheet rises from the bottom edge and settles without bouncing.
    Column(Modifier.align(Alignment.BottomCenter).animateEnterExit(
            enter = slideInVertically(spring(dampingRatio = .9f, stiffness = 380f)) { it },
            exit = slideOutVertically(tween(240, easing = FastOutLinearInEasing)) { it })
        .widthIn(max = 480.dp).fillMaxWidth()
        .heightIn(max = (availableHeight * .9f).coerceAtLeast(160.dp)).clip(shape).background(Surface)
        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
        // The sheet takes its own touches: a tap on its title or margins must not fall through to the
        // scrim behind it and close Setup.
        .pointerInput(Unit) { detectTapGestures { } }
        .semantics { paneTitle = "Setup" }) {
        // No close button or drag handle: Done, a tap outside and Back all close it.
        Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 14.dp, top = 14.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            // The title never wraps; the button takes what is left and shrinks its label to fit.
            Text("Setup", Modifier.padding(top = 8.dp, bottom = 6.dp).semantics { heading() },
                fontSize = 26.sp, fontWeight = FontWeight.Bold, color = Ink, letterSpacing = (-0.02).em, maxLines = 1, softWrap = false)
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) { if (updates != null) UpdateButton(updates) }
        }
        val note = updates?.let { updateNote(it) }
        AnimatedVisibility(note != null, enter = fadeIn(tween(180)) + expandVertically(defaultSpatial()),
            exit = fadeOut(tween(120)) + shrinkVertically(tween(200, easing = Ease))) {
            // Keeps the last note while it folds away.
            var shown by remember { mutableStateOf(note) }
            if (note != null) shown = note
            shown?.let { (message, problem) ->
                Text(message, Modifier.padding(start = 24.dp, end = 24.dp, bottom = 4.dp).testTag("update-status")
                    .semantics { liveRegion = LiveRegionMode.Polite },
                    fontSize = 12.sp, lineHeight = 16.sp, color = if (problem) Danger else Muted)
            }
        }
        Box(Modifier.weight(1f, fill = false)) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Section("Allow energy above 10", "For decks that can hold extra energy. Counts stop at 9,999.") {
                // The extra seats unfold below the first two and the sheet grows with them, so Done
                // glides rather than jumps.
                Column(Modifier.animateContentSize(defaultSpatial())) {
                    val count = session.board.preferences.count
                    repeat(4) { id ->
                        AnimatedVisibility(id < count, enter = fadeIn(tween(220, 60)) + expandVertically(defaultSpatial()),
                            exit = fadeOut(tween(120)) + shrinkVertically(tween(220, easing = Ease))) {
                            PlayerSettings(session, id, segment(id, maxOf(count, id + 1), 20.dp), Modifier.padding(top = if (id == 0) 0.dp else 3.dp))
                        }
                    }
                }
            }
            Section("Players") {
                // An Expressive connected button group: the chosen option fills and rounds fully, the
                // other keeps its inner corners tight against it.
                Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    listOf(2, 4).forEachIndexed { index, count ->
                        val selected = session.board.preferences.count == count
                        val inner by animateDpAsState(if (selected) 24.dp else 6.dp, fastSpatial(), label = "group shape")
                        val fill by animateColorAsState(if (selected) Ink else Tonal, fastEffects(), label = "group fill")
                        val label by animateColorAsState(if (selected) Panel else Ink, fastEffects(), label = "group label")
                        val shape = if (index == 0) RoundedCornerShape(24.dp, inner, inner, 24.dp) else RoundedCornerShape(inner, 24.dp, 24.dp, inner)
                        Box(Modifier.weight(1f).heightIn(min = 48.dp).clip(shape).background(fill)
                            .testTag("count-$count")
                            .selectable(selected, role = Role.RadioButton) { session.setCount(count) }, contentAlignment = Alignment.Center) {
                            // With very large text the label shrinks to fit rather than breaking a word.
                            BasicText("$count players", Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                style = TextStyle(fontWeight = FontWeight.Bold, fontSize = 15.sp, textAlign = TextAlign.Center),
                                color = { label }, maxLines = 1,
                                autoSize = TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = 15.sp, stepSize = .5.sp))
                        }
                    }
                }
            }
        }
        // Fades the cut-off row so the list reads as scrollable.
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(24.dp)
            .background(Brush.verticalGradient(listOf(Surface.copy(alpha = 0f), Surface))))
        }
        Box(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 12.dp)) {
            PillButton("Done", Ink, Panel, Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("done")) { session.showSetup(false) }
        }
    }
    }
    }
}

@Composable
private fun Section(title: String, footnote: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, Modifier.padding(horizontal = 8.dp).semantics { heading() }, fontSize = 15.sp,
            fontWeight = FontWeight.Bold, color = Ink)
        content()
        if (footnote != null) Text(footnote, Modifier.padding(horizontal = 8.dp), fontSize = 12.sp, color = Muted, lineHeight = 16.sp)
    }
}

/**
 * One compact row per seat on the sheet's grey, with a swatch of the seat's energy. Its switch lights up
 * in that energy when on: colour appears only where energy is.
 */
@Composable
private fun PlayerSettings(session: TrackerSession, id: Int, shape: Shape, modifier: Modifier = Modifier) {
    val player = session.board.player(id)
    val seat = seatName(id, maxOf(session.board.preferences.count, id + 1))
    val enabled = player.energy <= 10
    Row(modifier.fillMaxWidth().clip(shape).background(Raised).testTag("limit-$id")
        .toggleable(player.preference.allowAbove10, enabled = enabled, role = Role.Switch) { session.setLimit(id, it) }
        .semantics { contentDescription = "Allow energy above 10 for $seat" }
        .heightIn(min = 56.dp).padding(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(28.dp).clip(RoundedCornerShape(50))
            .background(Brush.linearGradient(listOf(SEAT_GLOW[id], SEAT_MEET[id], SEAT_CORE[id]), Offset.Zero, Offset.Infinite)))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            // One text, so with large type it wraps between words rather than inside the colour's name.
            Text(buildAnnotatedString {
                append(seat)
                append("  ")
                withStyle(SpanStyle(fontSize = 13.sp, fontWeight = FontWeight.Medium, color = Muted)) { append(SEAT_COLOR_NAMES[id]) }
            }, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Ink)
            if (!enabled) Text("Lower energy to 10 before switching off.", fontSize = 12.sp, color = InkSecondary, lineHeight = 16.sp)
        }
        Toggle(player.preference.allowAbove10, enabled, id)
    }
}

/**
 * A Material 3 switch: off, an outlined track with a small outlined thumb; on, a filled track with a
 * larger white thumb. The thumb travels and grows on a bouncy spring.
 */
@Composable
private fun Toggle(checked: Boolean, enabled: Boolean, seat: Int) {
    val t by animateFloatAsState(if (checked) 1f else 0f, fastSpatial(), label = "toggle")
    Canvas(Modifier.size(52.dp, 32.dp).graphicsLayer { alpha = if (enabled) 1f else .38f }) {
        val r = size.height / 2
        val on = t.coerceIn(0f, 1f)
        drawRoundRect(Track, cornerRadius = CornerRadius(r))
        // On, the track fills with the seat's energy, core under the thumb's far side.
        if (on > 0f) drawRoundRect(Brush.horizontalGradient(listOf(SEAT_GLOW[seat], SEAT_MEET[seat], SEAT_CORE[seat])),
            cornerRadius = CornerRadius(r), alpha = on)
        if (on < 1f) drawRoundRect(Outline, cornerRadius = CornerRadius(r), alpha = 1f - on,
            style = Stroke(2.dp.toPx()))
        val thumb = (8.dp + 4.dp * t).toPx()
        val x = r + (size.width - 2 * r) * t
        drawCircle(lerp(Outline, Panel, on), thumb, Offset(x, r))
    }
}
