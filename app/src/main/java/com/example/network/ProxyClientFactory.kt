package com.example.network

import com.example.model.ProxyProfile
import com.example.model.ProxyType
import com.example.model.RoutingMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Authenticator
import okhttp3.Credentials
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.InetSocketAddress
import java.net.PasswordAuthentication
import java.net.Proxy
import java.util.concurrent.TimeUnit

data class ProxyTestOutcome(
    val isReachable: Boolean,
    val latencyMs: Long,
    val exitIp: String?,
    val error: String?
)

object ProxyClientFactory {

    fun resolveEffectiveProxy(
        mode: RoutingMode,
        selectedProxyId: String?,
        proxies: List<ProxyProfile>
    ): ProxyProfile? {
        return when (mode) {
            RoutingMode.DIRECT -> null
            RoutingMode.SINGLE -> proxies.firstOrNull { it.id == selectedProxyId && it.type != ProxyType.DIRECT }
            RoutingMode.FAILOVER_CHAIN -> {
                val enabled = proxies.filter { it.enabledInChain && it.type != ProxyType.DIRECT }
                enabled
                    .filter { it.isReachable == true }
                    .minByOrNull { it.lastLatencyMs ?: Long.MAX_VALUE }
                    ?: enabled.firstOrNull()
            }
        }
    }

    fun buildOkHttpClient(
        proxyProfile: ProxyProfile?,
        timeoutSeconds: Long = 12L
    ): OkHttpClient {
        val builder = OkHttpClient.Builder()
            .connectTimeout(timeoutSeconds, TimeUnit.SECONDS)
            .readTimeout(timeoutSeconds, TimeUnit.SECONDS)
            .writeTimeout(timeoutSeconds, TimeUnit.SECONDS)

        if (proxyProfile != null && proxyProfile.type != ProxyType.DIRECT) {
            val javaProxyType = when (proxyProfile.type) {
                ProxyType.SOCKS5 -> Proxy.Type.SOCKS
                ProxyType.HTTP, ProxyType.HTTPS -> Proxy.Type.HTTP
                ProxyType.DIRECT -> Proxy.Type.DIRECT
            }
            val proxy = Proxy(javaProxyType, InetSocketAddress(proxyProfile.host, proxyProfile.port))
            builder.proxy(proxy)

            if (proxyProfile.username.isNotBlank()) {
                if (proxyProfile.type == ProxyType.SOCKS5) {
                    java.net.Authenticator.setDefault(object : java.net.Authenticator() {
                        override fun getPasswordAuthentication(): PasswordAuthentication? {
                            return if (requestorType == RequestorType.PROXY ||
                                requestingHost.equals(proxyProfile.host, ignoreCase = true)
                            ) {
                                PasswordAuthentication(
                                    proxyProfile.username,
                                    proxyProfile.password.toCharArray()
                                )
                            } else {
                                null
                            }
                        }
                    })
                } else {
                    val credential = Credentials.basic(proxyProfile.username, proxyProfile.password)
                    builder.proxyAuthenticator(Authenticator { _, response ->
                        if (response.request.header("Proxy-Authorization") != null) {
                            null
                        } else {
                            response.request.newBuilder()
                                .header("Proxy-Authorization", credential)
                                .build()
                        }
                    })
                }
            }
        }
        return builder.build()
    }

    suspend fun testProxy(proxyProfile: ProxyProfile): ProxyTestOutcome = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        try {
            val client = buildOkHttpClient(proxyProfile, timeoutSeconds = 8L)
            val request = Request.Builder()
                .url("https://api.ipify.org?format=json")
                .header("User-Agent", "NetPulse/1.0")
                .build()

            client.newCall(request).execute().use { response ->
                val elapsed = (System.currentTimeMillis() - start).coerceAtLeast(1L)
                if (!response.isSuccessful) {
                    return@withContext ProxyTestOutcome(
                        isReachable = false,
                        latencyMs = elapsed,
                        exitIp = null,
                        error = "HTTP ${response.code}"
                    )
                }
                val body = response.body?.string().orEmpty()
                val ip = runCatching { JSONObject(body).optString("ip") }
                    .getOrNull()
                    ?.takeIf { it.isNotBlank() }
                ProxyTestOutcome(
                    isReachable = true,
                    latencyMs = elapsed,
                    exitIp = ip,
                    error = null
                )
            }
        } catch (e: Exception) {
            val elapsed = (System.currentTimeMillis() - start).coerceAtLeast(1L)
            ProxyTestOutcome(
                isReachable = false,
                latencyMs = elapsed,
                exitIp = null,
                error = e.message ?: e::class.java.simpleName
            )
        }
    }
}
