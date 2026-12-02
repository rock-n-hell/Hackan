package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.model.AiChatMessage
import com.example.model.AiEngineMode
import com.example.model.LocalLlmConfig
import com.example.model.NanoAvailability
import com.example.ui.NetPulseUiState
import com.example.ui.theme.JetBrainsMonoFamily

private val StarterPrompts = listOf(
    "Summarize https://example.com",
    "Check DNS & OSINT for cloudflare.com",
    "Explain how BGP anycast works",
    "Search latest TLS 1.3 RFC overview"
)

@Composable
fun AiAssistantScreen(
    uiState: NetPulseUiState,
    onBack: () -> Unit,
    onSendPrompt: (String) -> Unit,
    onClearChat: () -> Unit,
    onRefreshAvailability: () -> Unit,
    onDownloadNano: () -> Unit,
    onUpdateConfig: (LocalLlmConfig) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val listState = rememberLazyListState()

    var promptInput by remember { mutableStateOf("") }
    var showConfigDialog by remember { mutableStateOf(false) }

    val ai = uiState.ai
    val config = uiState.proxySettings.localLlmConfig

    LaunchedEffect(ai.messages.size) {
        if (ai.messages.isNotEmpty()) {
            listState.animateScrollToItem(ai.messages.lastIndex)
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        // Header bar
        Surface(
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("ai_back_button")) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                    Column {
                        Text("On-Device AI", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = if (config.internetAccessEnabled) {
                                "Web Tools: ON (${uiState.activeProxy?.displayAddress() ?: "Direct"}) • Zero Server Storage"
                            } else {
                                "Offline Local Mode • Zero Server Storage"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Row {
                    IconButton(onClick = { showConfigDialog = true }, modifier = Modifier.testTag("ai_settings_button")) {
                        Icon(Icons.Rounded.Tune, contentDescription = "Configure AI runtime")
                    }
                    IconButton(onClick = onClearChat, modifier = Modifier.testTag("ai_clear_button")) {
                        Icon(Icons.Rounded.DeleteSweep, contentDescription = "Clear AI chat")
                    }
                }
            }
        }

        // Engine Status Banner
        EngineStatusCard(
            config = config,
            nanoAvailability = ai.nanoAvailability,
            nanoDownloadStatus = ai.nanoDownloadStatus,
            isLocalOnline = ai.isLocalEndpointOnline,
            localStatus = ai.localEndpointStatus,
            onToggleInternet = { onUpdateConfig(config.copy(internetAccessEnabled = it)) },
            onDownloadNano = onDownloadNano,
            onRefresh = onRefreshAvailability
        )

        // Chat Stream
        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (ai.messages.isEmpty()) {
                item {
                    Card(
                        shape = MaterialTheme.shapes.large,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.AutoAwesome,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                                Text("Local-First AI • Zero Server Storage", style = MaterialTheme.typography.titleMedium)
                            }
                            Text(
                                "All chats, proxies, and diagnostics remain strictly on this device. By default, no prompts are ever sent to external AI servers—inference runs via on-device Gemini Nano (AICore), local loopback Ollama/llama.cpp (127.0.0.1:11434), or local live web/OSINT research. Cloud Gemini 3.8 Flash is disabled unless you explicitly opt in.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            } else {
                items(ai.messages, key = { it.id }) { msg ->
                    ChatMessageBubble(
                        message = msg,
                        onOpenSourceUrl = { url ->
                            runCatching {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                            }
                        }
                    )
                }
            }
        }

        // Quick Starter Prompts
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            StarterPrompts.forEach { sample ->
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { promptInput = sample }
                ) {
                    Text(
                        text = sample,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                    )
                }
            }
        }

        // Input Row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = promptInput,
                onValueChange = { promptInput = it },
                placeholder = { Text("Ask anything or paste a URL...") },
                maxLines = 3,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = {
                    val p = promptInput
                    if (p.isNotBlank()) {
                        promptInput = ""
                        focusManager.clearFocus()
                        onSendPrompt(p)
                    }
                }),
                modifier = Modifier
                    .weight(1f)
                    .testTag("ai_prompt_input")
            )

            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .size(52.dp)
                    .clip(MaterialTheme.shapes.medium)
                    .clickable(enabled = !ai.isGenerating && promptInput.isNotBlank()) {
                        val p = promptInput
                        promptInput = ""
                        focusManager.clearFocus()
                        onSendPrompt(p)
                    }
                    .testTag("ai_send_button")
            ) {
                Row(
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (ai.isGenerating) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                    } else {
                        Icon(
                            Icons.AutoMirrored.Rounded.Send,
                            contentDescription = "Send prompt",
                            tint = MaterialTheme.colorScheme.onPrimary
                        )
                    }
                }
            }
        }
    }

    if (showConfigDialog) {
        AiConfigDialog(
            initial = config,
            localStatus = ai.localEndpointStatus,
            onDismiss = { showConfigDialog = false },
            onSave = { updated ->
                onUpdateConfig(updated)
                showConfigDialog = false
            }
        )
    }
}

