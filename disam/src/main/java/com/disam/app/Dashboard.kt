package com.disam.app

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.roundToInt

internal fun Context.dp(n: Int) = (n * resources.displayMetrics.density).roundToInt()
internal const val GAP = 12
internal const val CONTROL = 52
internal const val MINT = 0xff70eed0.toInt()
internal const val INK = 0xff091820.toInt()
internal const val MUTED = 0xffadbfce.toInt()
private const val PANEL = 0xff172b3a.toInt()

internal fun Context.shape(color: Int, height: Int = CONTROL) = GradientDrawable().apply {
    setColor(color)
    cornerRadius = dp(height / 3).toFloat()
}

internal fun Context.label(value: String, size: Int, color: Int = Color.WHITE, bold: Boolean = false) =
    TextView(this).apply {
        text = value
        textSize = size.toFloat()
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
        includeFontPadding = false
        gravity = Gravity.CENTER_VERTICAL or Gravity.START
    }

internal fun TextView.tone(bg: Int, fg: Int, height: Int = CONTROL) {
    setTextColor(fg)
    background = RippleDrawable(ColorStateList.valueOf(0x33ffffff), context.shape(bg, height), null)
}

internal fun Context.action(title: String, size: Int = 16, tap: () -> Unit) =
    label(title, size, bold = true).apply {
        minHeight = dp(CONTROL)
        setPadding(dp(GAP), dp(6), dp(GAP), dp(6))
        gravity = Gravity.CENTER
        tone(PANEL, Color.WHITE)
        isFocusable = true
        setOnClickListener { tap() }
    }

internal fun LinearLayout.item(view: View, gap: Int = 0, weight: Float = 0f, height: Int = WRAP_CONTENT) {
    val horizontal = orientation == LinearLayout.HORIZONTAL
    val width = if (!horizontal) MATCH_PARENT else if (weight > 0) 0 else WRAP_CONTENT
    addView(view, LinearLayout.LayoutParams(width, height, weight).apply {
        if (horizontal) marginStart = context.dp(gap) else topMargin = context.dp(gap)
    })
}

internal fun Context.column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

internal class Dashboard(
    context: Context,
    settings: () -> Unit,
    report: () -> Unit,
    private val choose: (String) -> Unit,
    connect: () -> Unit,
    disconnect: () -> Unit,
) : ScrollView(context) {
    private val options = linkedMapOf("p2p" to "无线直连", "ap" to "车机热点", "usb" to "USB")
    private val status = context.label("", 17, MINT, true)
    private val title = context.label("连接三星手机", if (resources.configuration.screenHeightDp <= 400) 24 else 32, bold = true)
    private val info = context.label("", 16, MUTED)
    private val primary = context.action("开始连接", 19, connect)
    private val stop = context.action("断开连接", 17, disconnect)
    private val performance = context.label("", 15, MUTED)
    private val choices = options.mapValues { (key, value) ->
        context.action(value) { choose(key) }.apply { setPadding(0, 0, 0, 0) }
    }

    init {
        val config = resources.configuration
        val space = config.screenWidthDp
        val wide = space >= 700 * config.fontScale.coerceIn(1f, 1.4f)
        val pad = if (wide) 32 else 18
        val compact = config.screenHeightDp <= 450
        val split = space < (230 * config.fontScale + 36)
        isFillViewport = true
        isVerticalScrollBarEnabled = false
        background = GradientDrawable(GradientDrawable.Orientation.BL_TR, intArrayOf(0xff08131e.toInt(), 0xff102535.toInt()))
        val page = context.column().apply {
            setPadding(context.dp(pad), context.dp(if (compact) GAP else pad), context.dp(pad), context.dp(GAP))
        }
        addView(page, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        val top = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        if (!split) top.addView(ImageView(context).apply { setImageResource(R.drawable.ucar) }, context.dp(44), context.dp(44))
        top.item(context.label("DiSam", if (split) 19 else 24, bold = true).apply {
            textAlignment = View.TEXT_ALIGNMENT_VIEW_START
        }, if (split) 0 else GAP, 1f)
        top.item(context.action("诊断", tap = report))
        top.item(context.action("设置", tap = settings), GAP)
        page.item(top)
        val body = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        }
        val controls = context.column().apply { gravity = Gravity.CENTER_VERTICAL }
        val group = LinearLayout(context).apply {
            orientation = if (split) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        }
        choices.values.forEachIndexed { index, button ->
            group.item(button, if (index == 0) 0 else 6, if (split) 0f else 1f, context.dp(CONTROL))
        }
        val gap = if (compact) GAP / 2 else GAP * 2
        controls.item(status)
        controls.item(title, if (compact) 0 else 6)
        controls.item(info, if (compact) GAP / 2 else GAP)
        controls.item(group, gap)
        controls.item(primary, GAP)
        controls.item(stop, GAP)
        if (wide) {
            body.item(controls, weight = 1.08f)
            body.item(ConnectArt(context), pad, 1f)
        } else {
            body.item(controls)
        }
        page.item(body, gap, 1f)
        page.item(performance, gap)
        page.item(context.label("请在车辆停稳后操作", 13, MUTED), 6)
    }

    fun update(mode: String, running: Boolean, cast: Boolean, message: String, pin: String) {
        status.text = message
        title.text = when {
            pin.isNotBlank() -> "配对码  $pin"
            cast -> "手机正在投屏"
            running -> "正在连接"
            else -> "连接三星手机"
        }
        info.text = when {
            pin.isNotBlank() -> "请核对手机上的配对码，确认一致后在手机上同意连接。"
            cast -> "点按画面角落的 DiSam 回到这里，长按可切换上下位置。"
            mode == "usb" -> "用数据线接入车机 USB 数据口，在手机和车机上允许连接。"
            mode == "ap" -> "打开车机热点和蓝牙，再从手机的「三星车联」中选择 DiSam。"
            else -> "打开蓝牙和 Wi-Fi，在手机的「三星车联」中点「连接汽车」，选择 DiSam。"
        }
        for ((key, button) in choices) {
            val selected = mode == key
            button.isSelected = selected
            button.isEnabled = !running
            button.alpha = if (running && !selected) 0.5f else 1f
            button.tone(if (selected) 0xff1e484c.toInt() else PANEL, if (selected) MINT else MUTED)
        }
        primary.text = if (cast) "返回投屏" else if (running) "断开连接" else "开始连接"
        primary.tone(if (running && !cast) PANEL else MINT, if (running && !cast) Color.WHITE else INK)
        stop.visibility = if (cast) VISIBLE else GONE
    }

    fun metrics(fps: Int, measured: Int?, music: String) {
        performance.text = "请求 $fps fps     ·     画面 ${measured?.let { "$it fps" } ?: "待测"}     ·     音乐 $music"
    }
}
