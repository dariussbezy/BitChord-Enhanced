package com.music.bitchord.data.sources

import com.music.bitchord.data.settings.PlatformSettings
import com.music.bitchord.data.sources.addon.AddonUrlCodec
import io.ktor.http.Url

/**
 * Whether BitChord will send plain HTTP to the addresses a person types in
 * themselves — addon and module source URLs — port of upstream
 * `data/sources/CleartextPolicy.kt`, with the local-network half made an
 * explicit opt-in.
 *
 * The line is drawn here rather than in the transport because the transport
 * cannot name address ranges, and an addon on a home server at 192.168.x.x is
 * the case that matters:
 *
 *  - `https` is always permitted;
 *  - plain `http` is permitted only to this machine, a private-network address
 *    (RFC 1918, CGNAT 100.64/10 as Tailscale uses, IPv6 unique-local) or a
 *    `.local` name — and only once the listener has opted in to local network
 *    sources at all. Never link-local (169.254/16, fe80::/10 — cloud metadata
 *    lives there). A public host, where plain HTTP puts the traffic and any
 *    addon token in its path on the open internet, only after the listener has
 *    said yes to exactly that: some addons are offered in no other way;
 *  - anything that is not http(s) at all is refused.
 *
 * The opt-in is the port's addition to upstream's build-flavour gate: on Apple
 * the platform already asks once for local network access
 * (`NSLocalNetworkUsageDescription`), and a source list that talks to the LAN
 * without the listener having said so would be a second, quieter yes. The
 * choice is stored in ordinary settings — it is a permission, not a credential.
 *
 * Enforcement lives at the two funnels that matter: the editor's save/test
 * path ([SourceResolverBridge]) refuses a URL this policy refuses, and the
 * request path ([AddonClient], [ModuleSource]) refuses it again at call time,
 * so a config stored by an older build fails with a say-why rather than
 * silently sending a token in the clear.
 */
object SourceHostPolicy {

    private const val KEY_LOCAL_NETWORK_OPT_IN_V1 = "local_network_opt_in_v1"
    private const val KEY_PLAIN_HTTP_OPT_IN_V1 = "plain_http_opt_in_v1"

    /** Whether the listener has said yes to public addresses without encryption. */
    fun plainHttpOptIn(): Boolean = PlatformSettings.getBoolean(KEY_PLAIN_HTTP_OPT_IN_V1, false)

    fun setPlainHttpOptIn(enabled: Boolean) = PlatformSettings.putBoolean(KEY_PLAIN_HTTP_OPT_IN_V1, enabled)

    /** Whether [url] is a plain http address out on the internet, which only [plainHttpOptIn] lets through. */
    fun isPublicPlainHttp(url: String): Boolean {
        val parsed = runCatching { Url(AddonUrlCodec.resolve(url).trim()) }.getOrNull() ?: return false
        return parsed.protocol.name.equals("http", ignoreCase = true) && parsed.host.isNotBlank() &&
            !HostAddress.isLinkLocalHost(parsed.host) && !HostAddress.isLocalNetworkHost(parsed.host)
    }

    /** Whether the listener has allowed sources on the local network at all. */
    fun localNetworkOptIn(): Boolean =
        PlatformSettings.getBoolean(KEY_LOCAL_NETWORK_OPT_IN_V1, false)

    fun setLocalNetworkOptIn(enabled: Boolean) {
        PlatformSettings.putBoolean(KEY_LOCAL_NETWORK_OPT_IN_V1, enabled)
    }

    /**
     * Whether [url] may be contacted at all under this policy.
     *
     * Judged on the address as written — see [HostAddress] for why a name is
     * never resolved here.
     */
    fun permits(url: String): Boolean = refusalFor(url) == null

    /**
     * Why [url] may not be contacted, as a line fit to show a user, or null
     * when it may.
     *
     * A share blob is decoded first, so the verdict is about the address the
     * blob carries rather than the blob's own opaque text.
     */
    fun refusalFor(url: String): String? {
        val trimmed = AddonUrlCodec.resolve(url).trim()
        if (trimmed.isEmpty()) return null // an empty field is the editor's problem, not this policy's
        val parsed = runCatching { Url(trimmed) }.getOrNull()
            ?: return "That is not a usable address"
        val scheme = parsed.protocol.name.lowercase()
        if (scheme != "http" && scheme != "https") {
            return "Sources must use http or https"
        }
        val host = parsed.host
        if (host.isBlank()) return "That address names no host"
        if (scheme == "https") return null
        if (HostAddress.isLinkLocalHost(host)) {
            return "Link-local addresses (169.254.x.x, fe80::) are never contacted — cloud metadata lives there"
        }
        if (!HostAddress.isLocalNetworkHost(host)) {
            return if (plainHttpOptIn()) null
            else "This address is not encrypted — allow it below, or use one that starts with https"
        }
        if (!localNetworkOptIn()) {
            return "Local network sources are off — allow them below before adding an http address on this network"
        }
        return null
    }
}
