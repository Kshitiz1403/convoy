package app.convoy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Group links: what counts as one, and what Share sends. */
class JoinLinksTest {
    private val host = BuildConfig.JOIN_HOST

    @Test fun `reads the code from a group link`() {
        assertEquals("K7QX2M", JoinLinks.codeFrom("https://$host/join/K7QX2M"))
        assertEquals("K7QX2M", JoinLinks.codeFrom("https://$host/join/k7qx2m/"))
        assertEquals("K7QX2M", JoinLinks.codeFrom("https://${host.uppercase()}/join/K7QX2M?utm_source=whatsapp"))
    }

    @Test fun `anything else is not a group link`() {
        for (link in listOf(
            "http://$host/join/K7QX2M",          // not https
            "https://example.com/join/K7QX2M",   // someone else's site
            "https://$host.example.com/join/K7QX2M",
            "https://$host/join/K7QX2",          // five characters
            "https://$host/join/K7QX2MM",        // seven
            "https://$host/join/K7QX-M",
            "https://$host/K7QX2M",
            "https://$host/join/K7QX2M/extra",
            "not a link at all",
            "",
            null,
        )) assertNull(link, JoinLinks.codeFrom(link))
    }

    @Test fun `a shared link opens the same group`() {
        assertEquals("K7QX2M", JoinLinks.codeFrom(JoinLinks.forCode("K7QX2M")))
    }

    @Test fun `the share message has the link and the code`() {
        val text = JoinLinks.shareText("K7QX2M")
        assertTrue(text, text.contains("https://$host/join/K7QX2M"))
        assertTrue(text, text.contains("Code: K7QX2M"))
    }
}
