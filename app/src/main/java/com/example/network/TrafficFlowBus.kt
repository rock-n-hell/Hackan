package com.example.network

import com.example.model.BandwidthPoint
import com.example.model.ProxyProfile
import com.example.model.ProxyRelayState
import com.example.model.RoutingMode
import com.example.model.TrafficFlowEntry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.atomic.AtomicLong

object TrafficFlowBus {
    private const val MAX_FLOWS = 300
    private const val MAX_BANDWIDTH_POINTS = 60
    private val nextId = AtomicLong(1L)

    private val _flows = MutableStateFlow<List<TrafficFlowEntry>>(emptyList())
    val flows: StateFlow<List<TrafficFlowEntry>> = _flows.asStateFlow()

    private val _bandwidthHistory = MutableStateFlow<List<BandwidthPoint>>(emptyList())
    val bandwidthHistory: StateFlow<List<BandwidthPoint>> = _bandwidthHistory.asStateFlow()

    private val _relayState = MutableStateFlow(ProxyRelayState())
    val relayState: StateFlow<ProxyRelayState> = _relayState.asStateFlow()

    @Volatile
    var activeUpstreamProxy: ProxyProfile? = null

    @Volatile
    var activeRoutingMode: RoutingMode = RoutingMode.DIRECT

    fun recordFlow(
        method: String,
        host: String,
        port: Int,
        protocol: String,
        statusText: String,
        isError: Boolean,
        latencyMs: Long,
        bytesOut: Long,
        bytesIn: Long,
        upstreamLabel: String,
        detail: String = ""
    ) {
        val entry = TrafficFlowEntry(
            id = nextId.getAndIncrement(),
            timestampMs = System.currentTimeMillis(),
            method = method,
            host = host,
            port = port,
            protocol = protocol,
            statusText = statusText,
            isError = isError,
            latencyMs = latencyMs,
            bytesOut = bytesOut,
            bytesIn = bytesIn,
            upstreamLabel = upstreamLabel,
            detail = detail
        )
        _flows.update { current ->
            (listOf(entry) + current).take(MAX_FLOWS)
        }
        _relayState.update { state ->
            state.copy(
                totalRequests = state.totalRequests + 1,
                totalBytesUp = state.totalBytesUp + bytesOut,
                totalBytesDown = state.totalBytesDown + bytesIn
            )
        }
    }

    fun clearFlows() {
        _flows.value = emptyList()
    }

    fun appendBandwidthPoint(point: BandwidthPoint) {
        _bandwidthHistory.update { current ->
            (current + point).takeLast(MAX_BANDWIDTH_POINTS)
        }
    }

    fun updateRelayStatus(
        isRunning: Boolean? = null,
        listenPort: Int? = null,
        activeConnectionsDelta: Int = 0,
        upstreamLabel: String? = null,
        lastError: String? = null,
        clearError: Boolean = false
    ) {
        _relayState.update { current ->
            current.copy(
                isRunning = isRunning ?: current.isRunning,
                listenPort = listenPort ?: current.listenPort,
                activeConnections = (current.activeConnections + activeConnectionsDelta).coerceAtLeast(0),
                upstreamLabel = upstreamLabel ?: current.upstreamLabel,
                lastError = if (clearError) null else (lastError ?: current.lastError)
            )
        }
    }
}
