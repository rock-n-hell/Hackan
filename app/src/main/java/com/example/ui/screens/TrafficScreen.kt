package com.example.ui.screens

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.MonitorHeart
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.model.BandwidthPoint
import com.example.model.TrafficFlowEntry
import com.example.ui.NetPulseUiState
import com.example.ui.theme.JetBrainsMonoFamily
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class FlowFilter(val label: String) {
    ALL("All"),
    CONNECT("HTTPS/CONNECT"),
    HTTP("HTTP"),
    ERRORS("Errors")
}

@Composable
fun TrafficScreen(
    uiState: NetPulseUiState,
    onToggleRelay: () -> Unit,
    onClearLogs: () -> Unit,
    onBuildCsvExport: () -> String,
    onShowMessage: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var searchQuery by remember { mutableStateOf("") }
    var activeFilter by remember { mutableStateOf(FlowFilter.ALL) }
    var selectedFlow by remember { mutableStateOf<TrafficFlowEntry?>(null) }

    val notificationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        onToggleRelay()
    }

    val filteredFlows = remember(uiState.flows, searchQuery, activeFilter) {
        uiState.flows.filter { flow ->
            val matchesQuery = searchQuery.isBlank() ||
                flow.host.contains(searchQuery, ignoreCase = true) ||
                flow.method.contains(searchQuery, ignoreCase = true) ||
                flow.statusText.contains(searchQuery, ignoreCase = true)
            val matchesFilter = when (activeFilter) {
                FlowFilter.ALL -> true
                FlowFilter.CONNECT -> flow.method.equals("CONNECT", ignoreCase = true)
                FlowFilter.HTTP -> !flow.method.equals("CONNECT", ignoreCase = true)
                FlowFilter.ERRORS -> flow.isError
            }
            matchesQuery && matchesFilter
        }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            BandwidthTelemetryCard(history = uiState.bandwidthHistory)
        }

        item {
            RelayControlCard(
                isRunning = uiState.relayState.isRunning,
                listenPort = uiState.relayState.listenPort,
                upstreamLabel = uiState.relayState.upstreamLabel,
                totalRequests = uiState.relayState.totalRequests,
                bytesUp = uiState.relayState.totalBytesUp,
                bytesDown = uiState.relayState.totalBytesDown,
                lastError = uiState.relayState.lastError,
                onToggle = {
                    if (!uiState.relayState.isRunning &&
                        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                        ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.POST_NOTIFICATIONS
                        ) != PackageManager.PERMISSION_GRANTED
                    ) {
                        notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        onToggleRelay()
                    }
                },
                onCopyAddress = {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("Proxy Relay", "127.0.0.1:${uiState.relayState.listenPort}"))
                    onShowMessage("Copied 127.0.0.1:${uiState.relayState.listenPort}")
                }
            )
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("Filter host or status...") },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = JetBrainsMonoFamily),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("traffic_search_input")
                )
                IconButton(
                    onClick = {
                        val csv = onBuildCsvExport()
                        val sendIntent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/csv"
                            putExtra(Intent.EXTRA_SUBJECT, "NetPulse Traffic Log")
                            putExtra(Intent.EXTRA_TEXT, csv)
                        }
                        context.startActivity(Intent.createChooser(sendIntent, "Export Traffic Log"))
                    },
                    modifier = Modifier.testTag("traffic_export_button")
                ) {
                    Icon(Icons.Rounded.Share, contentDescription = "Export traffic log")
                }
                IconButton(
                    onClick = onClearLogs,
                    modifier = Modifier.testTag("traffic_clear_button")
                ) {
                    Icon(Icons.Rounded.DeleteOutline, contentDescription = "Clear traffic logs")
                }
            }
        }

        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FlowFilter.entries.forEach { filter ->
                    FilterChip(
                        selected = activeFilter == filter,
                        onClick = { activeFilter = filter },
                        label = { Text(filter.label) },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("traffic_filter_${filter.name.lowercase()}")
                    )
                }
            }
        }

        if (filteredFlows.isEmpty()) {
            item {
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
                            Icons.Rounded.MonitorHeart,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(34.dp)
                        )
                        Text("No Captured Flows Yet", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Start the Local Proxy Relay above and browse web pages in the Browser tab (or point device Wi-Fi proxy to 127.0.0.1:8899) to inspect live requests.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        } else {
            items(filteredFlows, key = { it.id }) { flow ->
                TrafficFlowRow(
                    flow = flow,
                    onClick = { selectedFlow = flow }
                )
            }
        }
    }

    selectedFlow?.let { flow ->
        val fmt = remember { SimpleDateFormat("HH:mm:ss.SSS", Locale.US) }
        AlertDialog(
            onDismissRequest = { selectedFlow = null },
            title = { Text("${flow.method} ${flow.host}:${flow.port}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Time: ${fmt.format(Date(flow.timestampMs))}", style = MaterialTheme.typography.labelMedium)
                    Text("Protocol: ${flow.protocol} • Status: ${flow.statusText}", style = MaterialTheme.typography.labelMedium)
                    Text("Upstream Hop: ${flow.upstreamLabel}", style = MaterialTheme.typography.labelMedium)
                    Text("Latency: ${flow.latencyMs} ms", style = MaterialTheme.typography.labelMedium)
                    Text("Transferred: Up ${formatBytes(flow.bytesOut)} / Down ${formatBytes(flow.bytesIn)}", style = MaterialTheme.typography.labelMedium)
                    if (flow.detail.isNotBlank()) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = flow.detail,
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { selectedFlow = null }) {
                    Text("Close")
                }
            }
        )
    }
}

