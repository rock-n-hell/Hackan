package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.MonitorHeart
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.R
import com.example.model.NanoAvailability
import com.example.ui.screens.AiAssistantScreen
import com.example.ui.screens.BrowserScreen
import com.example.ui.screens.ConsoleScreen
import com.example.ui.screens.DiagnosticsScreen
import com.example.ui.screens.ProxiesScreen
import com.example.ui.screens.TrafficScreen
import kotlinx.coroutines.launch

const val ROUTE_DIAGNOSTICS = "diagnostics"
const val ROUTE_TRAFFIC = "traffic"
const val ROUTE_PROXIES = "proxies"
const val ROUTE_BROWSER = "browser"
const val ROUTE_CONSOLE = "console"
const val ROUTE_AI = "device_ai"

private data class NavDestinationItem(
    val route: String,
    val labelRes: Int,
    val icon: ImageVector
)

private val TopLevelDestinations = listOf(
    NavDestinationItem(ROUTE_DIAGNOSTICS, R.string.nav_diagnostics, Icons.Rounded.NetworkCheck),
    NavDestinationItem(ROUTE_TRAFFIC, R.string.nav_traffic, Icons.Rounded.MonitorHeart),
    NavDestinationItem(ROUTE_PROXIES, R.string.nav_proxies, Icons.Rounded.SwapHoriz),
    NavDestinationItem(ROUTE_BROWSER, R.string.nav_browser, Icons.Rounded.Language),
    NavDestinationItem(ROUTE_CONSOLE, R.string.nav_console, Icons.Rounded.Terminal)
)

