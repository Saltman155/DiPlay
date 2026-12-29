package com.disam.app.byd

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [33], manifest = Config.NONE)
@ConscryptMode(ConscryptMode.Mode.OFF)
class ClusterIntentTest {
    @Test fun clusterAnnouncementAndClearTargetOnlyTheAdapter() {
        val target = "com.byd.amapservice"
        val turn = clusterIntent(target, Guidance(Turn.RIGHT, 350, "示例路"))
        assertEquals(target, turn.`package`)
        assertEquals(0x01000000, turn.flags)
        assertEquals("AUTONAVI_STANDARD_BROADCAST_SEND", turn.action)
        assertEquals(10001, turn.getIntExtra("KEY_TYPE", -1))
        assertEquals(3, turn.getIntExtra("NEW_ICON", -1))
        assertEquals(350, turn.getIntExtra("SEG_REMAIN_DIS", -1))
        assertEquals("示例路", turn.getStringExtra("NEXT_ROAD_NAME"))
        assertEquals(-1, turn.getIntExtra("ROUTE_REMAIN_TIME", 0))
        assertFalse(turn.hasExtra("SEG_REMAIN_DIS_AUTO"))
        val clear = clusterIntent(target, null)
        assertEquals(target, clear.`package`)
        assertEquals(10019, clear.getIntExtra("KEY_TYPE", -1))
        assertEquals(9, clear.getIntExtra("EXTRA_STATE", -1))
        assertEquals(-1, clear.getIntExtra("NEW_ICON", 0))
        assertEquals(-1, clear.getIntExtra("SEG_REMAIN_DIS", 0))
        assertEquals("", clear.getStringExtra("NEXT_ROAD_NAME"))
    }

    @Test fun diLink3GetsPreformattedDistanceWithoutInventingAnArrivalTime() {
        val intent = clusterIntent("com.example.amapservice", Guidance(Turn.LEFT, 1200, ""))
        assertEquals("1.2 km", intent.getStringExtra("SEG_REMAIN_DIS_AUTO"))
        assertFalse(intent.hasExtra("ETA_TEXT"))
    }
}
