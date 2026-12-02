package com.example.model

enum class ProxyType(val label: String, val scheme: String) {
    DIRECT("Direct", ""),
    HTTP("HTTP", "http"),
    HTTPS("HTTPS", "https"),
    SOCKS5("SOCKS5", "socks5")
}

enum class RoutingMode(val label: String, val description: String) {
    DIRECT("Direct", "All diagnostics and browser traffic connect directly without a proxy."),
    SINGLE("Single Proxy", "Route diagnostics, relay, and browser through your chosen proxy."),
    FAILOVER_CHAIN("Failover Chain", "Automatically select the fastest reachable proxy from enabled nodes.")
}

data class ProxyProfile(
    val id: String,
    val name: String,
    val type: ProxyType,
    val host: String,
    val port: Int,
    val username: String = "",
    val password: String = "",
    val enabledInChain: Boolean = true,
    val lastLatencyMs: Long? = null,
    val lastExitIp: String? = null,
    val isReachable: Boolean? = null,
    val lastError: String? = null,
    val lastTestedAt: Long? = null
) {
    fun displayAddress(): String = if (type == ProxyType.DIRECT) "Direct Connection" else "${type.label} $host:$port"
}

data class TrafficFlowEntry(
    val id: Long,
    val timestampMs: Long,
    val method: String,
    val host: String,
    val port: Int,
    val protocol: String,
    val statusText: String,
    val isError: Boolean,
    val latencyMs: Long,
    val bytesOut: Long,
    val bytesIn: Long,
    val upstreamLabel: String,
    val detail: String = ""
)

data class BandwidthPoint(
    val timestampMs: Long,
    val rxBytesPerSec: Long,
    val txBytesPerSec: Long
)

data class ProxyRelayState(
    val isRunning: Boolean = false,
    val listenPort: Int = 8899,
    val activeConnections: Int = 0,
    val totalRequests: Long = 0,
    val totalBytesUp: Long = 0,
    val totalBytesDown: Long = 0,
    val upstreamLabel: String = "Direct",
    val lastError: String? = null
)

data class NetworkInterfaceSummary(
    val transportName: String = "Checking...",
    val isConnected: Boolean = false,
    val isValidated: Boolean = false,
    val isMetered: Boolean = false,
    val interfaceName: String = "—",
    val localAddresses: List<String> = emptyList(),
    val dnsServers: List<String> = emptyList(),
    val gateway: String = "—",
    val mtu: Int = 0,
    val linkDownKbps: Int = 0,
    val linkUpKbps: Int = 0,
    val systemProxy: String = "None"
)

data class PingSample(
    val sequence: Int,
    val rttMs: Long?,
    val status: String
)

data class PingResult(
    val host: String,
    val resolvedIp: String,
    val samples: List<PingSample>,
    val transmitted: Int,
    val received: Int,
    val minMs: Long?,
    val avgMs: Long?,
    val maxMs: Long?,
    val methodUsed: String
)

data class DnsRecord(
    val type: String,
    val name: String,
    val value: String,
    val ttlSeconds: Int?
)

data class PortCheckResult(
    val port: Int,
    val serviceName: String,
    val isOpen: Boolean,
    val latencyMs: Long,
    val note: String
)

data class TlsHttpReport(
    val url: String,
    val statusCode: Int,
    val statusMessage: String,
    val protocol: String,
    val totalTimeMs: Long,
    val viaProxyLabel: String,
    val tlsVersion: String?,
    val cipherSuite: String?,
    val certSubject: String?,
    val certIssuer: String?,
    val certValidUntil: String?,
    val headers: List<Pair<String, String>>,
    val bodySnippet: String
)

data class IpGeoAsnInfo(
    val ip: String,
    val asn: String,
    val org: String,
    val isp: String,
    val country: String,
    val region: String,
    val city: String
)

data class RdapInfo(
    val handle: String,
    val registrarOrRir: String,
    val statusList: List<String>,
    val registeredAt: String?,
    val updatedAt: String?,
    val expiresAt: String?,
    val nameservers: List<String>
)

data class CertLogSummary(
    val commonName: String,
    val issuerName: String,
    val notBefore: String,
    val notAfter: String
)

data class DomainSecurityPosture(
    val spfRecord: String?,
    val dmarcRecord: String?,
    val hasSecurityTxt: Boolean,
    val securityTxtSnippet: String?,
    val hasRobotsTxt: Boolean
)

data class OsintReport(
    val target: String,
    val isIpTarget: Boolean,
    val resolvedIps: List<String>,
    val geoAsn: IpGeoAsnInfo?,
    val rdap: RdapInfo?,
    val securityPosture: DomainSecurityPosture?,
    val discoveredHostnames: List<String>,
    val recentCerts: List<CertLogSummary>,
    val viaProxyLabel: String,
    val durationMs: Long
)

enum class TerminalLineType {
    COMMAND,
    OUTPUT,
    ERROR,
    INFO
}

data class TerminalLine(
    val id: Long,
    val text: String,
    val type: TerminalLineType
)

enum class DiagnosticToolTab(val label: String) {
    PING("Ping"),
    DNS("DNS"),
    PORTS("Ports"),
    TLS_HTTP("TLS & HTTP"),
    OSINT("OSINT")
}

enum class AiEngineMode(val label: String) {
    STRICT_ON_DEVICE("On-Device Only (Zero Server)"),
    AUTO_HYBRID("Hybrid (On-Device → Cloud Opt-In)"),
    GEMINI_NANO("Gemini Nano (AICore)"),
    LOCAL_ENDPOINT("Local Model Server"),
    FIREBASE_CLOUD("Gemini 3.8 Flash (Cloud Opt-In)")
}

enum class NanoAvailability {
    CHECKING,
    AVAILABLE,
    DOWNLOADABLE,
    DOWNLOADING,
    UNAVAILABLE
}

data class LocalLlmConfig(
    val engineMode: AiEngineMode = AiEngineMode.STRICT_ON_DEVICE,
    val allowCloudAi: Boolean = false,
    val localEndpointUrl: String = "http://127.0.0.1:11434",
    val localModelName: String = "llama3.2",
    val internetAccessEnabled: Boolean = true
)

data class WebSourceSnippet(
    val title: String,
    val url: String,
    val snippet: String,
    val kind: String
)

data class AiChatMessage(
    val id: Long,
    val isUser: Boolean,
    val text: String,
    val engineUsed: String = "",
    val sources: List<WebSourceSnippet> = emptyList(),
    val isStreaming: Boolean = false,
    val isError: Boolean = false
)
