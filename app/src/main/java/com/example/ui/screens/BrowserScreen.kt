package com.example.ui.screens

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.HttpAuthHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.VpnKey
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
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
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import com.example.model.ProxyProfile
import com.example.model.RoutingMode
import com.example.ui.NetPulseUiState
import com.example.ui.theme.JetBrainsMonoFamily
import java.net.URLEncoder

private val QuickBookmarks = listOf(
    "IP Check" to "https://api.ipify.org",
    "Headers" to "https://httpbin.org/headers",
    "Example" to "https://example.com",
    "DuckDuckGo" to "https://duckduckgo.com",
    "Wikipedia" to "https://en.m.wikipedia.org"
)

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun BrowserScreen(
    uiState: NetPulseUiState,
    onSelectRoutingMode: (RoutingMode) -> Unit,
    onSelectProxy: (String?) -> Unit,
    onToggleRouteViaRelay: (Boolean) -> Unit,
    onStartRelayIfStopped: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val executor = remember(context) { ContextCompat.getMainExecutor(context) }

    var urlBarText by rememberSaveable { mutableStateOf("https://api.ipify.org") }
    var currentLoadedUrl by rememberSaveable { mutableStateOf("https://api.ipify.org") }
    var canGoBack by remember { mutableStateOf(false) }
    var canGoForward by remember { mutableStateOf(false) }
    var loadProgress by remember { mutableIntStateOf(100) }
    var webError by remember { mutableStateOf<String?>(null) }
    var showProxyPicker by remember { mutableStateOf(false) }

    val activeProxy = uiState.activeProxy
    val relayRunning = uiState.relayState.isRunning
    val routeViaRelay = uiState.proxySettings.routeBrowserViaRelay

    val webView = remember {
        WebView(context).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.databaseEnabled = false
            @Suppress("DEPRECATION")
            settings.saveFormData = false
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
            settings.builtInZoomControls = true
            settings.displayZoomControls = false
            runCatching {
                CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
            }
        }
    }

    // Apply WebView proxy override whenever proxy or relay state changes
    LaunchedEffect(activeProxy, relayRunning, routeViaRelay) {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
            runCatching {
                val controller = ProxyController.getInstance()
                when {
                    routeViaRelay && relayRunning -> {
                        val config = ProxyConfig.Builder()
                            .addProxyRule("http://127.0.0.1:${uiState.relayState.listenPort}")
                            .build()
                        controller.setProxyOverride(config, executor) { }
                    }
                    activeProxy != null && activeProxy.host.isNotBlank() -> {
                        val rule = "${activeProxy.type.scheme}://${activeProxy.host}:${activeProxy.port}"
                        val config = ProxyConfig.Builder()
                            .addProxyRule(rule)
                            .build()
                        controller.setProxyOverride(config, executor) { }
                    }
                    else -> {
                        controller.clearProxyOverride(executor) { }
                    }
                }
            }.onFailure { err ->
                webError = "Proxy rule error: ${err.message}"
            }
        }
    }

    DisposableEffect(activeProxy) {
        webView.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                webError = null
                if (!url.isNullOrBlank()) {
                    urlBarText = url
                    currentLoadedUrl = url
                }
                canGoBack = view?.canGoBack() == true
                canGoForward = view?.canGoForward() == true
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                if (!url.isNullOrBlank()) {
                    urlBarText = url
                    currentLoadedUrl = url
                }
                canGoBack = view?.canGoBack() == true
                canGoForward = view?.canGoForward() == true
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                if (request?.isForMainFrame == true) {
                    webError = error?.description?.toString() ?: "Failed to load page"
                }
            }

            override fun onReceivedHttpAuthRequest(
                view: WebView?,
                handler: HttpAuthHandler?,
                host: String?,
                realm: String?
            ) {
                val p = activeProxy
                if (p != null && p.username.isNotBlank()) {
                    handler?.proceed(p.username, p.password)
                } else {
                    super.onReceivedHttpAuthRequest(view, handler, host, realm)
                }
            }
        }
        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                loadProgress = newProgress
            }
        }
        onDispose { }
    }

    DisposableEffect(Unit) {
        if (webView.url == null) {
            webView.loadUrl(currentLoadedUrl)
        }
        onDispose {
            webView.stopLoading()
            webView.destroy()
        }
    }

    fun navigateTo(rawInput: String) {
        val target = normalizeBrowserUrl(rawInput)
        urlBarText = target
        webError = null
        focusManager.clearFocus()
        webView.loadUrl(target)
    }

    val routeSummary = when {
        routeViaRelay && relayRunning -> "Relay 127.0.0.1:${uiState.relayState.listenPort} → ${activeProxy?.displayAddress() ?: "Direct"}"
        activeProxy != null -> activeProxy.displayAddress()
        else -> "Direct Connection"
    }

    Column(modifier = modifier.fillMaxSize()) {
        // Browser Top Control Bar
        Surface(
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 2.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    IconButton(
                        onClick = { if (webView.canGoBack()) webView.goBack() },
                        enabled = canGoBack,
                        modifier = Modifier.testTag("browser_back_button")
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                    IconButton(
                        onClick = { if (webView.canGoForward()) webView.goForward() },
                        enabled = canGoForward,
                        modifier = Modifier.testTag("browser_forward_button")
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = "Forward")
                    }

                    OutlinedTextField(
                        value = urlBarText,
                        onValueChange = { urlBarText = it },
                        singleLine = true,
                        leadingIcon = {
                            val isHttps = currentLoadedUrl.startsWith("https://", ignoreCase = true)
                            Icon(
                                imageVector = if (isHttps) Icons.Rounded.Lock else Icons.Rounded.LockOpen,
                                contentDescription = if (isHttps) "HTTPS secure" else "HTTP cleartext",
                                tint = if (isHttps) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.tertiary,
                                modifier = Modifier.size(18.dp)
                            )
                        },
                        textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = JetBrainsMonoFamily),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                        keyboardActions = KeyboardActions(onGo = { navigateTo(urlBarText) }),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("browser_url_input")
                    )

                    IconButton(
                        onClick = { webView.reload() },
                        modifier = Modifier.testTag("browser_reload_button")
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Reload page")
                    }
                }

                // Active Proxy Switcher Pill + Bookmarks Row
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)),
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { showProxyPicker = true }
                            .testTag("browser_proxy_pill")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                Icons.Rounded.VpnKey,
                                contentDescription = "Change browser proxy",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = routeSummary,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    QuickBookmarks.forEach { (label, url) ->
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { navigateTo(url) }
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
            }
        }

        if (loadProgress in 1..99) {
            LinearProgressIndicator(
                progress = { loadProgress / 100f },
                modifier = Modifier.fillMaxWidth().height(2.dp)
            )
        }

        if (webError != null) {
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "Load error: $webError",
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            AndroidView(
                factory = { webView },
                modifier = Modifier.fillMaxSize().testTag("browser_webview")
            )
        }
    }

    if (showProxyPicker) {
        BrowserProxyPickerDialog(
            proxies = uiState.proxySettings.proxies,
            routingMode = uiState.proxySettings.routingMode,
            selectedProxyId = uiState.proxySettings.selectedProxyId,
            routeViaRelay = routeViaRelay,
            relayRunning = relayRunning,
            onToggleRouteViaRelay = { enabled ->
                onToggleRouteViaRelay(enabled)
                if (enabled && !relayRunning) {
                    onStartRelayIfStopped()
                }
            },
            onSelectDirect = {
                onSelectRoutingMode(RoutingMode.DIRECT)
                showProxyPicker = false
            },
            onSelectProxy = { proxy ->
                onSelectProxy(proxy.id)
                showProxyPicker = false
            },
            onDismiss = { showProxyPicker = false }
        )
    }
}

