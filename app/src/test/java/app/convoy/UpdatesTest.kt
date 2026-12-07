package app.convoy

import android.app.Application
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Reading GitHub's latest release, and deciding whether it's newer. */
@RunWith(RobolectricTestRunner::class) // for a real org.json
@Config(application = Application::class, sdk = [36])
class UpdatesTest {
    // The shape of GitHub's answer, trimmed, with notes written the way Convoy's releases are.
    private val body = """
        ## What's new
        - **Better names for dropped pins.** Long-press the map and the pin gets a short name, like "*Chintamani Paradise, Kothrud, Pune*".
        - **Always a name.** If Google has nothing, Convoy uses OpenStreetMap as before.
        - Plain point without a bold lead

        ## Install / update
        - Download **Convoy-0.6.0.apk** below and open it on your phone.
    """.trimIndent()

    private fun release(tag: String = "v0.6.0", assets: String = APK_ASSET, notes: String = body) = JSONObject(
        """{"tag_name":"$tag","name":"Convoy 0.6.0","draft":false,"prerelease":false,"body":${JSONObject.quote(notes)},"assets":[$assets]}""",
    )

    @Test fun `reads the version, the APK and the headlines of what's new`() {
        val r = LatestRelease.from(release())!!
        assertEquals("0.6.0", r.version)
        assertEquals("https://github.com/Kshitiz1403/convoy/releases/download/v0.6.0/Convoy-0.6.0.apk", r.apkUrl)
        assertEquals(41_994_826L, r.apkBytes)
        assertEquals(listOf("Better names for dropped pins", "Always a name", "Plain point without a bold lead"), r.notes)
    }

    @Test fun `the APK is found among other attachments`() {
        val notes = """{"name":"notes.txt","size":10,"browser_download_url":"https://example.invalid/notes.txt"}"""
        assertEquals(41_994_826L, LatestRelease.from(release(assets = "$notes,$APK_ASSET"))!!.apkBytes)
    }

    @Test fun `a release without an APK isn't an update`() {
        assertNull(LatestRelease.from(release(assets = "")))
    }

    @Test fun `release notes without a what's new section have no headlines`() {
        assertEquals(emptyList<String>(), LatestRelease.from(release(notes = "Bug fixes."))!!.notes)
    }

    @Test fun `newer versions`() {
        assertTrue(Version.isNewer("0.6.0", "0.5.0"))
        assertTrue(Version.isNewer("v0.6.0", "0.5.0"))
        assertTrue("numbers, not text", Version.isNewer("0.10.0", "0.9.0"))
        assertTrue(Version.isNewer("1.0", "0.9.9"))
        assertTrue(Version.isNewer("0.5.1", "0.5"))
    }

    @Test fun `same, older or unreadable versions are not newer`() {
        assertFalse(Version.isNewer("0.5.0", "0.5.0"))
        assertFalse(Version.isNewer("0.5", "0.5.0"))
        assertFalse(Version.isNewer("0.4.0", "0.5.0"))
        assertFalse(Version.isNewer("0.6.0-beta", "0.5.0"))
        assertFalse(Version.isNewer("", "0.5.0"))
    }

    private companion object {
        const val APK_ASSET =
            """{"name":"Convoy-0.6.0.apk","size":41994826,"content_type":"application/vnd.android.package-archive","browser_download_url":"https://github.com/Kshitiz1403/convoy/releases/download/v0.6.0/Convoy-0.6.0.apk"}"""
    }
}
