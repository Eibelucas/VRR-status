package de.luca.mitfahrt.updates

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class UpdateReleaseLabelTest {
    @Test fun `android release labels include API 36`() {
        val client = UpdateClient(RuntimeEnvironment.getApplication())
        assertEquals("16", client.androidRelease(36))
        assertEquals("15", client.androidRelease(35))
        assertEquals("11", client.androidRelease(30))
        assertEquals("API 42", client.androidRelease(42))
    }
}
