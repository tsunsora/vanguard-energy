package app.vanguard.energy

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private class UiStore : PreferenceStore {
    var value: String? = null
    override fun read() = value
    override fun write(value: String): Boolean { this.value = value; return true }
}

/** Screenshots land in shared/build/ui-screenshots for visual review. */
@OptIn(ExperimentalTestApi::class)
class EnergyAppUiTest {
    private val scale = 2f
    private fun ComposeUiTest.capture(name: String) {
        waitForIdle()
        val bitmap = onRoot().captureToImage().asSkiaBitmap()
        val png = Image.makeFromBitmap(bitmap).encodeToData(EncodedImageFormat.PNG)!!.bytes
        File("build/ui-screenshots").resolve("$name.png").apply { parentFile.mkdirs() }.writeBytes(png)
    }
    private fun ComposeUiTest.energy(id: Int) =
        onNodeWithTag("energy-$id").fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single()
    /** +3 is a long press on the upper half; the accessibility action takes the same path as a hold. */
    private fun ComposeUiTest.charge(id: Int) =
        onNodeWithTag("add-$id").performSemanticsAction(SemanticsActions.OnLongClick)
    private fun ComposeUiTest.show(session: TrackerSession, width: Int = 390, height: Int = 844, fontScale: Float = 1f,
        opened: Boolean = true, updates: () -> AppUpdates? = { null }) {
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(scale, fontScale)) {
                Box(Modifier.size(width.dp, height.dp)) { EnergyApp(session, updates()) }
            }
        }
        // Tests begin once the opening animation has played, unless they are about it.
        if (opened) waitForIdle()
    }

    @Test fun opensFromTheLaunchMarkOncePerLaunch() = runDesktopComposeUiTest(390 * 2, 844 * 2) {
        val session = TrackerSession(UiStore()).apply { setCount(4); adjust(0, 6) }
        mainClock.autoAdvance = false
        show(session, opened = false)
        capture("0a-opening-mark")
        // Touches are live from the first frame.
        onNodeWithTag("add-1").performTouchInput { click(center) }
        mainClock.advanceTimeBy(190); capture("0b-opening-gather")
        mainClock.advanceTimeBy(190); capture("0c-opening-surge")
        mainClock.advanceTimeBy(260); capture("0d-opening-settle")
        mainClock.autoAdvance = true
        waitForIdle()
        capture("0e-opened")
        assertEquals("Player 2: 1 energy", energy(1))
        assertEquals(true, session.introShown)
    }

    @Test fun holdStillChargesAfterLeavingTheLimit() = runDesktopComposeUiTest(390 * 2, 844 * 2) {
        // The seat first appears full, where a hold on the upper half has nothing to charge.
        val session = TrackerSession(UiStore()).apply { adjust(1, 10) }
        show(session)
        repeat(4) { onNodeWithTag("remove-1").performTouchInput { click(center) } }
        assertEquals("Player 2: 6 energy", energy(1))
        mainClock.autoAdvance = false
        onNodeWithTag("add-1").performTouchInput { down(center) }
        mainClock.advanceTimeBy(700)
        onNodeWithTag("add-1").performTouchInput { up() }
        mainClock.autoAdvance = true
        assertEquals("Player 2: 9 energy", energy(1))
    }

    @Test fun tappingSetupItselfDoesNotCloseIt() = runDesktopComposeUiTest(390 * 2, 844 * 2) {
        val session = TrackerSession(UiStore())
        show(session)
        onNodeWithTag("menu").performClick()
        onNodeWithTag("setup").performClick()
        onNodeWithText("Setup").performTouchInput { click(center) }
        waitForIdle()
        assertEquals(true, session.setupOpen)
        // Outside the sheet still closes it.
        onRoot().performTouchInput { click(androidx.compose.ui.geometry.Offset(width / 2f, 40f)) }
        waitForIdle()
        assertEquals(false, session.setupOpen)
    }

    /** Frame-by-frame record of a +3 hold, for checking by eye or by script; set ENERGY_FILM=1 to write it. */
    @Test fun filmChargeHold() = runDesktopComposeUiTest(390 * 2, 844 * 2) {
        if (System.getenv("ENERGY_FILM") == null) return@runDesktopComposeUiTest
        val session = TrackerSession(UiStore()).apply { adjust(1, 4) }
        show(session)
        mainClock.autoAdvance = false
        onNodeWithTag("add-1").performTouchInput { down(center) }
        for (frame in 0 until 90) {
            if (frame == 62) onNodeWithTag("add-1").performTouchInput { up() }
            capture("film/%03d".format(frame))
            mainClock.advanceTimeBy(16)
        }
        mainClock.autoAdvance = true
    }

    /** Six quick +1 taps then six quick -1 taps, about seven a second, recorded frame by frame. */
    @Test fun filmRapidTaps() = runDesktopComposeUiTest(390 * 2, 844 * 2) {
        if (System.getenv("ENERGY_FILM") == null) return@runDesktopComposeUiTest
        val session = TrackerSession(UiStore()).apply { adjust(1, 2) }
        show(session)
        mainClock.autoAdvance = false
        var frame = 0
        fun film(frames: Int) = repeat(frames) { capture("film-taps/%03d".format(frame++)); mainClock.advanceTimeBy(16) }
        repeat(6) { onNodeWithTag("add-1").performTouchInput { click(center) }; film(9) }
        film(20)
        repeat(6) { onNodeWithTag("remove-1").performTouchInput { click(center) }; film(9) }
        film(40)
        mainClock.autoAdvance = true
        assertEquals("Player 2: 2 energy", energy(1))
    }

    @Test fun filmResetHold() = runDesktopComposeUiTest(390 * 2, 844 * 2) {
        if (System.getenv("ENERGY_FILM") == null) return@runDesktopComposeUiTest
        val session = TrackerSession(UiStore()).apply { adjust(1, 7) }
        show(session)
        mainClock.autoAdvance = false
        onNodeWithTag("remove-1").performTouchInput { down(center) }
        for (frame in 0 until 110) {
            if (frame == 80) onNodeWithTag("remove-1").performTouchInput { up() }
            capture("film-reset/%03d".format(frame))
            mainClock.advanceTimeBy(16)
        }
        mainClock.autoAdvance = true
    }

    /** The light only ever rises through a +3, with no drop as it lands or as another hold follows at once. */
    @Test fun chargeLightNeverFallsBack() = runDesktopComposeUiTest(390 * 2, 844 * 2) {
        val session = TrackerSession(UiStore()).apply { adjust(1, 2) }
        show(session)
        mainClock.autoAdvance = false
        // How much colour is in a column of player 2's seat, left of the count and cells.
        fun light(): Int {
            val bitmap = onNodeWithTag("player-1").captureToImage().asSkiaBitmap()
            return (0 until bitmap.height step 2).sumOf { y ->
                val c = bitmap.getColor(bitmap.width / 16, y)
                val rgb = listOf(c shr 16 and 255, c shr 8 and 255, c and 255)
                rgb.max() - rgb.min()
            }
        }
        var last = light()
        fun watch(frames: Int) = repeat(frames) { frame ->
            mainClock.advanceTimeBy(16)
            val now = light()
            assertTrue(now >= last - last / 100, "the light fell from $last to $now, $frame frames on, at ${energy(1)}")
            last = now
        }
        repeat(2) {
            // On the right, so the touch ripple stays clear of the column being watched.
            onNodeWithTag("add-1").performTouchInput { down(centerRight - Offset(20f, 0f)) }
            watch(34)
            onNodeWithTag("add-1").performTouchInput { up() }
            watch(3)
        }
        watch(60)
        mainClock.autoAdvance = true
        assertEquals("Player 2: 8 energy", energy(1))
    }

    @Test fun holdsHandOffWithoutJumping() = runDesktopComposeUiTest(390 * 2, 844 * 2) {
        val session = TrackerSession(UiStore()).apply { adjust(1, 5) }
        show(session)
        mainClock.autoAdvance = false
        // +3: the preview gathers, then the real light rises into it.
        onNodeWithTag("add-1").performTouchInput { down(center) }
        mainClock.advanceTimeBy(450); capture("16a-charge-holding")
        mainClock.advanceTimeBy(200)
        onNodeWithTag("add-1").performTouchInput { up() }
        mainClock.advanceTimeBy(32); capture("16b-charge-landed")
        mainClock.advanceTimeBy(220); capture("16c-charge-settling")
        mainClock.advanceTimeBy(2_000)
        assertEquals("Player 2: 8 energy", energy(1))
        // Reset: drained while held, then it carries on down to 0 rather than flashing back.
        onNodeWithTag("remove-1").performTouchInput { down(center) }
        mainClock.advanceTimeBy(800); capture("16d-reset-holding")
        mainClock.advanceTimeBy(250)
        onNodeWithTag("remove-1").performTouchInput { up() }
        mainClock.advanceTimeBy(32); capture("16e-reset-landed")
        mainClock.advanceTimeBy(2_000)
        mainClock.autoAdvance = true
        assertEquals("Player 2: 0 energy", energy(1))
    }

    @Test fun tapsGatherThenRippleTheWayTheyMove() = runDesktopComposeUiTest(390 * 2, 844 * 2) {
        val session = TrackerSession(UiStore()).apply { adjust(1, 4) }
        show(session)
        mainClock.autoAdvance = false
        onNodeWithTag("add-1").performTouchInput { click(center) }
        mainClock.advanceTimeBy(80); capture("15a-tap-gather")
        mainClock.advanceTimeBy(220); capture("15b-tap-ripple-out")
        mainClock.advanceTimeBy(2_000)
        onNodeWithTag("remove-1").performTouchInput { click(center) }
        mainClock.advanceTimeBy(380); capture("15c-tap-ripple-in")
        mainClock.autoAdvance = true
        assertEquals("Player 2: 4 energy", energy(1))
    }

    @Test fun reachingTenRunsLightUpBothSidesOnce() = runDesktopComposeUiTest(390 * 2, 844 * 2) {
        val session = TrackerSession(UiStore()).apply { adjust(0, 9); adjust(1, 9) }
        show(session)
        mainClock.autoAdvance = false
        onNodeWithTag("add-1").performSemanticsAction(SemanticsActions.OnClick)
        mainClock.advanceTimeBy(250); capture("8a-glow-rising")
        mainClock.advanceTimeBy(450); capture("8b-glow-meeting")
        mainClock.advanceTimeBy(3_000); capture("8c-glow-settled")
        mainClock.autoAdvance = true
        assertEquals("Player 2: 10 energy", energy(1))
    }

    @Test fun setupChecksForUpdatesAndSaysWhatItFound() = runDesktopComposeUiTest(390 * 2, 844 * 2) {
        val session = TrackerSession(UiStore())
        var state by mutableStateOf(AppUpdates("1.7.3", null, false, null) {})
        var checks = 0
        fun publish(status: String?, busy: Boolean, available: AppUpdate? = null) {
            state = AppUpdates("1.7.3", status, busy, available) { checks++; publish("Checking…", true) }
        }
        publish(null, false)
        show(session) { state }
        onNodeWithTag("menu").performClick()
        onNodeWithTag("setup").performClick()
        onNodeWithText("Check for updates").assertExists()
        onNodeWithTag("check-updates").performClick()
        assertEquals(1, checks)
        onNodeWithTag("check-updates").performClick() // Already checking: ignored.
        assertEquals(1, checks)
        publish("Up to date", false)
        onNodeWithText("Version 1.7.3 is up to date.").assertExists()
        capture("12b-setup-up-to-date")
        publish("Couldn't reach GitHub. Check the connection.", false)
        onNodeWithText("Couldn't reach GitHub. Check the connection.").assertExists()
        capture("13-setup-update-failed")
        var installs = 0
        publish(null, false, AppUpdate("1.8.0", null, null) { installs++ })
        onNodeWithTag("setup-update").performClick()
        assertEquals(1, installs)
        capture("14-setup-update-ready")
    }

    @Test fun newerVersionDownloadsAndInstallsFromTheMenu() = runDesktopComposeUiTest(390 * 2, 844 * 2) {
        val session = TrackerSession(UiStore())
        var installs = 0
        var offered by mutableStateOf<AppUpdate?>(null)
        fun offer(working: String?, problem: String? = null) { offered = AppUpdate("1.8.0", working, problem) { installs++; offer("Downloading 40%") } }
        offer(null)
        show(session) { AppUpdates("1.7.3", null, false, offered) {} }
        onNodeWithContentDescription("Open menu, update available").assertExists()
        capture("11-update-dot")
        onNodeWithTag("menu").performClick()
        onNodeWithText("Update to 1.8.0").assertExists()
        capture("12-update-menu")
        onNodeWithTag("menu-update").performClick()
        assertEquals(1, installs)
        onNodeWithText("Downloading 40%").assertExists()
        capture("12a-update-downloading")
        // While it is working, a second tap does nothing.
        onNodeWithTag("menu-update").performClick()
        assertEquals(1, installs)
        offer("Installing…")
        onNodeWithText("Installing…").assertExists()
        // A failure is said in place of the reminder, and the update can be tried again.
        offer(null, "The download of 1.8.0 didn't match its checksum. Try again.")
        onNodeWithText("The download of 1.8.0 didn't match its checksum. Try again.").assertExists()
        onNodeWithTag("menu-update").performClick()
        assertEquals(2, installs)
    }

    @Test fun playMenuAndSetup() = runDesktopComposeUiTest(390 * 2, 844 * 2) {
        val session = TrackerSession(UiStore())
        show(session)
        capture("1-fresh")
        charge(1)
        onNodeWithTag("add-1").performTouchInput { click() }
        onNodeWithTag("add-1").performTouchInput { click() }
        charge(0)
        onNodeWithTag("add-0").performTouchInput { click() }
        onNodeWithTag("add-0").performTouchInput { click() }
        onNodeWithTag("add-0").performTouchInput { click() }
        assertEquals("Player 2: 5 energy", energy(1))
        assertEquals("Player 1: 6 energy", energy(0))
        capture("2-mid-game-delta")

        mainClock.autoAdvance = false
        onNodeWithTag("remove-1").performTouchInput { down(center) }
        mainClock.advanceTimeBy(520)
        capture("3-holding-reset")
        mainClock.advanceTimeBy(600)
        onNodeWithTag("remove-1").performTouchInput { up() }
        assertEquals("Player 2: 0 energy", energy(1))
        mainClock.advanceTimeBy(2_000)
        // Holding the upper half charges +3, with the same timing as a reset.
        onNodeWithTag("add-1").performTouchInput { down(center) }
        mainClock.advanceTimeBy(320)
        capture("3c-holding-charge")
        mainClock.advanceTimeBy(400)
        onNodeWithTag("add-1").performTouchInput { up() }
        assertEquals("Player 2: 3 energy", energy(1))
        mainClock.autoAdvance = true
        onNodeWithTag("remove-1").performTouchInput { click() }

        onNodeWithTag("menu").performClick()
        capture("4-menu")
        onNodeWithTag("menu-undo").assertDoesNotExist()
        // The board is hidden from accessibility while the menu is open, so read the model here.
        assertEquals(listOf(6, 2, 0, 0), session.board.energies)

        // Cancel leaves the counts alone; Reset all clears them and closes the menu.
        onNodeWithTag("menu-new").performClick()
        capture("5-new-game-confirm")
        onNodeWithText("Cancel").performClick()
        assertEquals(listOf(6, 2, 0, 0), session.board.energies)
        onNodeWithTag("menu-new").performClick()
        onNodeWithTag("confirm-new").performClick()
        assertEquals("Player 1: 0 energy", energy(0))
        assertEquals("Player 2: 0 energy", energy(1))
        onNodeWithTag("add-0").performTouchInput { click() }

        onNodeWithTag("menu").performClick()
        onNodeWithTag("setup").performClick()
        capture("6-setup")
        onNodeWithTag("count-4").performClick()
        onNodeWithTag("done").performClick()
        assertEquals("Player 1: 1 energy", energy(0))

        charge(2); charge(2)
        charge(2); onNodeWithTag("add-2").performTouchInput { click() }
        mainClock.autoAdvance = false
        onNodeWithTag("add-2").performTouchInput { click() }
        mainClock.advanceTimeBy(200)
        capture("7-four-players-at-limit")
        mainClock.autoAdvance = true
        assertEquals(1, session.limitBumps[2])
    }

    @Test fun largeTextAndHugeCountsFit() = runDesktopComposeUiTest(320 * 2, 640 * 2) {
        val session = TrackerSession(UiStore()).apply {
            setCount(4); adjust(0, 10); adjust(1, 10)
            setLimit(2, true); adjust(2, 9999); setLimit(3, true); adjust(3, 159)
            setName(1, "Aichi Sendou the Vanguard")
        }
        show(session, 320, 640, fontScale = 2f) { AppUpdates("1.7.3", null, false, null) {} }
        for (id in 0..3) {
            val counter = onNodeWithTag("energy-$id").fetchSemanticsNode().boundsInRoot
            val zone = onNodeWithTag("player-$id").fetchSemanticsNode().boundsInRoot
            assert(zone.contains(counter.topLeft) && zone.contains(counter.bottomRight)) { "Player $id counter leaves its zone" }
        }
        capture("9-large-text")
        onNodeWithTag("menu").performClick()
        onNodeWithTag("setup").performClick()
        capture("10-setup-large-text")
    }

    @Test fun keyboardHoldIsCancelledWhenFocusMoves() = runDesktopComposeUiTest(390 * 2, 844 * 2) {
        val session = TrackerSession(UiStore()).apply { adjust(1, 3) }
        show(session)
        val remove = onNodeWithTag("remove-1")
        remove.performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        remove.performKeyInput { keyDown(Key.Enter); keyUp(Key.Enter) }
        assertEquals("Player 2: 2 energy", energy(1))
        // Holding animates a ring; with the clock paused, moving focus must cancel the hold.
        mainClock.autoAdvance = false
        remove.performKeyInput { keyDown(Key.Spacebar) }
        onNodeWithTag("add-1").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        mainClock.advanceTimeBy(1_150)
        onNodeWithTag("add-1").performKeyInput { keyUp(Key.Spacebar) }
        mainClock.autoAdvance = true
        assertEquals("Player 2: 2 energy", energy(1))
    }
}