@Composable
private fun BrowserProxyPickerDialog(
    proxies: List<ProxyProfile>,
    routingMode: RoutingMode,
    selectedProxyId: String?,
    routeViaRelay: Boolean,
    relayRunning: Boolean,
    onToggleRouteViaRelay: (Boolean) -> Unit,
    onSelectDirect: () -> Unit,
    onSelectProxy: (ProxyProfile) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Browser Proxy Route") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Inspect via Local Relay", style = MaterialTheme.typography.titleSmall)
                        Text(
                            if (relayRunning) "Relay active on 127.0.0.1:8899" else "Starts local relay to log requests in Traffic tab",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Switch(
                        checked = routeViaRelay,
                        onCheckedChange = onToggleRouteViaRelay
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.small)
                        .clickable { onSelectDirect() }
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(
                        selected = routingMode == RoutingMode.DIRECT,
                        onClick = onSelectDirect
                    )
                    Text("Direct Connection (No Upstream Proxy)", style = MaterialTheme.typography.bodyMedium)
                }

                if (proxies.isEmpty()) {
                    Text(
                        "Add custom HTTP/SOCKS5 proxies in the Proxies tab to switch routes here.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    proxies.forEach { proxy ->
                        val selected = routingMode != RoutingMode.DIRECT && selectedProxyId == proxy.id
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(MaterialTheme.shapes.small)
                                .clickable { onSelectProxy(proxy) }
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = selected,
                                onClick = { onSelectProxy(proxy) }
                            )
                            Column {
                                Text(proxy.name, style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    proxy.displayAddress(),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Done")
            }
        }
    )
}

private fun normalizeBrowserUrl(input: String): String {
    val trimmed = input.trim()
    if (trimmed.isEmpty()) return "https://example.com"
    if (trimmed.startsWith("http://", ignoreCase = true) ||
        trimmed.startsWith("https://", ignoreCase = true)
    ) {
        return trimmed
    }
    if (!trimmed.contains(" ") && trimmed.contains(".")) {
        return "https://$trimmed"
    }
    val encoded = URLEncoder.encode(trimmed, "UTF-8")
    return "https://duckduckgo.com/?q=$encoded"
}
