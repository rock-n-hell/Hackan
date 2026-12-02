package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.model.AiEngineMode
import com.example.model.LocalLlmConfig
import com.example.model.ProxyProfile
import com.example.model.ProxyType
import com.example.model.RoutingMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

private val Context.netPulseDataStore: DataStore<Preferences> by preferencesDataStore(name = "netpulse_prefs")

data class StoredProxySettings(
    val proxies: List<ProxyProfile> = emptyList(),
    val selectedProxyId: String? = null,
    val routingMode: RoutingMode = RoutingMode.DIRECT,
    val routeBrowserViaRelay: Boolean = true,
    val recentHosts: List<String> = listOf("example.com", "1.1.1.1", "api.ipify.org"),
    val localLlmConfig: LocalLlmConfig = LocalLlmConfig()
)

class ProxyPreferencesRepository(private val context: Context) {

    private object Keys {
        val PROXIES_JSON = stringPreferencesKey("proxies_json")
        val SELECTED_PROXY_ID = stringPreferencesKey("selected_proxy_id")
        val ROUTING_MODE = stringPreferencesKey("routing_mode")
        val ROUTE_BROWSER_VIA_RELAY = booleanPreferencesKey("route_browser_via_relay")
        val RECENT_HOSTS = stringPreferencesKey("recent_hosts_json")
        val AI_ENGINE_MODE = stringPreferencesKey("ai_engine_mode")
        val AI_ALLOW_CLOUD = booleanPreferencesKey("ai_allow_cloud")
        val AI_LOCAL_URL = stringPreferencesKey("ai_local_url")
        val AI_LOCAL_MODEL = stringPreferencesKey("ai_local_model")
        val AI_INTERNET_ACCESS = booleanPreferencesKey("ai_internet_access")
    }

    val settingsFlow: Flow<StoredProxySettings> = context.netPulseDataStore.data.map { prefs ->
        val proxies = parseProxies(prefs[Keys.PROXIES_JSON])
        val selectedId = prefs[Keys.SELECTED_PROXY_ID]
        val mode = prefs[Keys.ROUTING_MODE]?.let { runCatching { RoutingMode.valueOf(it) }.getOrNull() }
            ?: RoutingMode.DIRECT
        val routeViaRelay = prefs[Keys.ROUTE_BROWSER_VIA_RELAY] ?: true
        val recentHosts = parseStringList(prefs[Keys.RECENT_HOSTS])
            .ifEmpty { listOf("example.com", "1.1.1.1", "api.ipify.org") }
        val allowCloud = prefs[Keys.AI_ALLOW_CLOUD] ?: false
        val aiMode = prefs[Keys.AI_ENGINE_MODE]?.let { raw ->
            if (!allowCloud && (raw == "AUTO_HYBRID" || raw == "AUTO_ON_DEVICE" || raw == "FIREBASE_CLOUD")) {
                AiEngineMode.STRICT_ON_DEVICE
            } else {
                runCatching { AiEngineMode.valueOf(raw) }.getOrNull()
            }
        } ?: AiEngineMode.STRICT_ON_DEVICE
        val llmConfig = LocalLlmConfig(
            engineMode = aiMode,
            allowCloudAi = allowCloud,
            localEndpointUrl = prefs[Keys.AI_LOCAL_URL] ?: "http://127.0.0.1:11434",
            localModelName = prefs[Keys.AI_LOCAL_MODEL] ?: "llama3.2",
            internetAccessEnabled = prefs[Keys.AI_INTERNET_ACCESS] ?: true
        )

        StoredProxySettings(
            proxies = proxies,
            selectedProxyId = selectedId,
            routingMode = mode,
            routeBrowserViaRelay = routeViaRelay,
            recentHosts = recentHosts,
            localLlmConfig = llmConfig
        )
    }

