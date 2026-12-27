package dev.arcdesk.app

import android.view.KeyEvent
import dev.arcdesk.app.input.Key
import dev.arcdesk.app.media.VideoTarget
import dev.arcdesk.core.term.Mods
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The trackpad and keyboard on a video screen (execution plan 9.3): what the player is asked to do. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class VideoTargetTest {
    private val calls = mutableListOf<String>()
    private val target = VideoTarget(1920, 1080, object : VideoTarget.Control {
        override fun togglePause() { calls += "pause" }
        override fun seekBy(ms: Int) { calls += "seek $ms" }
        override fun seekToFraction(f: Double) { calls += "to $f" }
        override fun toggleMute() { calls += "mute" }
    })

    private fun press(code: Int, repeat: Int = 0): Boolean {
        val handled = target.key(Key(code, 0, 0, Mods(), down = true, repeat = repeat))
        target.key(Key(code, 0, 0, Mods(), down = false))
        return handled
    }

    @Test fun aClickPlaysAndPauses() {
        target.pointer(500, 500, 0)
        target.pointer(500, 500, 1)
        target.pointer(520, 500, 1)                  // held: once
        target.pointer(520, 500, 0)
        target.pointer(600, 500, 1)
        assertEquals(listOf("pause", "pause"), calls)
    }

    @Test fun keysAreAVideoPlayers() {
        press(KeyEvent.KEYCODE_SPACE)
        press(KeyEvent.KEYCODE_SPACE, repeat = 1)       // a held Space doesn't flicker
        press(KeyEvent.KEYCODE_K)
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        press(KeyEvent.KEYCODE_DPAD_LEFT)
        press(KeyEvent.KEYCODE_L)
        press(KeyEvent.KEYCODE_J)
        press(KeyEvent.KEYCODE_MOVE_HOME)
        press(KeyEvent.KEYCODE_5)
        press(KeyEvent.KEYCODE_M)
        assertEquals(listOf("pause", "pause", "seek 5000", "seek -5000", "seek 10000", "seek -10000", "to 0.0", "to 0.5", "mute"), calls)
    }

    @Test fun theWheelSeeks() {
        target.scroll(-2, 0, 0)                      // down: forward
        target.scroll(1, 0, 0)
        assertEquals(listOf("seek 10000", "seek -5000"), calls)
    }

    @Test fun thePhonesKeysStayThePhones() {
        assertFalse(press(KeyEvent.KEYCODE_BACK))
        assertFalse(press(KeyEvent.KEYCODE_VOLUME_UP))   // the phone's volume is the video's
        assertTrue(press(KeyEvent.KEYCODE_A))
        target.text("hi")
        assertEquals(emptyList<String>(), calls)
        assertEquals(1920 to 1080, target.size)
    }
}
