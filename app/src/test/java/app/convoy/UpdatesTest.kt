package app.convoy

import android.app.Application
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Reading GitHub's releases, and deciding what to offer. */
@RunWith(RobolectricTestRunner::class) // for a real org.json
@Config(application = Application::class, sdk = [36])
class UpdatesTest {
    // The shape of GitHub's release list, trimmed, with notes written the way Convoy's releases are.
    private fun notes(vararg points: String) =
        "## What's new\n" + points.joinToString("\n") { "- $it" } + "\n\n## Install / update\n- Download **Convoy.apk** below."

    private fun release(
        version: String,
        body: String,
        apk: Boolean = true,
        draft: Boolean = false,
        prerelease: Boolean = false,
        extraAssets: String = "",
    ): String {
        val assets = listOfNotNull(
            extraAssets.ifEmpty { null },
            if (apk) """{"name":"Convoy-$version.apk","size":41994826,"browser_download_url":"https://github.com/Kshitiz1403/convoy/releases/download/v$version/Convoy-$version.apk"}""" else null,
        ).joinToString(",")
        return """{"tag_name":"v$version","draft":$draft,"prerelease":$prerelease,"body":${JSONObject.quote(body)},"assets":[$assets]}"""
    }

    private fun list(vararg releases: String) = JSONArray("[${releases.joinToString(",")}]")

    private val v11 = release("0.11.0", notes("**Crash detection (beta).** Turn it on in Settings.", "Plain point without a bold lead"))
    private val v10 = release("0.10.0", notes("**Heads-ups without stopping.** Slow down, Wait up…"))
    private val v9 = release("0.9.0", notes("**Group links.** Share sends a link."))

    @Test fun `skipping a version still lists what it added, newest first`() {
        val r = Releases.newerThan(list(v11, v10, v9), current = "0.9.0")!!
        assertEquals("0.11.0", r.version)
        assertEquals("https://github.com/Kshitiz1403/convoy/releases/download/v0.11.0/Convoy-0.11.0.apk", r.apkUrl)
        assertEquals(41_994_826L, r.apkBytes)
        assertEquals(
            listOf(
                VersionNotes("0.11.0", listOf("Crash detection (beta)", "Plain point without a bold lead")),
                VersionNotes("0.10.0", listOf("Heads-ups without stopping")),
            ),
            r.changes,
        )
    }

    @Test fun `one version behind - just that version's notes`() {
        val r = Releases.newerThan(list(v11, v10, v9), current = "0.10.0")!!
        assertEquals(listOf("0.11.0"), r.changes.map { it.version })
    }

    @Test fun `up to date, or ahead - nothing to offer`() {
        assertNull(Releases.newerThan(list(v11, v10), current = "0.11.0"))
        assertNull(Releases.newerThan(list(v11, v10), current = "0.12.0"))
    }

    @Test fun `ordered by version, not by where GitHub lists them`() {
        assertEquals("0.11.0", Releases.newerThan(list(v10, v9, v11), current = "0.9.0")!!.version)
    }

    @Test fun `drafts and pre-releases are never offered, nor are their notes listed`() {
        val beta = release("0.12.0", notes("**Experimental.** Not for everyone."), prerelease = true)
        val draft = release("0.13.0", notes("**Unfinished.**"), draft = true)
        val r = Releases.newerThan(list(draft, beta, v11, v10), current = "0.10.0")!!
        assertEquals("0.11.0", r.version)
        assertEquals(listOf("0.11.0"), r.changes.map { it.version })
    }

    @Test fun `a newest release without an APK yet - the newest with one is offered, without the other's notes`() {
        val noApk = release("0.12.0", notes("**Coming soon.**"), apk = false)
        val r = Releases.newerThan(list(noApk, v11, v10), current = "0.10.0")!!
        assertEquals("0.11.0", r.version)
        assertEquals(listOf("0.11.0"), r.changes.map { it.version })
    }

    @Test fun `the APK is found among other attachments`() {
        val other = """{"name":"notes.txt","size":10,"browser_download_url":"https://example.invalid/notes.txt"}"""
        val r = Releases.newerThan(list(release("0.11.0", notes("**X.**"), extraAssets = other)), current = "0.10.0")!!
        assertEquals(41_994_826L, r.apkBytes)
    }

    @Test fun `a version whose notes have no what's new section is just not listed`() {
        val r = Releases.newerThan(list(release("0.11.0", "Bug fixes."), v10), current = "0.9.0")!!
        assertEquals("0.11.0", r.version)
        assertEquals(listOf("0.10.0"), r.changes.map { it.version })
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
}
