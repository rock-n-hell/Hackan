package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CellTower
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Router
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.TravelExplore
import androidx.compose.material.icons.rounded.VpnKey
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.model.DiagnosticToolTab
import com.example.model.DnsRecord
import com.example.model.NetworkInterfaceSummary
import com.example.model.OsintReport
import com.example.model.PingResult
import com.example.model.PingSample
import com.example.model.PortCheckResult
import com.example.model.TlsHttpReport
import com.example.ui.NetPulseUiState
import com.example.ui.theme.JetBrainsMonoFamily

@Composable
fun DiagnosticsScreen(
    uiState: NetPulseUiState,
    onRefreshNetwork: () -> Unit,
    onSelectTool: (DiagnosticToolTab) -> Unit,
    onTargetChange: (String) -> Unit,
    onPortsChange: (String) -> Unit,
    onRunDiagnostic: () -> Unit,
    onOpenProxiesTab: () -> Unit,
    modifier: Modifier = Modifier
) {
    val focusManager = LocalFocusManager.current
    val diag = uiState.diagnostics

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            NetworkHeroCard(
                info = uiState.networkInfo,
                activeProxyLabel = uiState.activeProxy?.displayAddress() ?: "Direct Connection",
                routingModeLabel = uiState.proxySettings.routingMode.label,
                onRefresh = onRefreshNetwork,
                onOpenProxies = onOpenProxiesTab
            )
        }

        item {
            // Tool Selector Row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                DiagnosticToolTab.entries.forEach { tab ->
                    val selected = diag.selectedTool == tab
                    FilterChip(
                        selected = selected,
                        onClick = { onSelectTool(tab) },
                        label = {
                            Text(
                                text = tab.label,
                                style = MaterialTheme.typography.labelLarge
                            )
                        },
                        leadingIcon = {
                            val icon = when (tab) {
                                DiagnosticToolTab.PING -> Icons.Rounded.Speed
                                DiagnosticToolTab.DNS -> Icons.Rounded.Dns
                                DiagnosticToolTab.PORTS -> Icons.Rounded.Router
                                DiagnosticToolTab.TLS_HTTP -> Icons.Rounded.Security
                                DiagnosticToolTab.OSINT -> Icons.Rounded.TravelExplore
                            }
                            Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp))
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            selectedLeadingIconColor = MaterialTheme.colorScheme.primary
                        ),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("diag_tab_${tab.name.lowercase()}")
                    )
                }
            }
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                shape = MaterialTheme.shapes.large
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OutlinedTextField(
                        value = diag.targetInput,
                        onValueChange = onTargetChange,
                        label = {
                            Text(
                                if (diag.selectedTool == DiagnosticToolTab.TLS_HTTP) {
                                    "Target URL or Domain"
                                } else {
                                    "Target Hostname or IP"
                                }
                            )
                        },
                        placeholder = { Text("example.com or 1.1.1.1") },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = JetBrainsMonoFamily),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                        keyboardActions = KeyboardActions(onGo = {
                            focusManager.clearFocus()
                            onRunDiagnostic()
                        }),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("diag_target_input")
                    )

                    // Recent target chips
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        uiState.proxySettings.recentHosts.forEach { host ->
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { onTargetChange(host) }
                            ) {
                                Text(
                                    text = host,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }

                    AnimatedVisibility(visible = diag.selectedTool == DiagnosticToolTab.PORTS) {
                        OutlinedTextField(
                            value = diag.portsInput,
                            onValueChange = onPortsChange,
                            label = { Text("TCP Ports (comma-separated, max 24)") },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = JetBrainsMonoFamily),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("diag_ports_input")
                        )
                    }

                    Button(
                        onClick = {
                            focusManager.clearFocus()
                            onRunDiagnostic()
                        },
                        enabled = !diag.isRunning,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("diag_run_button"),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        )
                    ) {
                        if (diag.isRunning) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                            Spacer(Modifier.width(10.dp))
                            Text("Running ${diag.selectedTool.label}...")
                        } else {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("Run ${diag.selectedTool.label} Check")
                        }
                    }

                    if (diag.errorMessage != null) {
                        Surface(
                            color = MaterialTheme.colorScheme.errorContainer,
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = diag.errorMessage,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }
                }
            }
        }

        // Results Section
        when (diag.selectedTool) {
            DiagnosticToolTab.PING -> {
                item {
                    val result = diag.pingResult
                    if (result == null) {
                        DiagnosticEmptyState(
                            icon = Icons.Rounded.Speed,
                            title = "Latency & Packet Reachability",
                            subtitle = "Measures round-trip time via ICMP ping with automatic TCP connect fallback."
                        )
                    } else {
                        PingResultCard(result)
                    }
                }
            }

            DiagnosticToolTab.DNS -> {
                item {
                    if (diag.dnsRecords.isEmpty()) {
                        DiagnosticEmptyState(
                            icon = Icons.Rounded.Dns,
                            title = "System & DoH DNS Inspector",
                            subtitle = "Queries system resolver and DNS-over-HTTPS for A, AAAA, CNAME, MX, TXT, and NS records."
                        )
                    } else {
                        DnsRecordsCard(diag.dnsRecords)
                    }
                }
            }

            DiagnosticToolTab.PORTS -> {
                item {
                    if (diag.portResults.isEmpty()) {
                        DiagnosticEmptyState(
                            icon = Icons.Rounded.Router,
                            title = "TCP Port Reachability Tester",
                            subtitle = "Checks whether standard or custom TCP service ports respond on your target host."
                        )
                    } else {
                        PortResultsCard(diag.portResults)
                    }
                }
            }

            DiagnosticToolTab.TLS_HTTP -> {
                item {
                    val report = diag.tlsHttpReport
                    if (report == null) {
                        DiagnosticEmptyState(
                            icon = Icons.Rounded.Lock,
                            title = "TLS Certificate & HTTP Header Inspector",
                            subtitle = "Inspects TLS version, cipher suite, X.509 certificate dates, and HTTP response headers through your active proxy."
                        )
                    } else {
                        TlsHttpReportCard(report)
                    }
                }
            }

            DiagnosticToolTab.OSINT -> {
                item {
                    val report = diag.osintReport
                    if (report == null) {
                        DiagnosticEmptyState(
                            icon = Icons.Rounded.TravelExplore,
                            title = "Public Infrastructure OSINT",
                            subtitle = "Gathers RDAP domain/IP registration, ASN & geolocation, Certificate Transparency subdomains (crt.sh), and SPF/DMARC/security.txt posture."
                        )
                    } else {
                        OsintReportCard(
                            report = report,
                            onSelectHostname = onTargetChange
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun NetworkHeroCard(
    info: NetworkInterfaceSummary,
    activeProxyLabel: String,
    routingModeLabel: String,
    onRefresh: () -> Unit,
    onOpenProxies: () -> Unit
) {
    val accent = MaterialTheme.colorScheme.primary
    val surface = MaterialTheme.colorScheme.surfaceContainer
    Card(
        shape = MaterialTheme.shapes.large,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        colors = CardDefaults.cardColors(containerColor = surface),
        modifier = Modifier.fillMaxWidth()
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.linearGradient(
                        colors = listOf(
                            accent.copy(alpha = 0.14f),
                            Color.Transparent
                        )
                    )
                )
                .padding(16.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier.size(40.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = when {
                                        info.transportName.contains("Wi-Fi", true) -> Icons.Rounded.Wifi
                                        info.transportName.contains("Cell", true) -> Icons.Rounded.CellTower
                                        else -> Icons.Rounded.NetworkCheck
                                    },
                                    contentDescription = "Active network transport",
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                        Column {
                            Text(
                                text = "${info.transportName} • ${info.interfaceName}",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = if (info.isConnected) {
                                    "Validated: ${if (info.isValidated) "Yes" else "No"} • MTU ${if (info.mtu > 0) info.mtu else "Auto"}"
                                } else {
                                    "No active network interface"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    IconButton(
                        onClick = onRefresh,
                        modifier = Modifier.testTag("refresh_net_info_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "Refresh network interface details",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    TelemetryMiniTile(
                        label = "LOCAL IP",
                        value = info.localAddresses.firstOrNull() ?: "—",
                        modifier = Modifier.weight(1f)
                    )
                    TelemetryMiniTile(
                        label = "DNS",
                        value = info.dnsServers.firstOrNull() ?: "—",
                        modifier = Modifier.weight(1f)
                    )
                }

                // Active Proxy Pill
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.small)
                        .clickable { onOpenProxies() }
                        .testTag("diag_active_proxy_pill")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                Icons.Rounded.VpnKey,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "$routingModeLabel: $activeProxyLabel",
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Text(
                            text = "CHANGE",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TelemetryMiniTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun PingResultCard(result: PingResult) {
    Card(
        shape = MaterialTheme.shapes.large,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "${result.host} (${result.resolvedIp})",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        text = result.methodUsed,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = if (result.received > 0) {
                        MaterialTheme.colorScheme.secondaryContainer
                    } else {
                        MaterialTheme.colorScheme.errorContainer
                    }
                ) {
                    Text(
                        text = "${result.received}/${result.transmitted} OK",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (result.received > 0) {
                            MaterialTheme.colorScheme.onSecondaryContainer
                        } else {
                            MaterialTheme.colorScheme.onErrorContainer
                        },
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }

            PingSparkline(
                samples = result.samples,
                lineColor = MaterialTheme.colorScheme.primary,
                gridColor = MaterialTheme.colorScheme.outlineVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(84.dp)
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TelemetryMiniTile("MIN RTT", "${result.minMs ?: "—"} ms", Modifier.weight(1f))
                TelemetryMiniTile("AVG RTT", "${result.avgMs ?: "—"} ms", Modifier.weight(1f))
                TelemetryMiniTile("MAX RTT", "${result.maxMs ?: "—"} ms", Modifier.weight(1f))
            }

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                result.samples.forEach { sample ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "seq=${sample.sequence}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = sample.status,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (sample.rttMs != null) {
                                MaterialTheme.colorScheme.secondary
                            } else {
                                MaterialTheme.colorScheme.error
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PingSparkline(
    samples: List<PingSample>,
    lineColor: Color,
    gridColor: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, gridColor),
        modifier = modifier
    ) {
        Canvas(modifier = Modifier.fillMaxSize().padding(12.dp)) {
            val maxVal = (samples.mapNotNull { it.rttMs }.maxOrNull() ?: 100L).coerceAtLeast(10L).toFloat()
            // Subtle baseline
            drawLine(
                color = gridColor,
                start = Offset(0f, size.height * 0.5f),
                end = Offset(size.width, size.height * 0.5f),
                strokeWidth = 1.dp.toPx()
            )
            if (samples.isEmpty()) return@Canvas

            val stepX = if (samples.size > 1) size.width / (samples.size - 1) else size.width
            val path = Path()
            var started = false
            val points = mutableListOf<Offset>()

            samples.forEachIndexed { idx, sample ->
                val x = if (samples.size > 1) idx * stepX else size.width / 2f
                val rtt = sample.rttMs
                if (rtt != null) {
                    val normY = 1f - (rtt.toFloat() / (maxVal * 1.15f)).coerceIn(0.05f, 0.95f)
                    val pt = Offset(x, normY * size.height)
                    points.add(pt)
                    if (!started) {
                        path.moveTo(pt.x, pt.y)
                        started = true
                    } else {
                        path.lineTo(pt.x, pt.y)
                    }
                }
            }

            if (points.size >= 2) {
                drawPath(
                    path = path,
                    color = lineColor,
                    style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
            }
            points.forEach { pt ->
                drawCircle(color = lineColor, radius = 4.dp.toPx(), center = pt)
            }
        }
    }
}

@Composable
private fun DnsRecordsCard(records: List<DnsRecord>) {
    Card(
        shape = MaterialTheme.shapes.large,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "Resolved Records (${records.size})",
                style = MaterialTheme.typography.titleMedium
            )
            records.forEachIndexed { idx, rec ->
                if (idx > 0) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.primaryContainer
                    ) {
                        Text(
                            text = rec.type,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = rec.value,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        rec.ttlSeconds?.let { ttl ->
                            Text(
                                text = "TTL ${ttl}s • ${rec.name}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PortResultsCard(results: List<PortCheckResult>) {
    Card(
        shape = MaterialTheme.shapes.large,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            val openCount = results.count { it.isOpen }
            Text(
                text = "Port Reachability ($openCount/${results.size} Open)",
                style = MaterialTheme.typography.titleMedium
            )
            results.forEachIndexed { idx, item ->
                if (idx > 0) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .clip(CircleShape)
                                .background(
                                    if (item.isOpen) MaterialTheme.colorScheme.secondary
                                    else MaterialTheme.colorScheme.outline
                                )
                        )
                        Column {
                            Text(
                                text = "${item.port} / ${item.serviceName}",
                                style = MaterialTheme.typography.labelMedium
                            )
                            Text(
                                text = item.note,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Text(
                        text = if (item.isOpen) "OPEN • ${item.latencyMs}ms" else "CLOSED",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (item.isOpen) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun TlsHttpReportCard(report: TlsHttpReport) {
    Card(
        shape = MaterialTheme.shapes.large,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "HTTP ${report.statusCode} ${report.statusMessage}",
                    style = MaterialTheme.typography.titleMedium,
                    color = if (report.statusCode in 200..399) {
                        MaterialTheme.colorScheme.secondary
                    } else {
                        MaterialTheme.colorScheme.tertiary
                    }
                )
                Text(
                    text = "${report.protocol} • ${report.totalTimeMs}ms",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            Text(
                text = "Route: ${report.viaProxyLabel}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (report.tlsVersion != null) {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "TLS Handshake & X.509 Certificate",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text("Version: ${report.tlsVersion}", style = MaterialTheme.typography.labelMedium)
                        Text("Cipher: ${report.cipherSuite ?: "—"}", style = MaterialTheme.typography.labelSmall)
                        report.certSubject?.let {
                            Text("Subject: $it", style = MaterialTheme.typography.bodySmall)
                        }
                        report.certIssuer?.let {
                            Text("Issuer: $it", style = MaterialTheme.typography.bodySmall)
                        }
                        report.certValidUntil?.let {
                            Text("Valid Until: $it", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }

            Text(
                text = "Response Headers (${report.headers.size})",
                style = MaterialTheme.typography.titleSmall
            )
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                report.headers.take(18).forEach { (name, value) ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "$name:",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.weight(0.36f)
                        )
                        Text(
                            text = value,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(0.64f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DiagnosticEmptyState(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String
) {
    Card(
        shape = MaterialTheme.shapes.large,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(34.dp)
            )
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun OsintReportCard(
    report: OsintReport,
    onSelectHostname: (String) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Overview & Geo/ASN Card
        Card(
            shape = MaterialTheme.shapes.large,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            Icons.Rounded.Public,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Column {
                            Text(report.target, style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = "Completed in ${report.durationMs}ms via ${report.viaProxyLabel}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                if (report.resolvedIps.isNotEmpty()) {
                    Text(
                        text = "Resolved IPs: ${report.resolvedIps.joinToString(", ")}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.secondary
                    )
                }

                report.geoAsn?.let { geo ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        TelemetryMiniTile("ASN / ORG", "${geo.asn} • ${geo.org}", Modifier.weight(1f))
                        TelemetryMiniTile("LOCATION", "${geo.city}, ${geo.country}", Modifier.weight(1f))
                    }
                }
            }
        }

        // RDAP Registration Card
        report.rdap?.let { rdap ->
            Card(
                shape = MaterialTheme.shapes.large,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("RDAP Registration", style = MaterialTheme.typography.titleMedium)
                    Text("Handle: ${rdap.handle}", style = MaterialTheme.typography.labelMedium)
                    Text("Registrar / RIR: ${rdap.registrarOrRir}", style = MaterialTheme.typography.bodyMedium)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        TelemetryMiniTile("REGISTERED", rdap.registeredAt ?: "—", Modifier.weight(1f))
                        TelemetryMiniTile("EXPIRES", rdap.expiresAt ?: "—", Modifier.weight(1f))
                    }
                    if (rdap.statusList.isNotEmpty()) {
                        Text(
                            text = "Status: ${rdap.statusList.joinToString(" • ")}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (rdap.nameservers.isNotEmpty()) {
                        Text(
                            text = "Nameservers: ${rdap.nameservers.joinToString(", ")}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        }

        // Domain Security Posture Card
        report.securityPosture?.let { sec ->
            Card(
                shape = MaterialTheme.shapes.large,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("Domain Security Posture", style = MaterialTheme.typography.titleMedium)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        TelemetryMiniTile("SPF", if (sec.spfRecord != null) "Configured" else "Missing", Modifier.weight(1f))
                        TelemetryMiniTile("DMARC", if (sec.dmarcRecord != null) "Configured" else "Missing", Modifier.weight(1f))
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        TelemetryMiniTile("security.txt", if (sec.hasSecurityTxt) "Present" else "Absent", Modifier.weight(1f))
                        TelemetryMiniTile("robots.txt", if (sec.hasRobotsTxt) "Present" else "Absent", Modifier.weight(1f))
                    }
                    sec.spfRecord?.let {
                        Text("SPF: $it", style = MaterialTheme.typography.labelSmall)
                    }
                    sec.dmarcRecord?.let {
                        Text("DMARC: $it", style = MaterialTheme.typography.labelSmall)
                    }
                    sec.securityTxtSnippet?.let { snippet ->
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = snippet,
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }
                }
            }
        }

        // Certificate Transparency Card
        if (!report.isIpTarget) {
            Card(
                shape = MaterialTheme.shapes.large,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Certificate Transparency Hostnames (${report.discoveredHostnames.size})",
                        style = MaterialTheme.typography.titleMedium
                    )
                    if (report.discoveredHostnames.isEmpty()) {
                        Text(
                            text = "No public CT log hostnames returned from crt.sh for this domain.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        Text(
                            text = "Tap any hostname to set it as your active diagnostic target:",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            report.discoveredHostnames.forEach { host ->
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { onSelectHostname(host) }
                                ) {
                                    Text(
                                        text = host,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                    )
                                }
                            }
                        }

                        if (report.recentCerts.isNotEmpty()) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            Text("Recent CT Issuances", style = MaterialTheme.typography.titleSmall)
                            report.recentCerts.forEach { cert ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = cert.commonName,
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.weight(1f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${cert.issuerName} • ${cert.notBefore}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
