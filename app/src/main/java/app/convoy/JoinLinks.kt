package app.convoy

import java.net.URI

/**
 * Links that open Convoy to join a group: https://convoy-57bb8.web.app/join/K7QX2M.
 *
 * With Convoy installed, Android opens these straight in the app (the site's assetlinks.json says the
 * link belongs to it). Without it, the same address is a web page showing the code and a download.
 */
object JoinLinks {
    private val PATH = Regex("^/join/([A-Za-z0-9]{6})/?$")

    fun forCode(code: String) = "https://${BuildConfig.JOIN_HOST}/join/$code"

    /** What Share sends. The code is spelled out too, for anyone typing it in. */
    fun shareText(code: String) = "Join my Convoy ride group: ${forCode(code)}\nCode: $code"

    /** The group code in a join link ("k7qx2m" → "K7QX2M"), or null if [link] isn't one. */
    fun codeFrom(link: String?): String? {
        val uri = runCatching { URI(link ?: return null) }.getOrNull() ?: return null
        if (uri.scheme?.lowercase() != "https" || !uri.host.equals(BuildConfig.JOIN_HOST, ignoreCase = true)) return null
        return PATH.find(uri.path ?: return null)?.groupValues?.get(1)?.uppercase()
    }
}
