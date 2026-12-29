package com.disam.app

import android.Manifest.permission
import android.app.Application
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Typeface
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [33])
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DashboardTest {
    @Test fun startAndReturnFromProjection() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val host = controller.get()
        val root = host.findViewById<ViewGroup>(android.R.id.content)
        fun button(title: String) = labels(root).first { it.text == title }
        button("车机热点").performClick()
        assertTrue(button("车机热点").isSelected)
        button("USB").performClick()
        assertTrue(button("USB").isSelected)
        host.projecting(true)
        val badge = labels(root).first { it.contentDescription == "返回 DiSam 控制页" }
        val params = badge.layoutParams as android.widget.FrameLayout.LayoutParams
        val initial = params.gravity
        assertTrue(badge.performLongClick())
        assertFalse(params.gravity == initial)
        assertTrue(badge.performLongClick())
        assertEquals(initial, params.gravity)
        assertTrue(badge.performClick())
        assertTrue(button("返回投屏").performClick())
        host.projecting(false)
        assertTrue(button("开始连接").isEnabled)
        controller.pause().stop().destroy()
    }

    @Test fun minimumPermissionsAndDefaults() {
        assertTrue(permissions("usb", 33).isEmpty())
        assertEquals(listOf(permission.ACCESS_COARSE_LOCATION, permission.ACCESS_FINE_LOCATION),
            permissions("p2p", 28))
        assertFalse(permissions("ap", 33).contains(permission.ACCESS_FINE_LOCATION))
        assertTrue(permissions("p2p", 33).contains(permission.NEARBY_WIFI_DEVICES))
        assertTrue(Option.FAST.default)
        assertFalse(Option.MIC.default)
        assertFalse(Option.GUIDANCE.default)
    }

    private fun labels(v: View): List<TextView> = when (v) {
        is TextView -> listOf(v)
        is ViewGroup -> (0 until v.childCount).flatMap { labels(v.getChildAt(it)) }
        else -> emptyList()
    }

    @Test fun layoutSizesAndLargeFonts() {
        render("compact", 480, 360, 1.4f, 320)
        render("full", 1152, 648, 1.4f, 240)
        render("rtl", 1152, 648, 1.4f, 160, true)
        render("normal", 960, 540, 1f, 160)
    }

    private fun render(name: String, w: Int, h: Int, scale: Float, density: Int, rtl: Boolean = false) {
        val app = RuntimeEnvironment.getApplication()
        val config = Configuration(app.resources.configuration).apply {
            setLocale(if (rtl) Locale.forLanguageTag("ar") else Locale.SIMPLIFIED_CHINESE)
            screenWidthDp = w
            screenHeightDp = h
            fontScale = scale
            densityDpi = density
        }
        val ctx = app.createConfigurationContext(config)
        val dashboard = Dashboard(ctx, {}, {}, {}, {}, {}).apply {
            layoutDirection = if (rtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
            update("p2p", false, false, "准备连接", "")
            metrics(60, null, "待确认")
        }
        val typefaces = mutableMapOf<Boolean, Typeface>()
        System.getenv("DISAM_TEST_FONTS")?.let { path ->
            for (v in labels(dashboard)) {
                val bold = v.typeface?.isBold == true
                v.typeface = typefaces.getOrPut(bold) {
                    val font = if (bold) "Bold" else "Regular"
                    Typeface.Builder(File(path, "NotoSansCJK-$font.ttc")).setTtcIndex(2).build()
                }
            }
        }
        val width = ctx.dp(w)
        val height = ctx.dp(h)
        fun exactly(n: Int) = View.MeasureSpec.makeMeasureSpec(n, View.MeasureSpec.EXACTLY)
        dashboard.measure(exactly(width), exactly(height))
        dashboard.layout(0, 0, width, height)
        val buttons = labels(dashboard).filter { it.isClickable && it.visibility == View.VISIBLE }
        assertTrue(buttons.size >= 6)
        for (v in buttons) {
            assertTrue("$name ${v.text}", v.width > 0 && v.height >= ctx.dp(48))
            assertTrue("$name ${v.text}", v.layout.height <= v.height)
        }
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        dashboard.draw(Canvas(bitmap))
        val output = File("build/previews/$name.png")
        checkNotNull(output.parentFile).mkdirs()
        output.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }
}
