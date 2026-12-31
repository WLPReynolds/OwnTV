package tv.own.owntv.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import tv.own.owntv.player.BackHoldResult.FIRE
import tv.own.owntv.player.BackHoldResult.PASS
import tv.own.owntv.player.BackHoldResult.START
import tv.own.owntv.player.BackHoldResult.SWALLOW

class BackHoldTest {
    private val t = BackHoldTracker()

    @Test
    fun `the device's own remote keeps its 600 ms and a release never acts by itself`() {
        assertEquals(600L, t.holdMs(hdmi = false))
        assertEquals(START, t.onDown(hdmi = false, armed = true, atMs = 0))
        assertEquals(PASS, t.onDown(hdmi = false, armed = true, atMs = 50)) // key repeat
        assertEquals(PASS, t.onUp(hdmi = false, atMs = 590))
    }

    @Test
    fun `own remote - the release after a hold is dropped, the next Back is an ordinary one`() {
        t.onDown(hdmi = false, armed = true, atMs = 0)
        t.onHeld(hdmi = false)
        assertEquals(SWALLOW, t.onUp(hdmi = false, atMs = 800))
        assertEquals(PASS, t.onDown(hdmi = false, armed = false, atMs = 900))
        assertEquals(PASS, t.onUp(hdmi = false, atMs = 950))
    }

    @Test
    fun `HDMI - a hold is reached before Android lets go of the key at 550 ms`() {
        assertTrue(t.holdMs(hdmi = true) < 550)
        assertEquals(START, t.onDown(hdmi = true, armed = true, atMs = 0))
        assertEquals(FIRE, t.onUp(hdmi = true, atMs = 550)) // the timer had not run yet
    }

    @Test
    fun `HDMI - a short press is an ordinary Back`() {
        t.onDown(hdmi = true, armed = true, atMs = 0)
        assertEquals(PASS, t.onUp(hdmi = true, atMs = 200))
        assertEquals(START, t.onDown(hdmi = true, armed = true, atMs = 400))
        assertEquals(PASS, t.onUp(hdmi = true, atMs = 500))
    }

    @Test
    fun `HDMI - the Exit a TV sends later in the same hold does not leave full screen`() {
        t.onDown(hdmi = true, armed = true, atMs = 0)
        t.onHeld(hdmi = true)
        assertEquals(SWALLOW, t.onUp(hdmi = true, atMs = 550))
        assertEquals(SWALLOW, t.onDown(hdmi = true, armed = false, atMs = 1000))
        assertEquals(SWALLOW, t.onDown(hdmi = true, armed = false, atMs = 1300))
        assertEquals(SWALLOW, t.onUp(hdmi = true, atMs = 1400))
        assertEquals(PASS, t.onDown(hdmi = true, armed = false, atMs = 2200))
        assertEquals(PASS, t.onUp(hdmi = true, atMs = 2300))
    }
}