@Composable
private fun EngineStatusCard(
    config: LocalLlmConfig,
    nanoAvailability: NanoAvailability,
    nanoDownloadStatus: String?,
    isLocalOnline: Boolean,
    localStatus: String,
    onToggleInternet: (Boolean) -> Unit,
    onDownloadNano: () -> Unit,
    onRefresh: () -> Unit
) {
    val internetEnabled = config.internetAccessEnabled
    val cloudOptedIn = config.allowCloudAi &&
        (config.engineMode == AiEngineMode.AUTO_HYBRID || config.engineMode == AiEngineMode.FIREBASE_CLOUD)
    val activeSummary = when {
        nanoAvailability == NanoAvailability.AVAILABLE &&
            config.engineMode != AiEngineMode.FIREBASE_CLOUD -> "Active: Gemini Nano (100% On-Device)"
        isLocalOnline && config.engineMode != AiEngineMode.FIREBASE_CLOUD -> "Active: Local Loopback LLM (100% On-Device)"
        cloudOptedIn -> "Cloud Opt-In: Gemini 3.8 Flash (Stateless)"
        else -> "Privacy Mode: On-Device Only (Cloud AI Blocked)"
    }
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        shape = MaterialTheme.shapes.medium
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        Icons.Rounded.Memory,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Column {
                        Text(
                            text = activeSummary,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.secondary
                        )
                        Text(
                            text = "Nano: ${nanoAvailability.name} • Local: $localStatus",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                IconButton(onClick = onRefresh, modifier = Modifier.testTag("ai_refresh_status")) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "Refresh AI engine status")
                }
            }

            if (nanoAvailability == NanoAvailability.DOWNLOADABLE) {
                OutlinedButton(
                    onClick = onDownloadNano,
                    modifier = Modifier.fillMaxWidth().testTag("ai_download_nano_button")
                ) {
                    Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Download On-Device Gemini Nano")
                }
            }

            if (!nanoDownloadStatus.isNullOrBlank()) {
                Text(
                    text = nanoDownloadStatus,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        Icons.Rounded.Language,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(16.dp)
                    )
                    Text("Live Internet Research & Tools", style = MaterialTheme.typography.labelLarge)
                }
                Switch(
                    checked = internetEnabled,
                    onCheckedChange = onToggleInternet,
                    modifier = Modifier.testTag("ai_internet_switch")
                )
            }
        }
    }
}

