package com.disam.app.byd

import com.disam.app.NavData
import com.shilapi.xcertplay.hud.BydManeuverCodes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class GuidanceTest {
    private val nav = NavData(true, "320", "米", "左转", "测试路", "", "")

    @Test fun mapsOnlyUnambiguousTurnsAndUsesSeparateIconNumbers() {
        val examples = listOf(
            Triple("左转", 2, 1), Triple("向右轉", 3, 2),
            Triple("稍向左转", 4, 3), Triple("稍向右转", 5, 5),
            Triple("向左掉头", 8, 7), Triple("向右掉头", 19, 8),
            Triple("直行", 9, 11), Triple("到达终点", 15, 99),
        )
        for ((label, cluster, arrow) in examples) {
            val frame = requireNotNull(GuidanceMapper.from(nav.copy(operation = label)))
            assertEquals(cluster, frame.turn.cluster)
            assertEquals(arrow, BydManeuverCodes.hudArrow(frame.turn.hud))
        }
    }

    @Test fun incompleteAndConflictingDirectionsCannotSuggestAnotherTurn() {
        for (action in listOf("", "左转后右转", "掉头", "沿路行驶", "环岛第三出口", "99", "直行路")) {
            assertNull(GuidanceMapper.from(nav.copy(operation = action, where = "左转")))
        }
        assertNull(GuidanceMapper.from(nav.copy(operation = "环岛", title1 = "直行")))
        assertNull(GuidanceMapper.from(nav.copy(operation = "", title1 = "左转", title2 = "右转")))
        assertEquals(Turn.LEFT, GuidanceMapper.from(nav.copy(operation = "", title1 = "左转"))?.turn)
        assertNull(GuidanceMapper.from(nav.copy(navigating = false)))
        assertNull(GuidanceMapper.from(null))
    }

    @Test fun metersRequireAnExplicitConsistentUnitAndBoundedFiniteNumber() {
        fun parse(distance: String, unit: String) =
            GuidanceMapper.from(nav.copy(distance = distance, unit = unit))?.meters
        assertEquals(1200, parse("１.２", "公里"))
        assertEquals(250, parse("0.25 km", ""))
        assertEquals(130, parse("130米", "m"))
        assertEquals(0, parse("0", "公尺"))
        for (number in listOf("-20", "", "NaN", "1e6", "99999999999", "20~30", "0.5km", "前方80")) {
            assertNull(parse(number, "米"))
        }
        assertNull(parse("230", ""))
        assertNull(parse("2", "mi"))
    }

    @Test fun timerDoesNotRefreshByReadingAndDisconnectClearsImmediately() {
        val window = GuidanceWindow()
        val frame = requireNotNull(GuidanceMapper.from(nav))
        window.update(frame, 0)
        assertEquals(frame, window.current(14_999))
        assertNull(window.current(15_000))
        window.update(frame, 16_000)
        window.update(frame, 25_000)
        assertEquals(frame, window.current(39_999))
        window.update(null, 39_999)
        assertNull(window.current(39_999))
        assertNull(window.current(40_000))
    }

    @Test fun roadIsBoundedAndAbsentFromDebugRendering() {
        val frame = requireNotNull(GuidanceMapper.from(nav.copy(where = "测试路\n" + "a".repeat(59) + "🚘")))
        assertFalse(frame.road.contains('\n'))
        assertEquals(63, frame.road.length)
        assertFalse(frame.toString().contains("测试路"))
    }
}
