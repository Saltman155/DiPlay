package com.disam.app.link

import android.app.Application
import android.content.ComponentName
import android.content.ContextWrapper
import android.content.Intent
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [33])
@ConscryptMode(ConscryptMode.Mode.OFF)
class DiscoveryIntentTest {
    private class LocalHost : ContextWrapper(RuntimeEnvironment.getApplication()) {
        lateinit var observed: Intent

        override fun startService(service: Intent): ComponentName? {
            observed = service
            return service.component
        }
    }

    @Test fun onlyChangeDiscoveryNameAndModelOnLocalInit() {
        val host = LocalHost()
        val discovery = DiscoveryContext(host)
        val original = Intent("").setClassName(host.packageName, "com.share.connect.ShareLinkService")
            .putExtra("mod_id", "00010001").putExtra("car_id", "test-id")
            .putExtra("car_short_name", "short").putExtra("car_name", "original")
        discovery.startService(original)
        assertEquals("001a0010", host.observed.getStringExtra("mod_id"))
        assertEquals("DiSam", host.observed.getStringExtra("car_name"))
        assertEquals("DiSam", host.observed.getStringExtra("car_short_name"))
        assertEquals("test-id", host.observed.getStringExtra("car_id"))
        assertEquals("00010001", original.getStringExtra("mod_id"))
        val otherAction = Intent(original).setAction("unrelated")
        discovery.startService(otherAction)
        assertSame(otherAction, host.observed)
        val otherPackage = Intent(original).setClassName("com.other", "com.share.connect.ShareLinkService")
        discovery.startService(otherPackage)
        assertSame(otherPackage, host.observed)
    }

    @Test fun identityIsPrivateAndStable() {
        val app = RuntimeEnvironment.getApplication()
        val id = persistentCarId(app)
        assertEquals(6, id.size)
        assertEquals(2, id.first().toInt() and 3)
        assertArrayEquals(id, persistentCarId(app))
    }
}