@Composable
private fun ChatMessageBubble(
    message: AiChatMessage,
    onOpenSourceUrl: (String) -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (message.isUser) Alignment.End else Alignment.Start
    ) {
        Card(
            shape = MaterialTheme.shapes.large,
            border = BorderStroke(
                1.dp,
                when {
                    message.isError -> MaterialTheme.colorScheme.error
                    message.isUser -> MaterialTheme.colorScheme.primary
                    else -> MaterialTheme.colorScheme.outline
                }
            ),
            colors = CardDefaults.cardColors(
                containerColor = if (message.isUser) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainer
                }
            ),
            modifier = Modifier.fillMaxWidth(if (message.isUser) 0.86f else 1f)
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (!message.isUser && message.engineUsed.isNotBlank()) {
                    Text(
                        text = message.engineUsed,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                SelectionContainer {
                    Text(
                        text = message.text,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (message.isUser) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        }
                    )
                }

                if (message.isStreaming) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary)
                        )
                        Text(
                            text = "Generating...",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                if (message.sources.isNotEmpty()) {
                    Text(
                        text = "Sources (${message.sources.size})",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.secondary
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        message.sources.forEach { src ->
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { onOpenSourceUrl(src.url) }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        text = src.title.take(28),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    Icon(
                                        Icons.Rounded.OpenInNew,
                                        contentDescription = "Open source",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(12.dp)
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

@Composable
private fun AiConfigDialog(
    initial: LocalLlmConfig,
    localStatus: String,
    onDismiss: () -> Unit,
    onSave: (LocalLlmConfig) -> Unit
) {
    var mode by remember { mutableStateOf(initial.engineMode) }
    var allowCloud by remember { mutableStateOf(initial.allowCloudAi) }
    var endpoint by remember { mutableStateOf(initial.localEndpointUrl) }
    var modelName by remember { mutableStateOf(initial.localModelName) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("AI Privacy & Runtime Config") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Allow Cloud AI Fallback (Opt-In)", style = MaterialTheme.typography.labelLarge)
                        Text(
                            if (allowCloud) "Sends prompts statelessly to Gemini 3.8 Flash when local models are unavailable."
                            else "OFF (Default): Prompts never leave your device for AI inference.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Switch(
                        checked = allowCloud,
                        onCheckedChange = { enabled ->
                            allowCloud = enabled
                            if (!enabled && (mode == AiEngineMode.AUTO_HYBRID || mode == AiEngineMode.FIREBASE_CLOUD)) {
                                mode = AiEngineMode.STRICT_ON_DEVICE
                            } else if (enabled && mode == AiEngineMode.STRICT_ON_DEVICE) {
                                mode = AiEngineMode.AUTO_HYBRID
                            }
                        },
                        modifier = Modifier.testTag("ai_allow_cloud_switch")
                    )
                }

                Text("Runtime Preference", style = MaterialTheme.typography.labelLarge)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val availableModes = if (allowCloud) {
                        AiEngineMode.entries
                    } else {
                        listOf(
                            AiEngineMode.STRICT_ON_DEVICE,
                            AiEngineMode.GEMINI_NANO,
                            AiEngineMode.LOCAL_ENDPOINT
                        )
                    }
                    availableModes.forEach { m ->
                        FilterChip(
                            selected = mode == m,
                            onClick = { mode = m },
                            label = { Text(m.label) },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        )
                    }
                }

                OutlinedTextField(
                    value = endpoint,
                    onValueChange = { endpoint = it },
                    label = { Text("Local Runtime URL (Ollama / llama.cpp)") },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = JetBrainsMonoFamily),
                    modifier = Modifier.fillMaxWidth().testTag("ai_config_url")
                )

                OutlinedTextField(
                    value = modelName,
                    onValueChange = { modelName = it },
                    label = { Text("Local Model Name") },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = JetBrainsMonoFamily),
                    modifier = Modifier.fillMaxWidth().testTag("ai_config_model")
                )

                Text(
                    text = "Last probe: $localStatus",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(
                        initial.copy(
                            engineMode = mode,
                            allowCloudAi = allowCloud,
                            localEndpointUrl = endpoint,
                            localModelName = modelName
                        )
                    )
                },
                modifier = Modifier.testTag("ai_config_save")
            ) {
                Text("Save & Probe")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}
