package com.disam.app.byd

import com.disam.app.NavData
import com.shilapi.xcertplay.hud.BydManeuverCodes as Icon
import java.math.RoundingMode
import java.text.Normalizer
import java.util.Locale

/** Cluster NEW_ICON and HUD field 8 use different numbering. No numeric ICCOA maneuver is available. */
internal enum class Turn(val cluster: Int, val hud: Int) {
    LEFT(2, Icon.LEFT), RIGHT(3, Icon.RIGHT),
    BEAR_LEFT(4, Icon.SLIGHT_LEFT), BEAR_RIGHT(5, Icon.SLIGHT_RIGHT),
    SHARP_LEFT(6, Icon.SHARP_LEFT), SHARP_RIGHT(7, Icon.SHARP_RIGHT),
    U_LEFT(8, Icon.U_TURN_LEFT), U_RIGHT(19, Icon.U_TURN_RIGHT),
    STRAIGHT(9, Icon.STRAIGHT), END(15, Icon.DESTINATION),
}

internal data class Guidance(val turn: Turn, val meters: Int, val road: String) {
    override fun toString() = "Guidance(redacted)"
}

internal object GuidanceMapper {
    private val distancePattern = Regex("""([0-9]{1,7}(?:\.[0-9]{1,3})?)\s*([a-z米千公尺里]*)""")
    private val controls = Regex("""[\p{Cc}\p{Cf}]""")
    private val spaces = Regex("""\s+""")

    private fun normalized(text: String) =
        Normalizer.normalize(text, Normalizer.Form.NFKC).trim().lowercase(Locale.ROOT)

    private fun unitScale(unit: String) = when (unit) {
        "米", "公尺", "m", "meter", "meters", "metre", "metres" -> 1
        "公里", "千米", "km", "kilometer", "kilometers", "kilometre", "kilometres" -> 1000
        else -> null
    }

    private fun meters(raw: String, unit: String): Int? {
        if (raw.length > 32 || unit.length > 16) return null
        val (number, suffix) = distancePattern.matchEntire(normalized(raw))?.destructured ?: return null
        val scale = unitScale(if (unit.isBlank()) suffix else normalized(unit)) ?: return null
        if (suffix.isNotEmpty() && unitScale(suffix) != scale) return null
        val result = number.toBigDecimal().multiply(scale.toBigDecimal()).setScale(0, RoundingMode.HALF_UP)
        return result.toLong().takeIf { it in 0L..1_000_000L }?.toInt()
    }

    // Match whole instructions. A road containing 左转 or two consecutive actions cannot supply an arrow.
    private fun turn(text: String): Turn? {
        if (text.length > 48) return null
        val action = normalized(text).replace(spaces, " ")
            .replace('轉', '转').replace('頭', '头').replace('進', '进')
            .replace('達', '达').replace('點', '点').replace('終', '终')
            .removeSuffix("进入").trim()
        return when (action) {
            "左转", "向左转", "左拐", "左转弯", "turn left" -> Turn.LEFT
            "右转", "向右转", "右拐", "右转弯", "turn right" -> Turn.RIGHT
            "左前方行驶", "向左前方行驶", "向左前方转弯", "稍向左转", "slight left", "bear left" -> Turn.BEAR_LEFT
            "右前方行驶", "向右前方行驶", "向右前方转弯", "稍向右转", "slight right", "bear right" -> Turn.BEAR_RIGHT
            "左后方转弯", "向左后方转弯", "急左转", "sharp left" -> Turn.SHARP_LEFT
            "右后方转弯", "向右后方转弯", "急右转", "sharp right" -> Turn.SHARP_RIGHT
            "向左掉头", "左掉头", "向左调头", "u-turn left" -> Turn.U_LEFT
            "向右掉头", "右掉头", "向右调头", "u-turn right" -> Turn.U_RIGHT
            "直行", "继续直行", "go straight", "continue straight" -> Turn.STRAIGHT
            "到达终点", "到达目的地", "arrive at destination" -> Turn.END
            else -> null
        }
    }

    fun from(nav: NavData?): Guidance? {
        if (nav == null || !nav.navigating) return null
        val direction = if (nav.operation.isNotBlank()) turn(nav.operation)
            else listOfNotNull(turn(nav.title1), turn(nav.title2)).distinct().singleOrNull()
        val distance = meters(nav.distance, nav.unit) ?: return null
        val road = nav.where.take(64).replace(controls, " ").trim().trimEnd { it.isHighSurrogate() }
        return Guidance(direction ?: return null, distance, road)
    }
}

/** Only the phone refreshes the deadline. Output keepalives must never extend stale guidance. */
internal class GuidanceWindow {
    private var latest: Guidance? = null
    private var expires = 0L
    fun update(frame: Guidance?, at: Long) {
        latest = frame
        expires = at + TIMEOUT_MS
    }

    fun current(now: Long): Guidance? {
        if (now >= expires) latest = null
        return latest
    }

    companion object { const val TIMEOUT_MS = 15_000L }
}
