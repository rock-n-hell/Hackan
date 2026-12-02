package com.example.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import com.example.model.CertLogSummary
import com.example.model.DnsRecord
import com.example.model.DomainSecurityPosture
import com.example.model.IpGeoAsnInfo
import com.example.model.NetworkInterfaceSummary
import com.example.model.OsintReport
import com.example.model.PingResult
import com.example.model.PingSample
import com.example.model.PortCheckResult
import com.example.model.ProxyProfile
import com.example.model.RdapInfo
import com.example.model.TlsHttpReport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.security.cert.X509Certificate
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object NetworkDiagnosticsEngine {

    fun inspectDeviceNetwork(context: Context): NetworkInterfaceSummary {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return NetworkInterfaceSummary(transportName = "Unavailable")
        val activeNetwork = cm.activeNetwork ?: return NetworkInterfaceSummary(
            transportName = "Offline",
            isConnected = false
        )
        val caps = cm.getNetworkCapabilities(activeNetwork)
        val link = cm.getLinkProperties(activeNetwork)

        val transport = when {
            caps == null -> "Unknown"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Cellular"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN Tunnel"
            else -> "Connected"
        }

        val addresses = link?.linkAddresses?.mapNotNull { it.address?.hostAddress }.orEmpty()
        val dnsList = link?.dnsServers?.mapNotNull { it.hostAddress }.orEmpty()
        val gateway = link?.routes?.firstOrNull { it.isDefaultRoute }?.gateway?.hostAddress ?: "—"
        val mtu = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) link?.mtu ?: 0 else 0
        val systemProxy = link?.httpProxy?.let { p ->
            if (!p.host.isNullOrBlank()) "${p.host}:${p.port}" else "None"
        } ?: "None"

        return NetworkInterfaceSummary(
            transportName = transport,
            isConnected = true,
            isValidated = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true,
            isMetered = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == false,
            interfaceName = link?.interfaceName ?: "—",
            localAddresses = addresses,
            dnsServers = dnsList,
            gateway = gateway,
            mtu = mtu,
            linkDownKbps = caps?.linkDownstreamBandwidthKbps ?: 0,
            linkUpKbps = caps?.linkUpstreamBandwidthKbps ?: 0,
            systemProxy = systemProxy
        )
    }

    suspend fun runPing(rawHost: String, count: Int = 5): PingResult = withContext(Dispatchers.IO) {
        val host = cleanHost(rawHost)
        val resolvedIp = runCatching { InetAddress.getByName(host).hostAddress ?: host }.getOrDefault(host)
        val samples = mutableListOf<PingSample>()
        var usedMethod = "ICMP (/system/bin/ping)"

        for (seq in 1..count) {
            val icmpMs = runSingleSystemPing(host)
            if (icmpMs != null) {
                samples.add(PingSample(seq, icmpMs, "Reply ${icmpMs}ms"))
            } else {
                // Fallback to TCP reachability timing (ports 443 / 80) when ICMP is blocked on emulator/carrier
                usedMethod = "TCP Connect Fallback (443/80)"
                val tcpMs = measureTcpConnect(resolvedIp, 443) ?: measureTcpConnect(resolvedIp, 80)
                if (tcpMs != null) {
                    samples.add(PingSample(seq, tcpMs, "TCP ${tcpMs}ms"))
                } else {
                    samples.add(PingSample(seq, null, "Timeout"))
                }
            }
        }

        val rtts = samples.mapNotNull { it.rttMs }
        PingResult(
            host = host,
            resolvedIp = resolvedIp,
            samples = samples,
            transmitted = count,
            received = rtts.size,
            minMs = rtts.minOrNull(),
            avgMs = if (rtts.isNotEmpty()) rtts.sum() / rtts.size else null,
            maxMs = rtts.maxOrNull(),
            methodUsed = usedMethod
        )
    }

    private fun runSingleSystemPing(host: String): Long? {
        return runCatching {
            val process = ProcessBuilder("/system/bin/ping", "-c", "1", "-W", "2", host)
                .redirectErrorStream(true)
                .start()
            val output = BufferedReader(InputStreamReader(process.inputStream)).use { it.readText() }
            val exit = process.waitFor()
            if (exit == 0) {
                val match = Regex("time=([0-9.]+)\\s*ms").find(output)
                match?.groupValues?.getOrNull(1)?.toDoubleOrNull()?.toLong()?.coerceAtLeast(1L) ?: 1L
            } else {
                null
            }
        }.getOrNull()
    }

    private fun measureTcpConnect(host: String, port: Int): Long? {
        return runCatching {
            val start = System.currentTimeMillis()
            Socket().use { socket ->
                socket.connect(InetSocketAddress(host, port), 2000)
            }
            (System.currentTimeMillis() - start).coerceAtLeast(1L)
        }.getOrNull()
    }

    suspend fun lookupDns(rawHost: String, activeProxy: ProxyProfile?): List<DnsRecord> = withContext(Dispatchers.IO) {
        val host = cleanHost(rawHost)
        val records = mutableListOf<DnsRecord>()

        // Local system resolver
        runCatching {
            InetAddress.getAllByName(host).forEach { addr ->
                val type = if (addr.hostAddress?.contains(":") == true) "AAAA (Sys)" else "A (Sys)"
                records.add(DnsRecord(type, host, addr.hostAddress ?: "", null))
            }
        }

        // DNS-over-HTTPS via Google Public DNS JSON API (respects active proxy!)
        val client = ProxyClientFactory.buildOkHttpClient(activeProxy, timeoutSeconds = 8L)
        val types = listOf("A", "AAAA", "CNAME", "MX", "TXT", "NS")
        coroutineScope {
            val dohResults = types.map { qType ->
                async {
                    runCatching {
                        val req = Request.Builder()
                            .url("https://dns.google/resolve?name=$host&type=$qType")
                            .header("Accept", "application/dns-json")
                            .build()
                        client.newCall(req).execute().use { resp ->
                            if (!resp.isSuccessful) return@use emptyList<DnsRecord>()
                            val json = JSONObject(resp.body?.string().orEmpty())
                            val answer = json.optJSONArray("Answer") ?: return@use emptyList<DnsRecord>()
                            buildList {
                                for (i in 0 until answer.length()) {
                                    val item = answer.getJSONObject(i)
                                    val data = item.optString("data", "")
                                    val ttl = if (item.has("TTL")) item.optInt("TTL") else null
                                    if (data.isNotBlank()) {
                                        add(
                                            DnsRecord(
                                                type = qType,
                                                name = item.optString("name", host),
                                                value = data,
                                                ttlSeconds = ttl
                                            )
                                        )
                                    }
                                }
                            }
                        }
                    }.getOrDefault(emptyList())
                }
            }.awaitAll().flatten()
            records.addAll(dohResults)
        }

        records.distinctBy { "${it.type}:${it.value}" }
    }

    suspend fun checkPorts(rawHost: String, ports: List<Int>): List<PortCheckResult> = withContext(Dispatchers.IO) {
        val host = cleanHost(rawHost)
        val resolvedIp = runCatching { InetAddress.getByName(host).hostAddress ?: host }.getOrDefault(host)

        coroutineScope {
            ports.distinct().map { port ->
                async {
                    val start = System.currentTimeMillis()
                    val (open, note) = try {
                        Socket().use { sock ->
                            sock.connect(InetSocketAddress(resolvedIp, port), 1800)
                        }
                        true to "Listening / Reachable"
                    } catch (e: Exception) {
                        false to (e.message?.take(45) ?: "Closed / Timeout")
                    }
                    val elapsed = (System.currentTimeMillis() - start).coerceAtLeast(1L)
                    PortCheckResult(
                        port = port,
                        serviceName = knownServiceName(port),
                        isOpen = open,
                        latencyMs = elapsed,
                        note = note
                    )
                }
            }.awaitAll().sortedBy { it.port }
        }
    }

    suspend fun inspectTlsAndHttp(rawUrl: String, activeProxy: ProxyProfile?): TlsHttpReport = withContext(Dispatchers.IO) {
        val targetUrl = normalizeUrl(rawUrl)
        val client = ProxyClientFactory.buildOkHttpClient(activeProxy, timeoutSeconds = 12L)
        val start = System.currentTimeMillis()
        val request = Request.Builder()
            .url(targetUrl)
            .header("User-Agent", "NetPulse-Inspector/1.0")
            .build()

        client.newCall(request).execute().use { resp ->
            val elapsed = (System.currentTimeMillis() - start).coerceAtLeast(1L)
            val handshake = resp.handshake
            val x509 = handshake?.peerCertificates?.firstOrNull() as? X509Certificate
            val dateFmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)

            val headers = (0 until resp.headers.size).map { idx ->
                resp.headers.name(idx) to resp.headers.value(idx)
            }
            val bodyPreview = runCatching {
                resp.peekBody(1024L).string()
            }.getOrDefault("")

            TlsHttpReport(
                url = resp.request.url.toString(),
                statusCode = resp.code,
                statusMessage = resp.message.ifBlank { "OK" },
                protocol = resp.protocol.toString().uppercase(),
                totalTimeMs = elapsed,
                viaProxyLabel = activeProxy?.displayAddress() ?: "Direct",
                tlsVersion = handshake?.tlsVersion?.javaName,
                cipherSuite = handshake?.cipherSuite?.javaName,
                certSubject = x509?.subjectX500Principal?.name,
                certIssuer = x509?.issuerX500Principal?.name,
                certValidUntil = x509?.notAfter?.let { dateFmt.format(Date(it.time)) },
                headers = headers,
                bodySnippet = bodyPreview
            )
        }
    }

    suspend fun runInfrastructureOsint(rawTarget: String, activeProxy: ProxyProfile?): OsintReport = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        val target = cleanHost(rawTarget).lowercase()
        val isIp = Regex("""^(\d{1,3}\.){3}\d{1,3}$""").matches(target) || target.contains(":")
        val client = ProxyClientFactory.buildOkHttpClient(activeProxy, timeoutSeconds = 12L)

        val resolvedIps = if (isIp) {
            listOf(target)
        } else {
            runCatching {
                InetAddress.getAllByName(target).mapNotNull { it.hostAddress }.distinct()
            }.getOrDefault(emptyList())
        }
        val primaryIp = resolvedIps.firstOrNull()

        coroutineScope {
            val geoDeferred = async {
                primaryIp?.let { fetchGeoAsn(client, it) }
            }
            val rdapDeferred = async {
                fetchRdap(client, target, isIp)
            }
            val securityDeferred = async {
                if (!isIp) fetchDomainSecurityPosture(client, target) else null
            }
            val ctDeferred = async {
                if (!isIp) fetchCertificateTransparency(client, target) else (emptyList<String>() to emptyList())
            }

            val geo = geoDeferred.await()
            val rdap = rdapDeferred.await()
            val sec = securityDeferred.await()
            val (hostnames, certs) = ctDeferred.await()
            val elapsed = (System.currentTimeMillis() - start).coerceAtLeast(1L)

            OsintReport(
                target = target,
                isIpTarget = isIp,
                resolvedIps = resolvedIps,
                geoAsn = geo,
                rdap = rdap,
                securityPosture = sec,
                discoveredHostnames = hostnames,
                recentCerts = certs,
                viaProxyLabel = activeProxy?.displayAddress() ?: "Direct",
                durationMs = elapsed
            )
        }
    }

    private fun fetchGeoAsn(client: okhttp3.OkHttpClient, ip: String): IpGeoAsnInfo? {
        return runCatching {
            val req = Request.Builder()
                .url("https://ipwho.is/$ip")
                .header("User-Agent", "NetPulse-OSINT/1.0")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val json = JSONObject(resp.body?.string().orEmpty())
                if (!json.optBoolean("success", true)) return@use null
                val conn = json.optJSONObject("connection")
                val asnNum = conn?.optInt("asn", 0) ?: 0
                IpGeoAsnInfo(
                    ip = json.optString("ip", ip),
                    asn = if (asnNum > 0) "AS$asnNum" else "—",
                    org = conn?.optString("org", "").orEmpty().ifBlank { "—" },
                    isp = conn?.optString("isp", "").orEmpty().ifBlank { "—" },
                    country = json.optString("country", "—"),
                    region = json.optString("region", "—"),
                    city = json.optString("city", "—")
                )
            }
        }.getOrNull()
    }

    private fun fetchRdap(client: okhttp3.OkHttpClient, target: String, isIp: Boolean): RdapInfo? {
        val url = if (isIp) "https://rdap.org/ip/$target" else "https://rdap.org/domain/$target"
        return runCatching {
            val req = Request.Builder()
                .url(url)
                .header("Accept", "application/rdap+json, application/json")
                .header("User-Agent", "NetPulse-OSINT/1.0")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val json = JSONObject(resp.body?.string().orEmpty())
                val handle = json.optString("handle", json.optString("ldhName", target)).ifBlank { target }

                val statusList = mutableListOf<String>()
                val statusArr = json.optJSONArray("status")
                if (statusArr != null) {
                    for (i in 0 until statusArr.length()) {
                        statusList.add(statusArr.optString(i))
                    }
                }

                var registeredAt: String? = null
                var updatedAt: String? = null
                var expiresAt: String? = null
                val events = json.optJSONArray("events")
                if (events != null) {
                    for (i in 0 until events.length()) {
                        val ev = events.optJSONObject(i) ?: continue
                        val action = ev.optString("eventAction").lowercase()
                        val date = ev.optString("eventDate").take(10)
                        when {
                            action.contains("registration") -> registeredAt = date
                            action.contains("last changed") -> updatedAt = date
                            action.contains("expiration") -> expiresAt = date
                        }
                    }
                }

                val nameservers = mutableListOf<String>()
                val nsArr = json.optJSONArray("nameservers")
                if (nsArr != null) {
                    for (i in 0 until nsArr.length()) {
                        val ldh = nsArr.optJSONObject(i)?.optString("ldhName").orEmpty()
                        if (ldh.isNotBlank()) nameservers.add(ldh.lowercase())
                    }
                }

                val registrar = extractRdapEntityName(json.optJSONArray("entities"))
                    ?: json.optString("name", "").ifBlank { "Public Registry" }

                RdapInfo(
                    handle = handle,
                    registrarOrRir = registrar,
                    statusList = statusList.take(5),
                    registeredAt = registeredAt,
                    updatedAt = updatedAt,
                    expiresAt = expiresAt,
                    nameservers = nameservers.take(6)
                )
            }
        }.getOrNull()
    }

    private fun extractRdapEntityName(entities: JSONArray?): String? {
        if (entities == null) return null
        for (i in 0 until entities.length()) {
            val entity = entities.optJSONObject(i) ?: continue
            val vcard = entity.optJSONArray("vcardArray")?.optJSONArray(1) ?: continue
            for (j in 0 until vcard.length()) {
                val prop = vcard.optJSONArray(j) ?: continue
                if (prop.optString(0) == "fn") {
                    val fn = prop.optString(3)
                    if (fn.isNotBlank()) return fn
                }
            }
        }
        return null
    }

    private fun fetchDomainSecurityPosture(client: okhttp3.OkHttpClient, domain: String): DomainSecurityPosture {
        val spf = querySingleDohTxt(client, domain, "v=spf1")
        val dmarc = querySingleDohTxt(client, "_dmarc.$domain", "v=dmarc1")

        var hasSecTxt = false
        var secSnippet: String? = null
        runCatching {
            val req = Request.Builder()
                .url("https://$domain/.well-known/security.txt")
                .header("User-Agent", "NetPulse-OSINT/1.0")
                .build()
            client.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val text = resp.body?.string().orEmpty().trim()
                    if (text.contains("Contact:", ignoreCase = true) || !text.startsWith("<")) {
                        hasSecTxt = text.isNotBlank()
                        secSnippet = text.lines().take(5).joinToString("\n")
                    }
                }
            }
        }

        var hasRobots = false
        runCatching {
            val req = Request.Builder()
                .url("https://$domain/robots.txt")
                .header("User-Agent", "NetPulse-OSINT/1.0")
                .build()
            client.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val text = resp.body?.string().orEmpty()
                    hasRobots = text.contains("User-agent", ignoreCase = true) ||
                        text.contains("Disallow", ignoreCase = true) ||
                        text.contains("Allow", ignoreCase = true)
                }
            }
        }

        return DomainSecurityPosture(
            spfRecord = spf,
            dmarcRecord = dmarc,
            hasSecurityTxt = hasSecTxt,
            securityTxtSnippet = secSnippet,
            hasRobotsTxt = hasRobots
        )
    }

    private fun querySingleDohTxt(client: okhttp3.OkHttpClient, name: String, prefixMatch: String): String? {
        return runCatching {
            val req = Request.Builder()
                .url("https://dns.google/resolve?name=$name&type=TXT")
                .header("Accept", "application/dns-json")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val json = JSONObject(resp.body?.string().orEmpty())
                val answer = json.optJSONArray("Answer") ?: return@use null
                for (i in 0 until answer.length()) {
                    val data = answer.optJSONObject(i)?.optString("data").orEmpty().trim('"')
                    if (data.contains(prefixMatch, ignoreCase = true)) {
                        return@use data
                    }
                }
                null
            }
        }.getOrNull()
    }

    private fun fetchCertificateTransparency(
        client: okhttp3.OkHttpClient,
        domain: String
    ): Pair<List<String>, List<CertLogSummary>> {
        return runCatching {
            val req = Request.Builder()
                .url("https://crt.sh/?q=%25.$domain&output=json")
                .header("User-Agent", "NetPulse-OSINT/1.0")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use emptyList<String>() to emptyList<CertLogSummary>()
                val raw = resp.body?.string().orEmpty().trim()
                if (!raw.startsWith("[")) return@use emptyList<String>() to emptyList<CertLogSummary>()

                val arr = JSONArray(raw)
                val hostnames = linkedSetOf<String>()
                val certs = mutableListOf<CertLogSummary>()
                val limit = minOf(arr.length(), 60)

                for (i in 0 until limit) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val nameValue = obj.optString("name_value")
                    nameValue.split('\n', ',').forEach { rawName ->
                        val cleaned = rawName.trim().lowercase().removePrefix("*.")
                        if (cleaned.isNotBlank() && cleaned.endsWith(domain) && hostnames.size < 30) {
                            hostnames.add(cleaned)
                        }
                    }
                    if (certs.size < 6) {
                        certs.add(
                            CertLogSummary(
                                commonName = obj.optString("common_name", domain),
                                issuerName = obj.optString("issuer_name", "Unknown CA")
                                    .substringAfter("O=").substringBefore(",").ifBlank { "Certificate Authority" },
                                notBefore = obj.optString("not_before").take(10),
                                notAfter = obj.optString("not_after").take(10)
                            )
                        )
                    }
                }
                hostnames.toList() to certs
            }
        }.getOrDefault(emptyList<String>() to emptyList())
    }

    fun cleanHost(input: String): String {
        return input.trim()
            .removePrefix("https://")
            .removePrefix("http://")
            .substringBefore("/")
            .substringBefore(":")
            .ifBlank { "example.com" }
    }

    fun normalizeUrl(input: String): String {
        val trimmed = input.trim().ifBlank { "https://example.com" }
        return if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            trimmed
        } else {
            "https://$trimmed"
        }
    }

    private fun knownServiceName(port: Int): String = when (port) {
        21 -> "FTP"
        22 -> "SSH"
        25 -> "SMTP"
        53 -> "DNS"
        80 -> "HTTP"
        110 -> "POP3"
        143 -> "IMAP"
        443 -> "HTTPS"
        465 -> "SMTPS"
        587 -> "Submission"
        993 -> "IMAPS"
        1080 -> "SOCKS"
        3128 -> "HTTP Proxy"
        3306 -> "MySQL"
        5432 -> "PostgreSQL"
        8080 -> "HTTP-Alt"
        8443 -> "HTTPS-Alt"
        8899 -> "Local Relay"
        else -> "TCP/$port"
    }
}
