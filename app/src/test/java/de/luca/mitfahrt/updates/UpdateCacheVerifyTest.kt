package de.luca.mitfahrt.updates

import android.app.Application
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.security.MessageDigest

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class UpdateCacheVerifyTest {
    @get:Rule val temporary = TemporaryFolder()

    private fun infoFor(file: File, sha: String = "0".repeat(64)) = UpdateInfo(
        versionCode = 990001, versionName = "990.0.1",
        assetName = "Mitfahrt-Wear-990.0.1.apk", sha256 = sha, size = file.length(), minSdk = 30)

    @Test fun `cache entry with wrong sha is rejected and deleted`() = runBlocking {
        val client = UpdateClient(RuntimeEnvironment.getApplication())
        try {
            val cached = File(temporary.root, "Mitfahrt-Wear-990.0.1.apk").apply { writeText("not a real apk") }
            assertFalse(client.verifyCachedWatchApk(cached, infoFor(cached), null))
            assertFalse("invalid cache entry deleted", cached.exists())
        } finally { client.close() }
    }

    @Test fun `cache entry with correct sha but not an apk is rejected and deleted`() = runBlocking {
        val client = UpdateClient(RuntimeEnvironment.getApplication())
        try {
            val cached = File(temporary.root, "Mitfahrt-Wear-990.0.1.apk").apply { writeText("not a real apk") }
            val sha = MessageDigest.getInstance("SHA-256").digest(cached.readBytes())
                .joinToString("") { "%02x".format(it.toInt() and 255) }
            assertFalse(client.verifyCachedWatchApk(cached, infoFor(cached, sha), null))
            assertFalse("non-apk cache entry deleted", cached.exists())
        } finally { client.close() }
    }
}