@Composable
fun NetPulseApp(
    viewModel: NetPulseViewModel = viewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val navController = rememberNavController()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = navBackStackEntry?.destination
    val isOnAiScreen = currentDestination?.route == ROUTE_AI
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var showPrivacyDialog by remember { mutableStateOf(false) }

    fun navigateTopLevel(route: String) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            contentWindowInsets = WindowInsets.safeDrawing,
            topBar = {
                if (!isOnAiScreen) {
                    Surface(
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.windowInsetsPadding(WindowInsets.statusBars)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.app_name),
                                    style = MaterialTheme.typography.titleLarge,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = uiState.activeProxy?.displayAddress() ?: "Direct Connection",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                IconButton(
                                    onClick = { showPrivacyDialog = true },
                                    modifier = Modifier.testTag("privacy_shield_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.VerifiedUser,
                                        contentDescription = "Local privacy status and wipe data",
                                        tint = MaterialTheme.colorScheme.secondary
                                    )
                                }

                                val aiReady = uiState.ai.nanoAvailability == NanoAvailability.AVAILABLE ||
                                    uiState.ai.isLocalEndpointOnline
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable { navController.navigate(ROUTE_AI) }
                                        .testTag("open_device_ai_button")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(8.dp)
                                                .clip(CircleShape)
                                                .background(
                                                    if (aiReady) MaterialTheme.colorScheme.secondary
                                                    else MaterialTheme.colorScheme.primary
                                                )
                                        )
                                        Icon(
                                            Icons.Rounded.AutoAwesome,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Text(
                                            text = stringResource(R.string.nav_ai),
                                            style = MaterialTheme.typography.labelLarge,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            },
            bottomBar = {
                if (!useRail && !isOnAiScreen) {
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surface,
                        windowInsets = WindowInsets.navigationBars
                    ) {
                        TopLevelDestinations.forEach { dest ->
                            val selected = currentDestination?.hierarchy?.any { it.route == dest.route } == true
                            val label = stringResource(dest.labelRes)
                            NavigationBarItem(
                                selected = selected,
                                onClick = { navigateTopLevel(dest.route) },
                                icon = {
                                    Icon(dest.icon, contentDescription = label)
                                },
                                label = {
                                    Text(
                                        text = label,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                modifier = Modifier.testTag("nav_${dest.route}")
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useRail && !isOnAiScreen) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.windowInsetsPadding(WindowInsets.navigationBars)
                    ) {
                        TopLevelDestinations.forEach { dest ->
                            val selected = currentDestination?.hierarchy?.any { it.route == dest.route } == true
                            val label = stringResource(dest.labelRes)
                            NavigationRailItem(
                                selected = selected,
                                onClick = { navigateTopLevel(dest.route) },
                                icon = { Icon(dest.icon, contentDescription = label) },
                                label = { Text(label) },
                                modifier = Modifier.testTag("rail_${dest.route}")
                            )
                        }
                    }
                }

                NavHost(
                    navController = navController,
                    startDestination = ROUTE_DIAGNOSTICS,
                    modifier = Modifier.weight(1f).fillMaxSize()
                ) {
                    composable(ROUTE_DIAGNOSTICS) {
                        DiagnosticsScreen(
                            uiState = uiState,
                            onRefreshNetwork = viewModel::refreshNetworkInfo,
                            onSelectTool = viewModel::selectDiagnosticTab,
                            onTargetChange = viewModel::updateTargetInput,
                            onPortsChange = viewModel::updatePortsInput,
                            onRunDiagnostic = viewModel::runActiveDiagnostic,
                            onOpenProxiesTab = { navigateTopLevel(ROUTE_PROXIES) }
                        )
                    }

                    composable(ROUTE_TRAFFIC) {
                        TrafficScreen(
                            uiState = uiState,
                            onToggleRelay = viewModel::toggleRelayService,
                            onClearLogs = viewModel::clearTrafficLogs,
                            onBuildCsvExport = viewModel::buildTrafficCsvReport,
                            onShowMessage = { msg ->
                                scope.launch { snackbarHostState.showSnackbar(msg) }
                            }
                        )
                    }

                    composable(ROUTE_PROXIES) {
                        ProxiesScreen(
                            uiState = uiState,
                            onSelectRoutingMode = viewModel::setRoutingMode,
                            onSelectProxy = viewModel::selectProxy,
                            onToggleChainMember = viewModel::toggleProxyInChain,
                            onSaveProxy = viewModel::saveProxyProfile,
                            onDeleteProxy = viewModel::deleteProxyProfile,
                            onTestProxy = viewModel::testSingleProxy,
                            onBenchmarkAll = viewModel::benchmarkAllProxies
                        )
                    }

                    composable(ROUTE_BROWSER) {
                        BrowserScreen(
                            uiState = uiState,
                            onSelectRoutingMode = viewModel::setRoutingMode,
                            onSelectProxy = viewModel::selectProxy,
                            onToggleRouteViaRelay = viewModel::setRouteBrowserViaRelay,
                            onStartRelayIfStopped = {
                                if (!uiState.relayState.isRunning) {
                                    viewModel.toggleRelayService()
                                }
                            }
                        )
                    }

                    composable(ROUTE_CONSOLE) {
                        ConsoleScreen(
                            uiState = uiState,
                            onExecuteCommand = viewModel::executeConsoleCommand
                        )
                    }

                    composable(ROUTE_AI) {
                        AiAssistantScreen(
                            uiState = uiState,
                            onBack = { navController.popBackStack() },
                            onSendPrompt = viewModel::sendAiPrompt,
                            onClearChat = viewModel::clearAiChat,
                            onRefreshAvailability = viewModel::refreshAiEngineAvailability,
                            onDownloadNano = viewModel::downloadGeminiNanoWeights,
                            onUpdateConfig = viewModel::updateAiConfig
                        )
                    }
                }
            }
        }
    }

    if (showPrivacyDialog) {
        val llmCfg = uiState.proxySettings.localLlmConfig
        AlertDialog(
            onDismissRequest = { showPrivacyDialog = false },
            icon = {
                Icon(
                    Icons.Rounded.VerifiedUser,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.secondary
                )
            },
            title = { Text("Zero-Server Privacy Guarantee") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "• No Remote Database: NetPulse stores zero accounts, zero analytics, and zero data on external storage servers.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        "• Cloud Auto-Backup Disabled: Android cloud backup and cross-device transfer are blocked in the app manifest.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        "• Local Only: Saved proxies live strictly in app-private device storage; traffic logs, terminal history, and AI chats exist only in device memory.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        text = if (llmCfg.allowCloudAi) {
                            "• AI Status: Cloud Opt-In is ON (stateless Gemini 3.8 Flash). Toggle OFF in Device AI settings for strict offline/local AI."
                        } else {
                            "• AI Status: Strict On-Device Only — zero prompts are sent to external AI servers."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.secondary
                    )
                    OutlinedButton(
                        onClick = {
                            viewModel.wipeAllLocalData()
                            showPrivacyDialog = false
                            scope.launch {
                                snackbarHostState.showSnackbar("All local proxies, logs, cookies, and chats wiped.")
                            }
                        },
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = MaterialTheme.colorScheme.error
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("wipe_all_local_data_button")
                    ) {
                        Icon(
                            Icons.Rounded.DeleteForever,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Text("  Wipe All Local Data")
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showPrivacyDialog = false }) {
                    Text("Close")
                }
            }
        )
    }
}