@Composable
private fun BandwidthTelemetryCard(history: List<BandwidthPoint>) {
    val latest = history.lastOrNull()
    val rxRate = latest?.rxBytesPerSec ?: 0L
    val txRate = latest?.txBytesPerSec ?: 0L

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
                Text("Live Device Throughput", style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = "RX ${formatBytes(rxRate)}/s",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "TX ${formatBytes(txRate)}/s",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.secondary
                    )
                }
            }

            BandwidthChart(
                history = history,
                rxColor = MaterialTheme.colorScheme.primary,
                txColor = MaterialTheme.colorScheme.secondary,
                gridColor = MaterialTheme.colorScheme.outlineVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(92.dp)
            )
        }
    }
}

@Composable
private fun BandwidthChart(
    history: List<BandwidthPoint>,
    rxColor: Color,
    txColor: Color,
    gridColor: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, gridColor),
        modifier = modifier
    ) {
        Canvas(modifier = Modifier.fillMaxSize().padding(10.dp)) {
            drawLine(
                color = gridColor,
                start = Offset(0f, size.height * 0.5f),
                end = Offset(size.width, size.height * 0.5f),
                strokeWidth = 1.dp.toPx()
            )
            if (history.size < 2) return@Canvas

            val maxRate = history.maxOfOrNull { maxOf(it.rxBytesPerSec, it.txBytesPerSec) }
                ?.coerceAtLeast(1024L)
                ?.toFloat() ?: 1024f

            val stepX = size.width / (history.size - 1).coerceAtLeast(1)
            val rxPath = Path()
            val txPath = Path()

            history.forEachIndexed { idx, pt ->
                val x = idx * stepX
                val rxY = size.height * (1f - (pt.rxBytesPerSec / maxRate).coerceIn(0f, 1f))
                val txY = size.height * (1f - (pt.txBytesPerSec / maxRate).coerceIn(0f, 1f))
                if (idx == 0) {
                    rxPath.moveTo(x, rxY)
                    txPath.moveTo(x, txY)
                } else {
                    rxPath.lineTo(x, rxY)
                    txPath.lineTo(x, txY)
                }
            }

            drawPath(
                path = rxPath,
                color = rxColor,
                style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
            drawPath(
                path = txPath,
                color = txColor,
                style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
        }
    }
}

@Composable
private fun RelayControlCard(
    isRunning: Boolean,
    listenPort: Int,
    upstreamLabel: String,
    totalRequests: Long,
    bytesUp: Long,
    bytesDown: Long,
    lastError: String?,
    onToggle: () -> Unit,
    onCopyAddress: () -> Unit
) {
    Card(
        shape = MaterialTheme.shapes.large,
        border = BorderStroke(
            1.dp,
            if (isRunning) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.outline
        ),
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
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(
                                if (isRunning) MaterialTheme.colorScheme.secondary
                                else MaterialTheme.colorScheme.outline
                            )
                    )
                    Column {
                        Text(
                            text = if (isRunning) "Relay Listening on 127.0.0.1:$listenPort" else "Local Inspecting Relay Stopped",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = "Upstream: $upstreamLabel",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                IconButton(onClick = onCopyAddress, modifier = Modifier.testTag("copy_relay_addr_button")) {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy relay address")
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "$totalRequests flows • ↑ ${formatBytes(bytesUp)} • ↓ ${formatBytes(bytesDown)}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Button(
                    onClick = onToggle,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isRunning) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary,
                        contentColor = if (isRunning) MaterialTheme.colorScheme.onError else MaterialTheme.colorScheme.onSecondary
                    ),
                    modifier = Modifier.testTag("relay_toggle_button")
                ) {
                    Icon(
                        if (isRunning) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(if (isRunning) "Stop" else "Start Relay")
                }
            }

            if (!lastError.isNullOrBlank()) {
                Text(
                    text = lastError,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}

@Composable
private fun TrafficFlowRow(
    flow: TrafficFlowEntry,
    onClick: () -> Unit
) {
    val timeFmt = remember { SimpleDateFormat("HH:mm:ss", Locale.US) }
    Card(
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .clickable { onClick() }
            .testTag("traffic_flow_item_${flow.id}")
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(5.dp),
                        color = if (flow.isError) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer
                    ) {
                        Text(
                            text = flow.method,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (flow.isError) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                    Text(
                        text = "${flow.host}:${flow.port}",
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = "${timeFmt.format(Date(flow.timestampMs))} • ${flow.protocol} • ${flow.upstreamLabel}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = flow.statusText,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (flow.isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary
                )
                Text(
                    text = "${flow.latencyMs}ms • ${formatBytes(flow.bytesIn + flow.bytesOut)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

private fun formatBytes(bytes: Long): String {
    return when {
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        else -> String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
    }
}
