package com.disam.app.link

import android.Manifest
import android.content.ContextWrapper
import android.content.pm.PackageManager
import com.disam.app.LinkListener
import com.disam.app.LinkOptions
import com.disam.app.NavData
import com.disam.app.TrackData
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class LinkSignalsTest {
    private class Events : LinkListener {
        val connections = mutableListOf<Boolean>()
        val projections = mutableListOf<Boolean>()
        val pins = mutableListOf<String>()
        val sizes = mutableListOf<Pair<Int, Int>>()
        var clearedMusic = 0
        var clearedNav = 0
        var ends = 0
        override fun status(text: String) = Unit
        override fun log(text: String) = Unit
        override fun pairing(pin: String) { pins += pin }
        override fun connected(value: Boolean) { connections += value }
        override fun projecting(value: Boolean) { projections += value }
        override fun navigation(data: NavData?) { if (data == null) clearedNav++ }
        override fun music(data: TrackData?) { if (data == null) clearedMusic++ }
        override fun videoSize(width: Int, height: Int) { sizes.add(width to height) }
        override fun ended() { ends++ }
    }

    @Test fun microphoneRequiresBothConsentAndSystemPermission() {
        val context = object : ContextWrapper(RuntimeEnvironment.getApplication()) {
            var grant = PackageManager.PERMISSION_DENIED
            override fun checkSelfPermission(permission: String): Int {
                assertEquals(Manifest.permission.RECORD_AUDIO, permission)
                return grant
            }
        }
        val defaults = LinkOptions("p2p", 60, 1280, 720, 192, false, false, false)
        assertFalse(defaults.micAllowed(context))
        assertFalse(defaults.copy(mic = true).micAllowed(context))
        context.grant = PackageManager.PERMISSION_GRANTED
        assertFalse(defaults.micAllowed(context))
        assertTrue(defaults.copy(mic = true).micAllowed(context))
    }

    @Test fun onlyWirelessAwaitingPairingShowsTheSdkPin() {
        val ui = Events()
        LinkSignals(ui, true).pin("999999")
        val signals = LinkSignals(ui, false)
        signals.pin(null)
        signals.pin("")
        signals.pin("001234")
        assertTrue(signals.linkUp())
        assertFalse(signals.linkUp())
        signals.pin("123456")
        assertEquals(listOf("001234", ""), ui.pins)
        assertEquals(listOf(true), ui.connections)
    }

    @Test fun lateCallbacksCannotRestoreAPreviousSurfaceOrDisconnectedPhone() {
        val ui = Events()
        val signals = LinkSignals(ui, false)
        signals.linkUp()
        val first = signals.beginSurface()
        assertTrue(ui.projections.isEmpty())
        signals.hide()
        val next = signals.beginSurface()
        signals.frame(first)
        assertTrue(ui.projections.isEmpty())
        signals.frame(next)
        signals.frame(next)
        signals.hide()
        signals.frame(next)
        val last = signals.beginSurface()
        signals.linkDown()
        signals.frame(last)
        assertEquals(listOf(true, false), ui.projections)
        assertEquals(listOf(true, false), ui.connections)
        assertEquals(1, ui.clearedMusic)
        assertEquals(1, ui.clearedNav)
        assertEquals(0, ui.ends)
    }

    @Test fun sourceDimensionsWinOverLateInitialConfigurationAndDeduplicate() {
        val ui = Events()
        val signals = LinkSignals(ui, true)
        signals.size(0, 1)
        signals.size(1920, 1080)
        signals.size(1280, 720, initial = true)
        signals.size(1920, 1080)
        signals.size(1080, 1920)
        assertEquals(listOf(1920 to 1080, 1080 to 1920), ui.sizes)
    }

    @Test fun retriesAreBoundedAndResetAfterARealConnection() {
        val signals = LinkSignals(Events(), false)
        assertEquals(listOf(1000L, 2000L, 4000L, 8000L, null), List(5) { signals.nextRetryMs() })
        signals.linkUp()
        signals.linkDown()
        assertEquals(1000L, signals.nextRetryMs())
    }
}
