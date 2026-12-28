package com.music.bitchord.data.proxy

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import java.net.Authenticator
import java.net.InetSocketAddress
import java.net.PasswordAuthentication
import java.net.Proxy
import java.util.concurrent.ConcurrentHashMap

/**
 * One client whose every connection goes through [config]'s proxy. The host's
 * name goes to the proxy unresolved, and a proxy that is down fails the request:
 * nothing connects directly instead.
 */
internal actual fun newProxiedHttpClient(config: ProxyConfig): HttpClient = HttpClient(OkHttp) {
    engine {
        config {
            val address = InetSocketAddress.createUnresolved(config.host, config.port)
            if (config.protocol == ProxyProtocol.SOCKS5) {
                SocksLogins.remember(config)
                proxy(Proxy(Proxy.Type.SOCKS, address))
            } else {
                proxy(Proxy(Proxy.Type.HTTP, address))
                if (config.username.isNotEmpty()) {
                    val login = okhttp3.Credentials.basic(config.username, config.password)
                    proxyAuthenticator { _, response ->
                        // Refused with it already: asking again would go on forever.
                        if (response.request.header("Proxy-Authorization") != null) null
                        else response.request.newBuilder().header("Proxy-Authorization", login).build()
                    }
                }
            }
        }
    }
    followRedirects = false
    expectSuccess = false
    install(HttpTimeout)
}.apply { installProxyAwareRedirects(ClientRoute.Proxied(config)) }

/** Java asks one place in the process for a SOCKS login: this answers for the proxies set here only. */
private object SocksLogins : Authenticator() {
    private val logins = ConcurrentHashMap<String, PasswordAuthentication>()

    fun remember(config: ProxyConfig) {
        val key = "${config.host.lowercase()}:${config.port}"
        if (config.username.isEmpty()) logins.remove(key)
        else logins[key] = PasswordAuthentication(config.username, config.password.toCharArray())
        setDefault(this)
    }

    override fun getPasswordAuthentication(): PasswordAuthentication? =
        logins["${requestingHost?.lowercase()}:$requestingPort"]
}
