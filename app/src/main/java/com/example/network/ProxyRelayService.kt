package com.example.network

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Base64
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R
import com.example.model.ProxyProfile
import com.example.model.ProxyType
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

class ProxyRelayService : Service() {

    companion object {
        const val ACTION_START = "com.example.action.START_RELAY"
        const val ACTION_STOP = "com.example.action.STOP_RELAY"
        const val LISTEN_PORT = 8899
        private const val CHANNEL_ID = "netpulse_relay_channel"
        private const val NOTIFICATION_ID = 4102

        fun start(context: Context) {
            val intent = Intent(context, ProxyRelayService::class.java).apply {
                action = ACTION_START
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, ProxyRelayService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }
    }

    private val running = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    private var acceptExecutor: ExecutorService? = null
    private var clientExecutor: ExecutorService? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopRelay()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            else -> {
                startForegroundWithNotification()
                startRelayIfNeeded()
                return START_STICKY
            }
        }
    }

    override fun onDestroy() {
        stopRelay()
        super.onDestroy()
    }

    private fun startForegroundWithNotification() {
        createNotificationChannel()
        val launchIntent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.relay_notification_title))
            .setContentText(getString(R.string.relay_notification_text))
            .setSmallIcon(android.R.drawable.stat_sys_upload_done)
            .setOngoing(true)
            .setContentIntent(pendingIntent)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.relay_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.relay_channel_desc)
            }
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(channel)
        }
    }

    private fun startRelayIfNeeded() {
        if (!running.compareAndSet(false, true)) return

        acceptExecutor = Executors.newSingleThreadExecutor()
        clientExecutor = Executors.newCachedThreadPool()

        acceptExecutor?.execute {
            try {
                val ss = ServerSocket()
                ss.reuseAddress = true
                ss.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), LISTEN_PORT))
                serverSocket = ss

                val upstream = TrafficFlowBus.activeUpstreamProxy
                TrafficFlowBus.updateRelayStatus(
                    isRunning = true,
                    listenPort = LISTEN_PORT,
                    upstreamLabel = upstream?.displayAddress() ?: "Direct",
                    clearError = true
                )

                while (running.get() && !ss.isClosed) {
                    val client = ss.accept()
                    clientExecutor?.execute { handleClient(client) }
                }
            } catch (e: Exception) {
                if (running.get()) {
                    TrafficFlowBus.updateRelayStatus(
                        isRunning = false,
                        lastError = e.message ?: "Relay socket error"
                    )
                }
            } finally {
                running.set(false)
                TrafficFlowBus.updateRelayStatus(isRunning = false)
            }
        }
    }

    private fun stopRelay() {
        running.set(false)
        runCatching { serverSocket?.close() }
        serverSocket = null
        runCatching { acceptExecutor?.shutdownNow() }
        runCatching { clientExecutor?.shutdownNow() }
        acceptExecutor = null
        clientExecutor = null
        TrafficFlowBus.updateRelayStatus(isRunning = false)
    }

    private fun handleClient(client: Socket) {
        TrafficFlowBus.updateRelayStatus(activeConnectionsDelta = 1)
        val startTime = System.currentTimeMillis()
        var method = "UNKNOWN"
        var targetHost = "unknown"
        var targetPort = 0
        var protocol = "TCP"
        var statusText = "200 OK"
        var isError = false
        var detail = ""
        val bytesOut = AtomicLong(0)
        val bytesIn = AtomicLong(0)

        val upstream = TrafficFlowBus.activeUpstreamProxy
        val upstreamLabel = upstream?.displayAddress() ?: "Direct"

        try {
            client.soTimeout = 30_000
            val clientIn = BufferedInputStream(client.getInputStream())
            val clientOut = client.getOutputStream()

            val headerBytes = readHttpHeaderBlock(clientIn)
            if (headerBytes.isEmpty()) {
                return
            }

            val headerText = String(headerBytes, Charsets.ISO_8859_1)
            val lines = headerText.split("\r\n")
            val requestLine = lines.firstOrNull().orEmpty()
            val parts = requestLine.split(" ")
            if (parts.size < 3) {
                clientOut.write("HTTP/1.1 400 Bad Request\r\n\r\n".toByteArray())
                statusText = "400 Bad Request"
                isError = true
                return
            }

            method = parts[0].uppercase()
            val target = parts[1]
            val httpVersion = parts[2]
            detail = "$requestLine\nUpstream: $upstreamLabel"

            if (method == "CONNECT") {
                protocol = "HTTPS/TLS"
                val hostPort = parseHostPort(target, 443)
                targetHost = hostPort.first
                targetPort = hostPort.second

                val remoteSocket = openUpstreamTunnel(targetHost, targetPort, upstream)
                remoteSocket.use { remote ->
                    remote.soTimeout = 30_000
                    clientOut.write("HTTP/1.1 200 Connection Established\r\nProxy-Agent: NetPulse/1.0\r\n\r\n".toByteArray())
                    clientOut.flush()
                    statusText = "200 Tunnel"

                    pipeBidirectional(
                        clientIn = clientIn,
                        clientOut = clientOut,
                        remoteIn = remote.getInputStream(),
                        remoteOut = remote.getOutputStream(),
                        bytesOut = bytesOut,
                        bytesIn = bytesIn
                    )
                }
            } else {
                protocol = "HTTP"
                val uri = runCatching { URI(target) }.getOrNull()
                val hostHeader = lines.firstOrNull { it.startsWith("Host:", ignoreCase = true) }
                    ?.substringAfter(":")?.trim()
                targetHost = uri?.host ?: hostHeader?.substringBefore(":") ?: "unknown"
                targetPort = when {
                    uri != null && uri.port > 0 -> uri.port
                    hostHeader != null && hostHeader.contains(":") ->
                        hostHeader.substringAfter(":").toIntOrNull() ?: 80
                    else -> 80
                }

                if (upstream != null && (upstream.type == ProxyType.HTTP || upstream.type == ProxyType.HTTPS)) {
                    val upstreamSocket = Socket()
                    upstreamSocket.connect(InetSocketAddress(upstream.host, upstream.port), 10_000)
                    upstreamSocket.use { remote ->
                        remote.soTimeout = 30_000
                        val rOut = remote.getOutputStream()
                        val modifiedHeaders = injectProxyAuthIfNeeded(lines, upstream)
                        val payload = (modifiedHeaders.joinToString("\r\n") + "\r\n\r\n").toByteArray(Charsets.ISO_8859_1)
                        rOut.write(payload)
                        rOut.flush()
                        bytesOut.addAndGet(payload.size.toLong())

                        pipeBidirectional(
                            clientIn = clientIn,
                            clientOut = clientOut,
                            remoteIn = remote.getInputStream(),
                            remoteOut = rOut,
                            bytesOut = bytesOut,
                            bytesIn = bytesIn
                        )
                    }
                } else {
                    val remoteSocket = openDirectOrSocksSocket(targetHost, targetPort, upstream)
                    remoteSocket.use { remote ->
                        remote.soTimeout = 30_000
                        val rOut = remote.getOutputStream()
                        val path = buildString {
                            append(uri?.rawPath?.takeIf { it.isNotEmpty() } ?: "/")
                            uri?.rawQuery?.let { append("?").append(it) }
                        }
                        val rewrittenFirstLine = "$method $path $httpVersion"
                        val filteredHeaders = lines.drop(1)
                            .filterNot { it.startsWith("Proxy-Connection", ignoreCase = true) }
                            .filterNot { it.startsWith("Proxy-Authorization", ignoreCase = true) }
                        val outboundHeader = buildString {
                            append(rewrittenFirstLine).append("\r\n")
                            filteredHeaders.forEach { line ->
                                if (line.isNotEmpty()) append(line).append("\r\n")
                            }
                            append("Connection: close\r\n\r\n")
                        }.toByteArray(Charsets.ISO_8859_1)

                        rOut.write(outboundHeader)
                        rOut.flush()
                        bytesOut.addAndGet(outboundHeader.size.toLong())

                        pipeBidirectional(
                            clientIn = clientIn,
                            clientOut = clientOut,
                            remoteIn = remote.getInputStream(),
                            remoteOut = rOut,
                            bytesOut = bytesOut,
                            bytesIn = bytesIn
                        )
                    }
                }
                statusText = "200 Relayed"
            }
        } catch (e: Exception) {
            isError = true
            statusText = e::class.java.simpleName
            detail = (detail + "\nError: ${e.message}").trim()
            runCatching {
                client.getOutputStream().write("HTTP/1.1 502 Bad Gateway\r\n\r\n".toByteArray())
            }
        } finally {
            runCatching { client.close() }
            val elapsed = (System.currentTimeMillis() - startTime).coerceAtLeast(1L)
            if (targetHost != "unknown") {
                TrafficFlowBus.recordFlow(
                    method = method,
                    host = targetHost,
                    port = targetPort,
                    protocol = protocol,
                    statusText = statusText,
                    isError = isError,
                    latencyMs = elapsed,
                    bytesOut = bytesOut.get(),
                    bytesIn = bytesIn.get(),
                    upstreamLabel = upstreamLabel,
                    detail = detail
                )
            }
            TrafficFlowBus.updateRelayStatus(activeConnectionsDelta = -1)
        }
    }

    private fun openUpstreamTunnel(host: String, port: Int, upstream: ProxyProfile?): Socket {
        if (upstream == null || upstream.type == ProxyType.DIRECT) {
            return Socket().apply { connect(InetSocketAddress(host, port), 10_000) }
        }
        if (upstream.type == ProxyType.SOCKS5) {
            return openDirectOrSocksSocket(host, port, upstream)
        }
        // HTTP / HTTPS upstream proxy tunnel via CONNECT
        val proxySocket = Socket()
        proxySocket.connect(InetSocketAddress(upstream.host, upstream.port), 10_000)
        val out = proxySocket.getOutputStream()
        val connectReq = buildString {
            append("CONNECT $host:$port HTTP/1.1\r\n")
            append("Host: $host:$port\r\n")
            if (upstream.username.isNotBlank()) {
                val token = Base64.encodeToString(
                    "${upstream.username}:${upstream.password}".toByteArray(),
                    Base64.NO_WRAP
                )
                append("Proxy-Authorization: Basic $token\r\n")
            }
            append("\r\n")
        }
        out.write(connectReq.toByteArray(Charsets.ISO_8859_1))
        out.flush()

        val respHeader = String(readHttpHeaderBlock(proxySocket.getInputStream()), Charsets.ISO_8859_1)
        val statusLine = respHeader.lineSequence().firstOrNull().orEmpty()
        if (!statusLine.contains("200")) {
            proxySocket.close()
            throw IllegalStateException("Upstream proxy rejected CONNECT: $statusLine")
        }
        return proxySocket
    }

    private fun openDirectOrSocksSocket(host: String, port: Int, upstream: ProxyProfile?): Socket {
        return if (upstream != null && upstream.type == ProxyType.SOCKS5) {
            val proxy = Proxy(Proxy.Type.SOCKS, InetSocketAddress(upstream.host, upstream.port))
            Socket(proxy).apply {
                connect(InetSocketAddress.createUnresolved(host, port), 10_000)
            }
        } else {
            Socket().apply {
                connect(InetSocketAddress(host, port), 10_000)
            }
        }
    }

    private fun injectProxyAuthIfNeeded(lines: List<String>, upstream: ProxyProfile): List<String> {
        if (upstream.username.isBlank()) return lines
        val token = Base64.encodeToString(
            "${upstream.username}:${upstream.password}".toByteArray(),
            Base64.NO_WRAP
        )
        val filtered = lines.filterNot { it.startsWith("Proxy-Authorization", ignoreCase = true) }
        return listOf(filtered.first()) +
            listOf("Proxy-Authorization: Basic $token") +
            filtered.drop(1)
    }

    private fun pipeBidirectional(
        clientIn: InputStream,
        clientOut: OutputStream,
        remoteIn: InputStream,
        remoteOut: OutputStream,
        bytesOut: AtomicLong,
        bytesIn: AtomicLong
    ) {
        val t1 = Thread {
            copyStream(clientIn, remoteOut, bytesOut)
            runCatching { remoteOut.flush() }
        }
        val t2 = Thread {
            copyStream(remoteIn, clientOut, bytesIn)
            runCatching { clientOut.flush() }
        }
        t1.start()
        t2.start()
        t1.join(35_000)
        t2.join(35_000)
    }

    private fun copyStream(input: InputStream, output: OutputStream, counter: AtomicLong) {
        val buf = ByteArray(8192)
        try {
            while (running.get()) {
                val read = input.read(buf)
                if (read <= 0) break
                output.write(buf, 0, read)
                output.flush()
                counter.addAndGet(read.toLong())
            }
        } catch (_: Exception) {
            // Stream closed normally on socket teardown
        }
    }

    private fun readHttpHeaderBlock(input: InputStream): ByteArray {
        val baos = ByteArrayOutputStream()
        var state = 0
        while (baos.size() < 32_768) {
            val b = input.read()
            if (b == -1) break
            baos.write(b)
            state = when {
                b == '\r'.code && (state == 0 || state == 2) -> state + 1
                b == '\n'.code && (state == 1 || state == 3) -> state + 1
                b == '\r'.code -> 1
                else -> 0
            }
            if (state == 4) break
        }
        return baos.toByteArray()
    }

    private fun parseHostPort(target: String, defaultPort: Int): Pair<String, Int> {
        val idx = target.lastIndexOf(':')
        return if (idx > 0 && idx < target.length - 1) {
            val host = target.substring(0, idx).removePrefix("[").removeSuffix("]")
            val port = target.substring(idx + 1).toIntOrNull() ?: defaultPort
            host to port
        } else {
            target to defaultPort
        }
    }
}
