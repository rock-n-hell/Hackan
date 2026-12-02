package com.example.network

import android.content.Context
import com.example.model.ProxyProfile
import com.example.model.RoutingMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit

sealed class ShellExecutionResult {
    data object ClearScreen : ShellExecutionResult()
    data class TextOutput(val lines: List<String>, val isError: Boolean = false) : ShellExecutionResult()
}

object LocalShellExecutor {

    private val allowedSystemCommands = setOf(
        "ip", "ping", "uname", "getprop", "df", "uptime", "id",
        "printenv", "env", "date", "whoami", "echo", "pwd", "ls", "cat"
    )

    suspend fun execute(
        rawCommand: String,
        context: Context,
        activeProxy: ProxyProfile?,
        routingMode: RoutingMode
    ): ShellExecutionResult = withContext(Dispatchers.IO) {
        val cmd = rawCommand.trim()
        if (cmd.isEmpty()) {
            return@withContext ShellExecutionResult.TextOutput(emptyList())
        }

        val parts = cmd.split(Regex("\\s+"))
        val head = parts[0].lowercase()
        val arg = parts.drop(1).joinToString(" ").trim()

        when (head) {
            "clear", "cls" -> ShellExecutionResult.ClearScreen

            "help", "?" -> ShellExecutionResult.TextOutput(
                listOf(
                    "NetPulse Diagnostic Console — Built-in Commands:",
                    "  netinfo            Show active device network interface & DNS",
                    "  proxy              Show active routing mode & proxy relay state",
                    "  ping <host>        Run 4-packet latency check (ICMP + TCP fallback)",
                    "  dns <host>         Resolve system + DoH DNS records",
                    "  headers <url>      Inspect HTTP status & response headers",
                    "  ssl <host>         Inspect TLS version, cipher & X.509 cert",
                    "  osint <host|ip>    Run RDAP, ASN/Geo, CT logs & security posture",
                    "  clear              Clear terminal buffer",
                    "",
                    "Android User-Space Utilities:",
                    "  ip addr | ip route | uname -a | getprop | df -h | uptime | id | date"
                )
            )

            "netinfo" -> {
                val info = NetworkDiagnosticsEngine.inspectDeviceNetwork(context)
                ShellExecutionResult.TextOutput(
                    listOf(
                        "Transport : ${info.transportName} (${if (info.isConnected) "Connected" else "Offline"})",
                        "Interface : ${info.interfaceName}",
                        "Local IPs : ${info.localAddresses.joinToString(", ").ifEmpty { "—" }}",
                        "Gateway   : ${info.gateway}",
                        "DNS       : ${info.dnsServers.joinToString(", ").ifEmpty { "—" }}",
                        "Sys Proxy : ${info.systemProxy}",
                        "Validated : ${info.isValidated}  |  Metered: ${info.isMetered}"
                    )
                )
            }

            "proxy" -> {
                val relay = TrafficFlowBus.relayState.value
                ShellExecutionResult.TextOutput(
                    listOf(
                        "Routing Mode : ${routingMode.label}",
                        "Active Node  : ${activeProxy?.displayAddress() ?: "Direct Connection"}",
                        "Local Relay  : ${if (relay.isRunning) "RUNNING on 127.0.0.1:${relay.listenPort}" else "STOPPED"}",
                        "Relayed Reqs : ${relay.totalRequests}  (Up ${relay.totalBytesUp} B / Down ${relay.totalBytesDown} B)"
                    )
                )
            }

            "dns" -> {
                val target = arg.ifBlank { "example.com" }
                val records = NetworkDiagnosticsEngine.lookupDns(target, activeProxy)
                if (records.isEmpty()) {
                    ShellExecutionResult.TextOutput(listOf("No DNS records found for $target"), isError = true)
                } else {
                    ShellExecutionResult.TextOutput(
                        listOf("DNS Records for $target:") +
                            records.map { r ->
                                val ttl = r.ttlSeconds?.let { " (TTL ${it}s)" } ?: ""
                                "  [${r.type.padEnd(9)}] ${r.value}$ttl"
                            }
                    )
                }
            }

            "ping" -> {
                val target = arg.ifBlank { "1.1.1.1" }
                val res = NetworkDiagnosticsEngine.runPing(target, count = 4)
                val lines = mutableListOf("PING ${res.host} (${res.resolvedIp}) via ${res.methodUsed}:")
                res.samples.forEach { s ->
                    lines.add("  seq=${s.sequence}  ${s.status}")
                }
                lines.add("Summary: ${res.received}/${res.transmitted} received, min/avg/max = ${res.minMs ?: "—"}/${res.avgMs ?: "—"}/${res.maxMs ?: "—"} ms")
                ShellExecutionResult.TextOutput(lines)
            }

            "headers", "ssl" -> {
                val target = arg.ifBlank { "https://example.com" }
                runCatching {
                    val report = NetworkDiagnosticsEngine.inspectTlsAndHttp(target, activeProxy)
                    val out = mutableListOf(
                        "URL      : ${report.url}",
                        "Status   : ${report.statusCode} ${report.statusMessage} (${report.protocol}, ${report.totalTimeMs}ms)",
                        "Via      : ${report.viaProxyLabel}",
                        "TLS      : ${report.tlsVersion ?: "None"} | ${report.cipherSuite ?: "—"}"
                    )
                    if (report.certSubject != null) {
                        out.add("Cert CN  : ${report.certSubject}")
                        out.add("Issuer   : ${report.certIssuer}")
                        out.add("Expires  : ${report.certValidUntil}")
                    }
                    if (head == "headers") {
                        out.add("Headers:")
                        report.headers.take(15).forEach { (k, v) ->
                            out.add("  $k: $v")
                        }
                    }
                    ShellExecutionResult.TextOutput(out)
                }.getOrElse { e ->
                    ShellExecutionResult.TextOutput(listOf("Error: ${e.message}"), isError = true)
                }
            }

            "osint" -> {
                val target = arg.ifBlank { "example.com" }
                runCatching {
                    val report = NetworkDiagnosticsEngine.runInfrastructureOsint(target, activeProxy)
                    val out = mutableListOf(
                        "OSINT Report for ${report.target} (${report.durationMs}ms via ${report.viaProxyLabel}):",
                        "  Resolved IPs : ${report.resolvedIps.joinToString(", ").ifEmpty { "—" }}"
                    )
                    report.geoAsn?.let { geo ->
                        out.add("  ASN / Org    : ${geo.asn} • ${geo.org}")
                        out.add("  Location     : ${geo.city}, ${geo.region}, ${geo.country}")
                    }
                    report.rdap?.let { r ->
                        out.add("  RDAP Handle  : ${r.handle} (${r.registrarOrRir})")
                        out.add("  Dates        : reg=${r.registeredAt ?: "—"} exp=${r.expiresAt ?: "—"}")
                        if (r.nameservers.isNotEmpty()) {
                            out.add("  Nameservers  : ${r.nameservers.joinToString(", ")}")
                        }
                    }
                    report.securityPosture?.let { s ->
                        out.add("  Security Txt : ${if (s.hasSecurityTxt) "Present" else "Absent"} | robots.txt: ${if (s.hasRobotsTxt) "Present" else "Absent"}")
                        out.add("  SPF          : ${s.spfRecord ?: "None"}")
                        out.add("  DMARC        : ${s.dmarcRecord ?: "None"}")
                    }
                    if (report.discoveredHostnames.isNotEmpty()) {
                        out.add("  CT Hostnames (${report.discoveredHostnames.size}): ${report.discoveredHostnames.take(8).joinToString(", ")}")
                    }
                    ShellExecutionResult.TextOutput(out)
                }.getOrElse { e ->
                    ShellExecutionResult.TextOutput(listOf("OSINT error: ${e.message}"), isError = true)
                }
            }

            else -> {
                if (head !in allowedSystemCommands || cmd.contains(";") || cmd.contains("&&") || cmd.contains("||") || cmd.contains("|") || cmd.contains("`")) {
                    ShellExecutionResult.TextOutput(
                        listOf(
                            "Unsupported or chained shell command: '$head'",
                            "Type 'help' for supported built-in and diagnostic commands."
                        ),
                        isError = true
                    )
                } else {
                    runSystemUtility(parts, context)
                }
            }
        }
    }

    private fun runSystemUtility(args: List<String>, context: Context): ShellExecutionResult {
        return try {
            val process = ProcessBuilder(args)
                .directory(context.filesDir)
                .redirectErrorStream(true)
                .start()

            val lines = mutableListOf<String>()
            BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
                var line = reader.readLine()
                while (line != null && lines.size < 120) {
                    lines.add(line)
                    line = reader.readLine()
                }
            }
            val finished = process.waitFor(5, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                lines.add("[Command timed out after 5s]")
            }
            if (lines.isEmpty()) lines.add("(no output)")
            ShellExecutionResult.TextOutput(lines, isError = finished && process.exitValue() != 0)
        } catch (e: Exception) {
            ShellExecutionResult.TextOutput(listOf("Exec error: ${e.message}"), isError = true)
        }
    }
}
