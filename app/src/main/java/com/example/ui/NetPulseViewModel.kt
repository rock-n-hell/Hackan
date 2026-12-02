package com.example.ui

import android.app.Application
import android.net.TrafficStats
import android.webkit.CookieManager
import android.webkit.WebStorage
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.ai.OnDeviceAiEngine
import com.example.ai.OnDeviceGenerationChunk
import com.example.ai.WebResearchTools
import com.example.data.ProxyPreferencesRepository
import com.example.data.StoredProxySettings
import com.example.model.AiChatMessage
import com.example.model.AiEngineMode
import com.example.model.BandwidthPoint
import com.example.model.DiagnosticToolTab
import com.example.model.DnsRecord
import com.example.model.LocalLlmConfig
import com.example.model.NanoAvailability
import com.example.model.NetworkInterfaceSummary
import com.example.model.OsintReport
import com.example.model.PingResult
import com.example.model.PortCheckResult
import com.example.model.ProxyProfile
import com.example.model.ProxyRelayState
import com.example.model.ProxyType
import com.example.model.RoutingMode
import com.example.model.TerminalLine
import com.example.model.TerminalLineType
import com.example.model.TlsHttpReport
import com.example.model.TrafficFlowEntry
import com.example.network.LocalShellExecutor
import com.example.network.NetworkDiagnosticsEngine
import com.example.network.ProxyClientFactory
import com.example.network.ProxyRelayService
import com.example.network.ShellExecutionResult
import com.example.network.TrafficFlowBus
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

data class DiagnosticsUiState(
    val selectedTool: DiagnosticToolTab = DiagnosticToolTab.PING,
    val targetInput: String = "example.com",
    val portsInput: String = "22, 53, 80, 443, 8080, 8443",
    val isRunning: Boolean = false,
    val errorMessage: String? = null,
    val pingResult: PingResult? = null,
    val dnsRecords: List<DnsRecord> = emptyList(),
    val portResults: List<PortCheckResult> = emptyList(),
    val tlsHttpReport: TlsHttpReport? = null,
    val osintReport: OsintReport? = null
)

data class ConsoleUiState(
    val lines: List<TerminalLine> = emptyList(),
    val commandHistory: List<String> = emptyList(),
    val isRunning: Boolean = false
)

data class AiUiState(
    val nanoAvailability: NanoAvailability = NanoAvailability.CHECKING,
    val nanoDownloadStatus: String? = null,
    val localEndpointStatus: String = "Not probed",
    val isLocalEndpointOnline: Boolean = false,
    val messages: List<AiChatMessage> = emptyList(),
    val isGenerating: Boolean = false
)

data class NetPulseUiState(
    val networkInfo: NetworkInterfaceSummary = NetworkInterfaceSummary(),
    val proxySettings: StoredProxySettings = StoredProxySettings(),
    val activeProxy: ProxyProfile? = null,
    val diagnostics: DiagnosticsUiState = DiagnosticsUiState(),
    val flows: List<TrafficFlowEntry> = emptyList(),
    val bandwidthHistory: List<BandwidthPoint> = emptyList(),
    val relayState: ProxyRelayState = ProxyRelayState(),
    val testingProxyIds: Set<String> = emptySet(),
    val isBenchmarkingAll: Boolean = false,
    val console: ConsoleUiState = ConsoleUiState(),
    val ai: AiUiState = AiUiState()
)

class NetPulseViewModel(application: Application) : AndroidViewModel(application) {

    private val repo = ProxyPreferencesRepository(application)
    private val aiEngine = OnDeviceAiEngine()
    private val lineIdGen = AtomicLong(1L)
    private val aiMsgIdGen = AtomicLong(1L)