    suspend fun saveProxies(proxies: List<ProxyProfile>) {
        val arr = JSONArray()
        proxies.forEach { p ->
            arr.put(
                JSONObject().apply {
                    put("id", p.id)
                    put("name", p.name)
                    put("type", p.type.name)
                    put("host", p.host)
                    put("port", p.port)
                    put("username", p.username)
                    put("password", p.password)
                    put("enabledInChain", p.enabledInChain)
                    p.lastLatencyMs?.let { put("lastLatencyMs", it) }
                    p.lastExitIp?.let { put("lastExitIp", it) }
                    p.isReachable?.let { put("isReachable", it) }
                    p.lastError?.let { put("lastError", it) }
                    p.lastTestedAt?.let { put("lastTestedAt", it) }
                }
            )
        }
        context.netPulseDataStore.edit { prefs ->
            prefs[Keys.PROXIES_JSON] = arr.toString()
        }
    }

    suspend fun setRoutingMode(mode: RoutingMode) {
        context.netPulseDataStore.edit { prefs ->
            prefs[Keys.ROUTING_MODE] = mode.name
        }
    }

    suspend fun setSelectedProxyId(proxyId: String?) {
        context.netPulseDataStore.edit { prefs ->
            if (proxyId == null) {
                prefs.remove(Keys.SELECTED_PROXY_ID)
            } else {
                prefs[Keys.SELECTED_PROXY_ID] = proxyId
            }
        }
    }

    suspend fun setRouteBrowserViaRelay(enabled: Boolean) {
        context.netPulseDataStore.edit { prefs ->
            prefs[Keys.ROUTE_BROWSER_VIA_RELAY] = enabled
        }
    }

    suspend fun saveLocalLlmConfig(config: LocalLlmConfig) {
        context.netPulseDataStore.edit { prefs ->
            prefs[Keys.AI_ENGINE_MODE] = config.engineMode.name
            prefs[Keys.AI_ALLOW_CLOUD] = config.allowCloudAi
            prefs[Keys.AI_LOCAL_URL] = config.localEndpointUrl.trim()
            prefs[Keys.AI_LOCAL_MODEL] = config.localModelName.trim()
            prefs[Keys.AI_INTERNET_ACCESS] = config.internetAccessEnabled
        }
    }

    suspend fun wipeAllData() {
        context.netPulseDataStore.edit { prefs ->
            prefs.clear()
        }
    }

    suspend fun addRecentHost(host: String) {
        val cleaned = host.trim()
        if (cleaned.isEmpty()) return
        context.netPulseDataStore.edit { prefs ->
            val current = parseStringList(prefs[Keys.RECENT_HOSTS]).toMutableList()
            current.removeAll { it.equals(cleaned, ignoreCase = true) }
            current.add(0, cleaned)
            val trimmed = current.take(6)
            val arr = JSONArray()
            trimmed.forEach { arr.put(it) }
            prefs[Keys.RECENT_HOSTS] = arr.toString()
        }
    }

    private fun parseProxies(json: String?): List<ProxyProfile> {
        if (json.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(json)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val type = runCatching {
                        ProxyType.valueOf(obj.optString("type", ProxyType.HTTP.name))
                    }.getOrDefault(ProxyType.HTTP)
                    add(
                        ProxyProfile(
                            id = obj.getString("id"),
                            name = obj.optString("name", "Proxy"),
                            type = type,
                            host = obj.optString("host", ""),
                            port = obj.optInt("port", 8080),
                            username = obj.optString("username", ""),
                            password = obj.optString("password", ""),
                            enabledInChain = obj.optBoolean("enabledInChain", true),
                            lastLatencyMs = if (obj.has("lastLatencyMs")) obj.getLong("lastLatencyMs") else null,
                            lastExitIp = if (obj.has("lastExitIp")) obj.getString("lastExitIp") else null,
                            isReachable = if (obj.has("isReachable")) obj.getBoolean("isReachable") else null,
                            lastError = if (obj.has("lastError")) obj.getString("lastError") else null,
                            lastTestedAt = if (obj.has("lastTestedAt")) obj.getLong("lastTestedAt") else null
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun parseStringList(json: String?): List<String> {
        if (json.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(json)
            buildList {
                for (i in 0 until arr.length()) {
                    add(arr.getString(i))
                }
            }
        }.getOrDefault(emptyList())
    }
}
