package com.disam.app

data class LinkOptions(
    val transport: String,
    val fps: Int,
    val width: Int,
    val height: Int,
    val dpi: Int,
    val fiveGhz: Boolean,
    val hevc: Boolean,
    val fallbackBle: Boolean,
    val ssid: String = "",
    val password: String = "",
    val mic: Boolean = false,
)

data class NavData(
    val navigating: Boolean, val distance: String, val unit: String,
    val operation: String, val where: String, val title1: String, val title2: String,
)

data class TrackData(
    val title: String, val artist: String, val album: String, val playing: Boolean,
    val positionMs: Long, val durationMs: Long, val cover: ByteArray?,
)

interface LinkListener {
    fun status(text: String)
    fun log(text: String)
    fun pairing(pin: String)
    fun connected(value: Boolean)
    fun projecting(value: Boolean)
    fun ended()
    fun navigation(data: NavData?)
    fun music(data: TrackData?)
    fun videoSize(width: Int, height: Int)
}