    private val _networkInfo = MutableStateFlow(NetworkDiagnosticsEngine.inspectDeviceNetwork(application))
    private val _diagnostics = MutableStateFlow(DiagnosticsUiState())
    private val _testingProxyIds = MutableStateFlow<Set<String>>(emptySet())
    private val _isBenchmarkingAll = MutableStateFlow(false)
    private val _console = MutableStateFlow(
        ConsoleUiState(
            lines = listOf(
                TerminalLine(lineIdGen.getAndIncrement(), "NetPulse Diagnostic Console v1.0", TerminalLineType.INFO),
                TerminalLine(lineIdGen.getAndIncrement(), "Type 'help' for built-in network & system commands.", TerminalLineType.INFO)
            )
        )
    )
    private val _aiState = MutableStateFlow(AiUiState())

    private val proxySettingsFlow = repo.settingsFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = StoredProxySettings()
    )

    private val baseFlow = combine(
        _networkInfo,
        proxySettingsFlow,
        _diagnostics,
        TrafficFlowBus.flows,
        TrafficFlowBus.bandwidthHistory,
        TrafficFlowBus.relayState,
        _testingProxyIds,
        _isBenchmarkingAll,
        _console
    ) { values ->
        val netInfo = values[0] as NetworkInterfaceSummary
        val settings = values[1] as StoredProxySettings
        val diag = values[2] as DiagnosticsUiState
        @Suppress("UNCHECKED_CAST")
        val flows = values[3] as List<TrafficFlowEntry>
        @Suppress("UNCHECKED_CAST")
        val bw = values[4] as List<BandwidthPoint>
        val relay = values[5] as ProxyRelayState
        @Suppress("UNCHECKED_CAST")
        val testingIds = values[6] as Set<String>
        val benchmarking = values[7] as Boolean
        val consoleState = values[8] as ConsoleUiState

        val activeProxy = ProxyClientFactory.resolveEffectiveProxy(
            mode = settings.routingMode,
            selectedProxyId = settings.selectedProxyId,
            proxies = settings.proxies
        )

        NetPulseUiState(
            networkInfo = netInfo,
            proxySettings = settings,
            activeProxy = activeProxy,
            diagnostics = diag,
            flows = flows,
            bandwidthHistory = bw,
            relayState = relay,
            testingProxyIds = testingIds,
            isBenchmarkingAll = benchmarking,
            console = consoleState
        )
    }

    val uiState: StateFlow<NetPulseUiState> = combine(baseFlow, _aiState) { base, ai ->
        base.copy(ai = ai)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = NetPulseUiState()
    )

    init {
        viewModelScope.launch {
            proxySettingsFlow.collect { settings ->
                val resolved = ProxyClientFactory.resolveEffectiveProxy(
                    mode = settings.routingMode,
                    selectedProxyId = settings.selectedProxyId,
                    proxies = settings.proxies
                )
                TrafficFlowBus.activeUpstreamProxy = resolved
                TrafficFlowBus.activeRoutingMode = settings.routingMode
                TrafficFlowBus.updateRelayStatus(
                    upstreamLabel = resolved?.displayAddress() ?: "Direct"
                )
            }
        }

        // Sample live Rx/Tx bytes & network capabilities every 1s
        viewModelScope.launch {
            var lastRx = TrafficStats.getTotalRxBytes().coerceAtLeast(0L)
            var lastTx = TrafficStats.getTotalTxBytes().coerceAtLeast(0L)
            var tick = 0
            while (isActive) {
                delay(1000L)
                val nowRx = TrafficStats.getTotalRxBytes().coerceAtLeast(0L)
                val nowTx = TrafficStats.getTotalTxBytes().coerceAtLeast(0L)
                val rxRate = if (nowRx >= lastRx) nowRx - lastRx else 0L
                val txRate = if (nowTx >= lastTx) nowTx - lastTx else 0L
                lastRx = nowRx
                lastTx = nowTx

                TrafficFlowBus.appendBandwidthPoint(
                    BandwidthPoint(
                        timestampMs = System.currentTimeMillis(),
                        rxBytesPerSec = rxRate,
                        txBytesPerSec = txRate
                    )
                )
                tick++
                if (tick % 3 == 0) {
                    _networkInfo.value = NetworkDiagnosticsEngine.inspectDeviceNetwork(getApplication())
                }
            }
        }

        refreshAiEngineAvailability()
    }

    override fun onCleared() {
        aiEngine.close()
        super.onCleared()
    }

    fun refreshNetworkInfo() {
        _networkInfo.value = NetworkDiagnosticsEngine.inspectDeviceNetwork(getApplication())
    }

    fun selectDiagnosticTab(tab: DiagnosticToolTab) {
        _diagnostics.update { it.copy(selectedTool = tab, errorMessage = null) }
    }

    fun updateTargetInput(value: String) {
        _diagnostics.update { it.copy(targetInput = value) }
    }

    fun updatePortsInput(value: String) {
        _diagnostics.update { it.copy(portsInput = value) }
    }

    fun runActiveDiagnostic() {
        val diagState = _diagnostics.value
        val target = diagState.targetInput.trim()
        if (target.isEmpty()) {
            _diagnostics.update { it.copy(errorMessage = "Enter a host or URL first.") }
            return
        }

        val activeProxy = uiState.value.activeProxy
        viewModelScope.launch {
            _diagnostics.update { it.copy(isRunning = true, errorMessage = null) }
            repo.addRecentHost(NetworkDiagnosticsEngine.cleanHost(target))

            try {
                when (diagState.selectedTool) {
                    DiagnosticToolTab.PING -> {
                        val res = NetworkDiagnosticsEngine.runPing(target, count = 5)
                        _diagnostics.update { it.copy(isRunning = false, pingResult = res) }
                    }

                    DiagnosticToolTab.DNS -> {
                        val recs = NetworkDiagnosticsEngine.lookupDns(target, activeProxy)
                        _diagnostics.update {
                            it.copy(
                                isRunning = false,
                                dnsRecords = recs,
                                errorMessage = if (recs.isEmpty()) "No DNS records returned for $target" else null
                            )
                        }
                    }

                    DiagnosticToolTab.PORTS -> {
                        val ports = diagState.portsInput
                            .split(',', ' ', ';')
                            .mapNotNull { it.trim().toIntOrNull() }
                            .filter { it in 1..65535 }
                            .ifEmpty { listOf(22, 53, 80, 443, 8080, 8443) }
                            .take(24)
                        val results = NetworkDiagnosticsEngine.checkPorts(target, ports)
                        _diagnostics.update { it.copy(isRunning = false, portResults = results) }
                    }

                    DiagnosticToolTab.TLS_HTTP -> {
                        val report = NetworkDiagnosticsEngine.inspectTlsAndHttp(target, activeProxy)
                        _diagnostics.update { it.copy(isRunning = false, tlsHttpReport = report) }
                    }

                    DiagnosticToolTab.OSINT -> {
                        val report = NetworkDiagnosticsEngine.runInfrastructureOsint(target, activeProxy)
                        _diagnostics.update { it.copy(isRunning = false, osintReport = report) }
                    }
                }
            } catch (e: Exception) {
                _diagnostics.update {
                    it.copy(
                        isRunning = false,
                        errorMessage = e.message ?: "Diagnostic check failed"
                    )
                }
            }
        }
    }

    fun toggleRelayService() {
        val ctx = getApplication<Application>()
        if (TrafficFlowBus.relayState.value.isRunning) {
            ProxyRelayService.stop(ctx)
        } else {
            ProxyRelayService.start(ctx)
        }
    }

    fun clearTrafficLogs() {
        TrafficFlowBus.clearFlows()
    }

    fun buildTrafficCsvReport(): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        val sb = StringBuilder("Timestamp,Method,Host,Port,Protocol,Status,LatencyMs,BytesOut,BytesIn,Upstream\n")
        uiState.value.flows.forEach { f ->
            sb.append("${fmt.format(Date(f.timestampMs))},${f.method},\"${f.host}\",${f.port},${f.protocol},\"${f.statusText}\",${f.latencyMs},${f.bytesOut},${f.bytesIn},\"${f.upstreamLabel}\"\n")
        }
        return sb.toString()
    }

    fun setRoutingMode(mode: RoutingMode) {
        viewModelScope.launch {
            repo.setRoutingMode(mode)
        }
    }

    fun selectProxy(proxyId: String?) {
        viewModelScope.launch {
            repo.setSelectedProxyId(proxyId)
            if (proxyId != null && proxySettingsFlow.value.routingMode == RoutingMode.DIRECT) {
                repo.setRoutingMode(RoutingMode.SINGLE)
            }
        }
    }

    fun setRouteBrowserViaRelay(enabled: Boolean) {
        viewModelScope.launch {
            repo.setRouteBrowserViaRelay(enabled)
        }
    }

    fun saveProxyProfile(
        existingId: String?,
        name: String,
        type: ProxyType,
        host: String,
        port: Int,
        username: String,
        password: String
    ) {
        viewModelScope.launch {
            val current = proxySettingsFlow.value.proxies.toMutableList()
            val id = existingId ?: UUID.randomUUID().toString()
            val profile = ProxyProfile(
                id = id,
                name = name.ifBlank { "${type.label} Proxy" },
                type = type,
                host = host.trim(),
                port = port.coerceIn(1, 65535),
                username = username.trim(),
                password = password,
                enabledInChain = true
            )
            val index = current.indexOfFirst { it.id == id }
            if (index >= 0) {
                current[index] = profile
            } else {
                current.add(profile)
            }
            repo.saveProxies(current)
            if (proxySettingsFlow.value.selectedProxyId == null) {
                repo.setSelectedProxyId(id)
            }
        }
    }

    fun deleteProxyProfile(proxyId: String) {
        viewModelScope.launch {
            val updated = proxySettingsFlow.value.proxies.filterNot { it.id == proxyId }
            repo.saveProxies(updated)
            if (proxySettingsFlow.value.selectedProxyId == proxyId) {
                repo.setSelectedProxyId(updated.firstOrNull()?.id)
                if (updated.isEmpty()) {
                    repo.setRoutingMode(RoutingMode.DIRECT)
                }
            }
        }
    }

    fun toggleProxyInChain(proxyId: String) {
        viewModelScope.launch {
            val updated = proxySettingsFlow.value.proxies.map { p ->
                if (p.id == proxyId) p.copy(enabledInChain = !p.enabledInChain) else p
            }
            repo.saveProxies(updated)
        }
    }

    fun testSingleProxy(proxy: ProxyProfile) {
        viewModelScope.launch {
            _testingProxyIds.update { it + proxy.id }
            val outcome = ProxyClientFactory.testProxy(proxy)
            val updated = proxySettingsFlow.value.proxies.map { p ->
                if (p.id == proxy.id) {
                    p.copy(
                        lastLatencyMs = outcome.latencyMs,
                        lastExitIp = outcome.exitIp,
                        isReachable = outcome.isReachable,
                        lastError = outcome.error,
                        lastTestedAt = System.currentTimeMillis()
                    )
                } else {
                    p
                }
            }
            repo.saveProxies(updated)
            _testingProxyIds.update { it - proxy.id }
        }
    }

    fun benchmarkAllProxies() {
        val list = proxySettingsFlow.value.proxies
        if (list.isEmpty()) return
        viewModelScope.launch {
            _isBenchmarkingAll.value = true
            _testingProxyIds.value = list.map { it.id }.toSet()
            val updated = coroutineScope {
                list.map { p ->
                    async {
                        val outcome = ProxyClientFactory.testProxy(p)
                        p.copy(
                            lastLatencyMs = outcome.latencyMs,
                            lastExitIp = outcome.exitIp,
                            isReachable = outcome.isReachable,
                            lastError = outcome.error,
                            lastTestedAt = System.currentTimeMillis()
                        )
                    }
                }.awaitAll()
            }
            repo.saveProxies(updated)
            _testingProxyIds.value = emptySet()
            _isBenchmarkingAll.value = false
        }
    }

    fun executeConsoleCommand(rawCommand: String) {
        val cmd = rawCommand.trim()
        if (cmd.isEmpty()) return

        viewModelScope.launch {
            _console.update { state ->
                state.copy(
                    lines = (state.lines + TerminalLine(lineIdGen.getAndIncrement(), "netpulse@android:~$ $cmd", TerminalLineType.COMMAND)).takeLast(400),
                    commandHistory = (listOf(cmd) + state.commandHistory.filterNot { it == cmd }).take(30),
                    isRunning = true
                )
            }

            val result = LocalShellExecutor.execute(
                rawCommand = cmd,
                context = getApplication(),
                activeProxy = uiState.value.activeProxy,
                routingMode = uiState.value.proxySettings.routingMode
            )

            when (result) {
                is ShellExecutionResult.ClearScreen -> {
                    _console.update {
                        it.copy(
                            lines = listOf(
                                TerminalLine(lineIdGen.getAndIncrement(), "Console cleared. Type 'help' for commands.", TerminalLineType.INFO)
                            ),
                            isRunning = false
                        )
                    }
                }

                is ShellExecutionResult.TextOutput -> {
                    val type = if (result.isError) TerminalLineType.ERROR else TerminalLineType.OUTPUT
                    val newLines = result.lines.map { text ->
                        TerminalLine(lineIdGen.getAndIncrement(), text, type)
                    }
                    _console.update { state ->
                        state.copy(
                            lines = (state.lines + newLines).takeLast(400),
                            isRunning = false
                        )
                    }
                }
            }
        }
    }

    fun refreshAiEngineAvailability() {
        viewModelScope.launch {
            _aiState.update { it.copy(nanoAvailability = NanoAvailability.CHECKING) }
            val nanoStatus = aiEngine.checkGeminiNanoStatus()
            val localEndpoint = proxySettingsFlow.value.localLlmConfig.localEndpointUrl
            val (localOk, localMsg) = aiEngine.probeLocalEndpoint(localEndpoint)
            _aiState.update {
                it.copy(
                    nanoAvailability = nanoStatus,
                    isLocalEndpointOnline = localOk,
                    localEndpointStatus = localMsg
                )
            }
        }
    }

    fun downloadGeminiNanoWeights() {
        viewModelScope.launch {
            _aiState.update {
                it.copy(
                    nanoAvailability = NanoAvailability.DOWNLOADING,
                    nanoDownloadStatus = "Starting Gemini Nano download..."
                )
            }
            aiEngine.downloadGeminiNano().collect { msg ->
                when {
                    msg == "COMPLETED" -> {
                        val updated = aiEngine.checkGeminiNanoStatus()
                        _aiState.update {
                            it.copy(nanoAvailability = updated, nanoDownloadStatus = "Download complete")
                        }
                    }
                    msg.startsWith("FAILED:") -> {
                        _aiState.update {
                            it.copy(
                                nanoAvailability = NanoAvailability.UNAVAILABLE,
                                nanoDownloadStatus = msg
                            )
                        }
                    }
                    else -> {
                        _aiState.update { it.copy(nanoDownloadStatus = msg) }
                    }
                }
            }
        }
    }

    fun updateAiConfig(config: LocalLlmConfig) {
        viewModelScope.launch {
            repo.saveLocalLlmConfig(config)
            val (localOk, localMsg) = aiEngine.probeLocalEndpoint(config.localEndpointUrl)
            _aiState.update {
                it.copy(isLocalEndpointOnline = localOk, localEndpointStatus = localMsg)
            }
        }
    }

    fun clearAiChat() {
        _aiState.update { it.copy(messages = emptyList()) }
    }

    fun wipeAllLocalData() {
        viewModelScope.launch {
            repo.wipeAllData()
            TrafficFlowBus.clearFlows()
            _diagnostics.value = DiagnosticsUiState()
            _console.value = ConsoleUiState(
                lines = listOf(
                    TerminalLine(lineIdGen.getAndIncrement(), "All local app data wiped.", TerminalLineType.INFO),
                    TerminalLine(lineIdGen.getAndIncrement(), "Type 'help' for built-in network & system commands.", TerminalLineType.INFO)
                )
            )
            _aiState.update { it.copy(messages = emptyList()) }
            runCatching {
                CookieManager.getInstance().removeAllCookies(null)
                CookieManager.getInstance().flush()
                WebStorage.getInstance().deleteAllData()
            }
        }
    }

    fun sendAiPrompt(rawPrompt: String) {
        val prompt = rawPrompt.trim()
        if (prompt.isEmpty() || _aiState.value.isGenerating) return

        val userMsg = AiChatMessage(
            id = aiMsgIdGen.getAndIncrement(),
            isUser = true,
            text = prompt
        )
        val assistantMsgId = aiMsgIdGen.getAndIncrement()
        val placeholderMsg = AiChatMessage(
            id = assistantMsgId,
            isUser = false,
            text = "Fetching live internet context...",
            isStreaming = true
        )

        _aiState.update {
            it.copy(
                messages = it.messages + userMsg + placeholderMsg,
                isGenerating = true
            )
        }

        viewModelScope.launch {
            val config = proxySettingsFlow.value.localLlmConfig
            val activeProxy = uiState.value.activeProxy
            val webBundle = if (config.internetAccessEnabled) {
                WebResearchTools.gatherInternetContext(prompt, activeProxy)
            } else {
                com.example.ai.WebResearchBundle(emptyList(), "")
            }

            // Update sources immediately once fetched
            _aiState.update { state ->
                state.copy(
                    messages = state.messages.map { m ->
                        if (m.id == assistantMsgId) {
                            m.copy(
                                text = "Generating response...",
                                sources = webBundle.sources
                            )
                        } else m
                    }
                )
            }

            val accumulated = StringBuilder()
            var usedEngine = ""
            var localOnlyReason: String? = null
            var errorMessage: String? = null

            aiEngine.generateReply(
                userPrompt = prompt,
                webContext = webBundle.contextBlock,
                config = config,
                nanoStatus = _aiState.value.nanoAvailability
            ).collect { chunk ->
                when (chunk) {
                    is OnDeviceGenerationChunk.Token -> {
                        accumulated.append(chunk.text)
                        usedEngine = chunk.engineLabel
                        _aiState.update { state ->
                            state.copy(
                                messages = state.messages.map { m ->
                                    if (m.id == assistantMsgId) {
                                        m.copy(
                                            text = accumulated.toString(),
                                            engineUsed = usedEngine,
                                            isStreaming = true
                                        )
                                    } else m
                                }
                            )
                        }
                    }

                    is OnDeviceGenerationChunk.LocalOnlyFallback -> {
                        localOnlyReason = chunk.reason
                    }

                    is OnDeviceGenerationChunk.Error -> {
                        errorMessage = chunk.message
                    }
                }
            }

            val finalText = when {
                accumulated.isNotBlank() -> accumulated.toString()
                localOnlyReason != null -> buildString {
                    append(localOnlyReason).append("\n\n")
                    if (webBundle.sources.isNotEmpty()) {
                        append("Live Web Research (${activeProxy?.displayAddress() ?: "Direct"}):\n")
                        webBundle.sources.forEachIndexed { idx, src ->
                            append("\n${idx + 1}. ${src.title}\n${src.snippet}\n")
                        }
                    } else if (!config.internetAccessEnabled) {
                        append("Live Internet Research is OFF and no local AI model (Gemini Nano or 127.0.0.1:11434) is active.")
                    } else {
                        append("No live web snippets matched this query. Start a local model runtime (e.g. Ollama on 127.0.0.1:11434), use a Gemini Nano device, or enable Cloud Opt-In in ⚙️ Settings.")
                    }
                }
                errorMessage != null -> errorMessage!!
                else -> "No response generated."
            }

            _aiState.update { state ->
                state.copy(
                    messages = state.messages.map { m ->
                        if (m.id == assistantMsgId) {
                            m.copy(
                                text = finalText,
                                engineUsed = usedEngine.ifBlank {
                                    if (localOnlyReason != null) "On-Device Research (Zero AI Server)" else "NetPulse AI"
                                },
                                sources = webBundle.sources,
                                isStreaming = false,
                                isError = (errorMessage != null) || (accumulated.isBlank() && webBundle.sources.isEmpty())
                            )
                        } else m
                    },
                    isGenerating = false
                )
            }
        }
    }
}
