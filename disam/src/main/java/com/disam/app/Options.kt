package com.disam.app

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.SharedPreferences
import android.text.InputType
import android.view.View
import android.widget.EditText
import android.widget.ScrollView
import android.widget.Switch

internal enum class Option(val key: String, val title: String, val default: Boolean = false) {
    BAND("five", "允许 5 GHz 直连信道", true),
    FAST("fast", "请求 60 fps，关闭后请求 30 fps", true),
    LIMIT("limit", "长边限制为 1920 像素", true),
    GUIDANCE("guidance", "比亚迪仪表和抬头导航（实验性）"),
    MIC("mic", "连接时请求使用车机麦克风"),
    HD720("hd720", "请求标准 720p，优先于长边限制（实验性）"),
    HEVC("hevc", "使用 H.265 解码（实验性）"),
    BEACON("beacon", "手机找不到车机时补充蓝牙广播（实验性）"),
}

internal fun SharedPreferences.enabled(option: Option) = getBoolean(option.key, option.default)

internal class Options(val host: Activity, val prefs: SharedPreferences) {
    private fun content() = host.column().apply {
        val inset = host.dp(2 * GAP)
        setPadding(inset, host.dp(GAP), inset, host.dp(GAP))
    }

    fun settings(hud: String, saved: () -> Unit) {
        val list = content()
        val controls = mutableMapOf<Option, Switch>()
        fun group(name: String, vararg items: Option) {
            list.item(host.label(name, 15, MINT, true), GAP)
            items.forEach { option ->
                val control = Switch(host).apply {
                    text = option.title
                    textSize = 17f
                    minHeight = host.dp(CONTROL)
                    switchPadding = host.dp(GAP)
                    isChecked = prefs.enabled(option)
                }
                controls[option] = control
                list.item(control)
            }
        }
        list.item(host.label("保存后下次连接生效。音乐格式由手机协商，播放时可在诊断中查看。", 15, MUTED))
        group("连接", Option.BAND)
        group("画面", Option.FAST, Option.LIMIT)
        group("导航", Option.GUIDANCE)
        list.item(host.label(hud, 14, MUTED))
        group("权限", Option.MIC)
        group("高级", Option.HD720, Option.HEVC, Option.BEACON)
        AlertDialog.Builder(host).setTitle("DiSam 设置")
            .setView(ScrollView(host).apply { addView(list) })
            .setPositiveButton("保存") { _, _ ->
                val edit = prefs.edit()
                controls.forEach { (option, view) -> edit.putBoolean(option.key, view.isChecked) }
                edit.apply()
                saved()
            }.setNegativeButton("取消", null).show()
    }

    fun hotspot(start: (String, String) -> Unit) {
        val form = content()
        fun field(title: String, secure: Boolean) = EditText(host).apply {
            hint = title
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or
                if (secure) InputType.TYPE_TEXT_VARIATION_PASSWORD else 0
            isSingleLine = true
            isSaveEnabled = false
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            form.item(this, GAP)
        }
        form.item(host.label("请先在系统设置里开启车机热点，输入相同的名称和密码。DiSam 不会保存到偏好设置。", 15, MUTED))
        val ssid = field("热点名称", false)
        val pass = field("热点密码", true)
        val dialog = AlertDialog.Builder(host).setTitle("车机热点")
            .setView(ScrollView(host).apply { addView(form) })
            .setPositiveButton("连接", null)
            .setNegativeButton("取消", null).show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            when {
                ssid.text.toString().toByteArray().size !in 9..32 -> ssid.error = "名称需要 9 至 32 字节"
                pass.text.length !in 8..63 -> pass.error = "密码需要 8 至 63 个字符"
                else -> {
                    dialog.dismiss()
                    start(ssid.text.toString(), pass.text.toString())
                }
            }
        }
    }

    fun report(text: String) {
        AlertDialog.Builder(host).setTitle("DiSam 连接诊断")
            .setMessage(text).setPositiveButton("关闭", null)
            .setNeutralButton("复制诊断") { _, _ ->
                host.getSystemService(ClipboardManager::class.java)
                    .setPrimaryClip(ClipData.newPlainText("DiSam", text))
            }.show()
    }
}
