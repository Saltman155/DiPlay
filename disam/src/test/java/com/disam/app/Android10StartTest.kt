package com.disam.app

import android.app.Application
import android.app.Service
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.disam.app.link.SamLink
import com.disam.app.link.prepareLibraries
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [29])
@ConscryptMode(ConscryptMode.Mode.OFF)
@LooperMode(LooperMode.Mode.PAUSED)
class Android10StartTest {
    private val app get() = RuntimeEnvironment.getApplication()

    private fun labels(view: View): List<TextView> = when (view) {
        is TextView -> listOf(view)
        is ViewGroup -> (0 until view.childCount).flatMap { labels(view.getChildAt(it)) }
        else -> emptyList()
    }

    @Test fun deniedLocationLeavesStartUsable() {
        // Robolectric API 29 omits the install-time signature grant from the merged manifest.
        shadowOf(app).grantPermissions("${app.packageName}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION")
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val host = controller.get()
        val root = host.findViewById<ViewGroup>(android.R.id.content)
        val start = labels(root).first { it.text == "开始连接" }
        val required = permissions("p2p").toTypedArray()
        shadowOf(app).denyPermissions(*required)
        assertTrue(start.performClick())
        host.onRequestPermissionsResult(100, required, IntArray(required.size) { PackageManager.PERMISSION_DENIED })
        assertTrue(labels(root).any { it.text.contains("定位") })
        assertTrue(start.isEnabled)
        controller.pause().stop().destroy()
    }

    @Test fun android10ServiceStartsWithAValidNotification() {
        val controller = Robolectric.buildService(SessionService::class.java).create()
        val service = controller.get()
        assertEquals(Service.START_NOT_STICKY, service.onStartCommand(Intent(), 0, 1))
        val note = checkNotNull(shadowOf(service).lastForegroundNotification)
        assertEquals("projection", note.channelId)
        assertNotNull(note.smallIcon)
        assertNotNull(note.actions.single().getIcon())
        controller.destroy()
    }

    @Test fun sdkLoadersAreCheckedInOrder() {
        val names = mutableListOf<String>()
        prepareLibraries { names.add(it) }
        assertEquals(listOf("com.ucar.connect.aoa.UsbNative", "com.ucarsink.sink.natives.SinkNative"), names)
    }

    @Test fun failedUsbNativeLoadEndsAllTransportsAndRetainsRedactedReport() {
        CrashJournal.install(app)
        val brokenLoader = object : ClassLoader(app.classLoader) {
            override fun loadClass(name: String): Class<*> {
                if (name == "com.ucar.connect.aoa.UsbNative") throw UnsatisfiedLinkError("private details")
                return super.loadClass(name)
            }
        }
        val brokenDevice = object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = this
            override fun getClassLoader(): ClassLoader = brokenLoader
        }
        val ui = object : LinkListener {
            var ends = 0
            var message = ""
            override fun status(text: String) { message = text }
            override fun ended() { ends++ }
            override fun connected(value: Boolean) = fail("unexpected link")
            override fun log(text: String) = Unit
            override fun pairing(pin: String) = Unit
            override fun projecting(value: Boolean) = Unit
            override fun navigation(data: NavData?) = Unit
            override fun music(data: TrackData?) = Unit
            override fun videoSize(width: Int, height: Int) = Unit
        }
        val link = SamLink(brokenDevice, ui)
        try {
            listOf("p2p", "ap", "usb").forEachIndexed { index, mode ->
                CrashJournal.mark("start")
                link.start(LinkOptions(mode, 60, 1280, 720, 160, true, false, false,
                    "test-network", "test-password"))
                val deadline = System.nanoTime() + 5_000_000_000L
                while (ui.ends == index && System.nanoTime() < deadline) {
                    Thread.sleep(10)
                    shadowOf(Looper.getMainLooper()).idle()
                }
                assertEquals(mode, index + 1, ui.ends)
                assertTrue(ui.message.contains("UnsatisfiedLinkError"))
                val report = checkNotNull(CrashJournal.previous())
                assertTrue(report.contains("libusbio"))
                assertFalse(report.contains("private details"))
                assertFalse(report.contains("test-password"))
            }
        } finally {
            link.close()
        }
    }
}
