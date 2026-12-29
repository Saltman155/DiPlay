package com.disam.app.link

import com.disam.app.LinkListener

/** Runs on the UI thread. A phone link, a bound Surface, and the first decoded frame
 * are separate events. A stale frame must never bring back a dismissed projection. */
internal class LinkSignals(private val ui: LinkListener, private val wired: Boolean) {
    var connected = false
        private set
    var visible = false
        private set
    private var width = 0
    private var height = 0
    private var retries = 0
    private var surfaceEpoch = 0L

    fun pin(value: String?) {
        if (!wired && !connected && !value.isNullOrBlank()) ui.pairing(value)
    }

    fun linkUp(): Boolean {
        if (connected) return false
        connected = true
        retries = 0
        ui.pairing("")
        ui.status("手机已连接")
        ui.connected(true)
        return true
    }

    fun beginSurface(): Long = ++surfaceEpoch

    fun currentSurface(epoch: Long) = connected && surfaceEpoch == epoch

    fun frame(epoch: Long) {
        if (!currentSurface(epoch) || visible) return
        visible = true
        ui.status("正在投屏")
        ui.projecting(true)
    }

    fun hide() {
        ++surfaceEpoch
        if (!visible) return
        visible = false
        ui.projecting(false)
    }

    fun size(w: Int, h: Int, initial: Boolean = false) {
        if (w <= 0 || h <= 0 || (initial && width != 0) || (w == width && h == height)) return
        width = w
        height = h
        ui.videoSize(w, h)
    }

    fun linkDown() {
        hide()
        val hadLink = connected
        connected = false
        width = 0
        height = 0
        if (hadLink) ui.connected(false)
        ui.pairing("")
        ui.music(null)
        ui.navigation(null)
    }

    fun nextRetryMs(): Long? = if (retries >= 4) null else 1_000L shl retries++
}
