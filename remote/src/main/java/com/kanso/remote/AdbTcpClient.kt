package com.kanso.remote

import android.content.Context
import android.os.Handler
import android.os.Looper
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Persistent TCP ADB client with zero-config subnet auto-discovery,
 * fast RemoteShellBridge key injection, and immediate socket release on disconnect.
 */
internal class AdbTcpClient(
    context: Context,
    private val onStatusChanged: (ConnectionState, String?) -> Unit
) {

    enum class ConnectionState {
        DISCONNECTED,
        CONNECTING,
        SCANNING,
        WAITING_TV_AUTH,
        TV_BUSY,
        CONNECTED
    }

    private enum class ConnectOutcome {
        CONNECTED,
        UNREACHABLE,
        TV_BUSY
    }

    private val keyManager = AdbKeyManager(context)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val commandExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "KansoAdbWriter")
    }
    private val scanExecutor = Executors.newFixedThreadPool(24)
    private val nextLocalId = AtomicInteger(1)
    private val flowLock = Object()

    @Volatile private var state = ConnectionState.DISCONNECTED
    @Volatile private var targetHost: String = ""
    @Volatile private var targetPort: Int = 5555
    @Volatile private var disconnectEpoch = 0

    private var socket: Socket? = null
    private var input: InputStream? = null
    private var output: OutputStream? = null

    @Volatile private var bridgeReady = false
    @Volatile private var bridgeLocalId = 0
    @Volatile private var bridgeRemoteId = 0
    @Volatile private var bridgeAwaitingOkay = false
    private var readerThread: Thread? = null

    fun connectAuto(
        preferredHost: String,
        port: Int,
        forceScan: Boolean = false,
        onDiscoveredHost: (String) -> Unit
    ) {
        val epoch = disconnectEpoch
        commandExecutor.execute {
            if (epoch != disconnectEpoch) return@execute

            if (!forceScan && preferredHost.isNotBlank()) {
                when (connectInternal(preferredHost, port, connectTimeoutMs = 1500)) {
                    ConnectOutcome.CONNECTED -> return@execute
                    ConnectOutcome.TV_BUSY -> {
                        // Another device might just be releasing adbd on exit; retry once briefly.
                        try { Thread.sleep(1000) } catch (_: InterruptedException) { return@execute }
                        if (epoch != disconnectEpoch) return@execute
                        when (connectInternal(preferredHost, port, connectTimeoutMs = 1500)) {
                            ConnectOutcome.CONNECTED -> return@execute
                            ConnectOutcome.TV_BUSY -> {
                                updateState(ConnectionState.TV_BUSY, null)
                                return@execute
                            }
                            ConnectOutcome.UNREACHABLE -> {
                                // Fall through to auto-scan
                            }
                        }
                    }
                    ConnectOutcome.UNREACHABLE -> {
                        // Fall through to auto-scan
                    }
                }
            }

            if (epoch != disconnectEpoch) return@execute
            updateState(ConnectionState.SCANNING, null)
            val discovered = scanSubnetBlocking(port)
            if (epoch != disconnectEpoch) return@execute

            if (discovered == null) {
                updateState(ConnectionState.DISCONNECTED, null)
                return@execute
            }

            mainHandler.post { onDiscoveredHost(discovered) }
            when (connectInternal(discovered, port, connectTimeoutMs = 2000)) {
                ConnectOutcome.CONNECTED -> {}
                ConnectOutcome.TV_BUSY -> updateState(ConnectionState.TV_BUSY, null)
                ConnectOutcome.UNREACHABLE -> updateState(ConnectionState.DISCONNECTED, null)
            }
        }
    }

    fun disconnect() {
        disconnectEpoch++
        updateState(ConnectionState.DISCONNECTED, null)
        // Close immediately on a detached thread so backgrounding frees adbd for other phones at once.
        val sockToClose = socket
        closeStateOnly()
        if (sockToClose != null) {
            Thread({
                try { sockToClose.close() } catch (_: Throwable) {}
            }, "KansoAdbClose").start()
        }
    }

    fun sendKeyAsync(keyCode: Int, repeat: Int = 1, onDone: ((Boolean, String?) -> Unit)? = null) {
        commandExecutor.execute {
            var ok = true
            for (i in 0 until repeat.coerceAtLeast(1)) {
                if (bridgeReady) {
                    if (!writeBridgeLine("k $keyCode\n")) {
                        ok = false
                        break
                    }
                } else {
                    if (!runShellInternal("input keyevent $keyCode")) {
                        ok = false
                        break
                    }
                }
            }
            if (onDone != null) {
                mainHandler.post { onDone(ok, if (ok) null else "ยังไม่ได้เชื่อมต่อทีวี") }
            }
        }
    }

    fun sendShellAsync(command: String, onDone: ((Boolean, String?) -> Unit)? = null) {
        commandExecutor.execute {
            val ok = if (bridgeReady) {
                writeBridgeLine("s $command\n")
            } else {
                runShellInternal(command)
            }
            if (onDone != null) {
                mainHandler.post { onDone(ok, if (ok) null else "ยังไม่ได้เชื่อมต่อทีวี") }
            }
        }
    }

    fun shutdown() {
        disconnect()
        commandExecutor.shutdownNow()
        scanExecutor.shutdownNow()
    }

    private fun connectInternal(
        host: String,
        port: Int,
        connectTimeoutMs: Int = 2000
    ): ConnectOutcome {
        closeSocket()
        targetHost = host
        targetPort = port
        updateState(ConnectionState.CONNECTING, null)

        var tcpConnected = false
        var receivedHandshakePacket = false

        return try {
            val sock = Socket()
            sock.tcpNoDelay = true
            sock.connect(InetSocketAddress(host, port), connectTimeoutMs)
            tcpConnected = true
            sock.soTimeout = 4500
            val inStream = sock.getInputStream()
            val outStream = sock.getOutputStream()

            socket = sock
            input = inStream
            output = outStream

            AdbProtocol.writePacket(
                outStream,
                AdbProtocol.A_CNXN,
                AdbProtocol.A_VERSION,
                AdbProtocol.MAX_PAYLOAD,
                "host::\u0000".toByteArray(Charsets.UTF_8)
            )

            var sentPubKey = false
            while (true) {
                val pkt = AdbProtocol.readPacket(inStream)
                receivedHandshakePacket = true
                when (pkt.command) {
                    AdbProtocol.A_CNXN -> {
                        startBridgeIfAvailable(sock, inStream, outStream)
                        sock.soTimeout = if (bridgeReady) 0 else 8000
                        updateState(ConnectionState.CONNECTED, null)
                        return ConnectOutcome.CONNECTED
                    }
                    AdbProtocol.A_AUTH -> {
                        if (pkt.arg0 != AdbProtocol.AUTH_TOKEN) {
                            throw IllegalStateException("Unexpected ADB AUTH arg0: ${pkt.arg0}")
                        }
                        if (!sentPubKey) {
                            val sig = keyManager.signToken(pkt.data)
                            AdbProtocol.writePacket(
                                outStream,
                                AdbProtocol.A_AUTH,
                                AdbProtocol.AUTH_SIGNATURE,
                                0,
                                sig
                            )
                            sentPubKey = true
                        } else {
                            // Give user 30s to accept "Allow USB debugging?" on TV screen.
                            sock.soTimeout = 30000
                            updateState(ConnectionState.WAITING_TV_AUTH, null)
                            AdbProtocol.writePacket(
                                outStream,
                                AdbProtocol.A_AUTH,
                                AdbProtocol.AUTH_RSAPUBLICKEY,
                                0,
                                keyManager.getAdbPublicKeyPayload()
                            )
                        }
                    }
                }
            }
            @Suppress("UNREACHABLE_CODE")
            ConnectOutcome.UNREACHABLE
        } catch (t: Throwable) {
            closeSocket()
            if (tcpConnected && !receivedHandshakePacket && t is SocketTimeoutException) {
                updateState(ConnectionState.TV_BUSY, null)
                ConnectOutcome.TV_BUSY
            } else {
                updateState(ConnectionState.DISCONNECTED, null)
                ConnectOutcome.UNREACHABLE
            }
        }
    }

    private fun startBridgeIfAvailable(sock: Socket, inStream: InputStream, outStream: OutputStream) {
        try {
            sock.soTimeout = 8000
            val localId = nextLocalId.getAndIncrement()
            AdbProtocol.writePacket(
                outStream,
                AdbProtocol.A_OPEN,
                localId,
                0,
                "shell:\u0000".toByteArray(Charsets.UTF_8)
            )

            var remoteId = 0
            var launched = false
            val buf = StringBuilder()
            val deadline = System.currentTimeMillis() + 8000

            while (System.currentTimeMillis() < deadline) {
                val pkt = AdbProtocol.readPacket(inStream)
                if (pkt.arg1 != localId) continue
                when (pkt.command) {
                    AdbProtocol.A_OKAY -> {
                        remoteId = pkt.arg0
                        if (!launched) {
                            launched = true
                            val bootCmd =
                                "P=\$(pm path com.kanso.tv | head -n 1); P=\${P#package:}; " +
                                "if [ -n \"\$P\" ]; then CLASSPATH=\"\$P\" exec app_process / com.kanso.tv.RemoteShellBridge; " +
                                "else echo NO_BRIDGE; fi\n"
                            AdbProtocol.writePacket(
                                outStream,
                                AdbProtocol.A_WRTE,
                                localId,
                                remoteId,
                                bootCmd.toByteArray(Charsets.UTF_8)
                            )
                        }
                    }
                    AdbProtocol.A_WRTE -> {
                        if (remoteId != 0) {
                            AdbProtocol.writePacket(outStream, AdbProtocol.A_OKAY, localId, remoteId)
                        }
                        buf.append(String(pkt.data, Charsets.UTF_8))
                        val text = buf.toString()
                        if (text.contains("READY")) {
                            bridgeLocalId = localId
                            bridgeRemoteId = remoteId
                            bridgeAwaitingOkay = false
                            bridgeReady = true
                            startReaderThread(inStream, outStream)
                            return
                        }
                        if (text.contains("NO_BRIDGE")) {
                            if (remoteId != 0) {
                                AdbProtocol.writePacket(outStream, AdbProtocol.A_CLSE, localId, remoteId)
                            }
                            return
                        }
                    }
                    AdbProtocol.A_CLSE -> {
                        if (remoteId != 0) {
                            AdbProtocol.writePacket(outStream, AdbProtocol.A_CLSE, localId, remoteId)
                        }
                        return
                    }
                }
            }
        } catch (_: Throwable) {
            bridgeReady = false
        }
    }

    private fun startReaderThread(inStream: InputStream, outStream: OutputStream) {
        val t = Thread({
            try {
                while (!Thread.currentThread().isInterrupted && bridgeReady) {
                    val pkt = AdbProtocol.readPacket(inStream)
                    if (pkt.arg1 != bridgeLocalId) continue
                    when (pkt.command) {
                        AdbProtocol.A_OKAY -> {
                            synchronized(flowLock) {
                                bridgeAwaitingOkay = false
                                flowLock.notifyAll()
                            }
                        }
                        AdbProtocol.A_WRTE -> {
                            synchronized(flowLock) {
                                AdbProtocol.writePacket(
                                    outStream,
                                    AdbProtocol.A_OKAY,
                                    bridgeLocalId,
                                    bridgeRemoteId
                                )
                            }
                        }
                        AdbProtocol.A_CLSE -> {
                            break
                        }
                    }
                }
            } catch (_: Throwable) {
            } finally {
                if (bridgeReady) {
                    closeSocket()
                    updateState(ConnectionState.DISCONNECTED, null)
                }
            }
        }, "KansoAdbReader")
        t.isDaemon = true
        readerThread = t
        t.start()
    }

    private fun writeBridgeLine(line: String): Boolean {
        val outStream = output ?: return false
        return try {
            synchronized(flowLock) {
                val deadline = System.currentTimeMillis() + 500L
                while (bridgeAwaitingOkay && bridgeReady && System.currentTimeMillis() < deadline) {
                    val rem = deadline - System.currentTimeMillis()
                    if (rem > 0) flowLock.wait(rem)
                }
                if (!bridgeReady) return false
                bridgeAwaitingOkay = true
                AdbProtocol.writePacket(
                    outStream,
                    AdbProtocol.A_WRTE,
                    bridgeLocalId,
                    bridgeRemoteId,
                    line.toByteArray(Charsets.UTF_8)
                )
            }
            true
        } catch (_: Throwable) {
            closeSocket()
            if (targetHost.isNotBlank() &&
                connectInternal(targetHost, targetPort) == ConnectOutcome.CONNECTED &&
                bridgeReady
            ) {
                try {
                    val retryOut = output ?: return false
                    synchronized(flowLock) {
                        bridgeAwaitingOkay = true
                        AdbProtocol.writePacket(
                            retryOut,
                            AdbProtocol.A_WRTE,
                            bridgeLocalId,
                            bridgeRemoteId,
                            line.toByteArray(Charsets.UTF_8)
                        )
                    }
                    true
                } catch (_: Throwable) {
                    false
                }
            } else {
                false
            }
        }
    }

    private fun runShellInternal(command: String): Boolean {
        if (state != ConnectionState.CONNECTED || socket == null || socket?.isClosed == true) {
            if (targetHost.isBlank()) return false
            if (connectInternal(targetHost, targetPort) != ConnectOutcome.CONNECTED) return false
            if (bridgeReady) {
                return writeBridgeLine("s $command\n")
            }
        }
        return try {
            executeShellOnOpenSocket(command)
            true
        } catch (_: Throwable) {
            if (targetHost.isNotBlank() &&
                connectInternal(targetHost, targetPort) == ConnectOutcome.CONNECTED
            ) {
                try {
                    if (bridgeReady) writeBridgeLine("s $command\n")
                    else {
                        executeShellOnOpenSocket(command)
                        true
                    }
                } catch (_: Throwable) {
                    closeSocket()
                    updateState(ConnectionState.DISCONNECTED, null)
                    false
                }
            } else {
                false
            }
        }
    }

    private fun executeShellOnOpenSocket(command: String) {
        val inStream = input ?: throw IllegalStateException("No ADB input")
        val outStream = output ?: throw IllegalStateException("No ADB output")
        val localId = nextLocalId.getAndIncrement()
        val dest = "shell:$command\u0000".toByteArray(Charsets.UTF_8)

        AdbProtocol.writePacket(outStream, AdbProtocol.A_OPEN, localId, 0, dest)

        var remoteId = 0
        while (true) {
            val pkt = AdbProtocol.readPacket(inStream)
            when (pkt.command) {
                AdbProtocol.A_OKAY -> {
                    if (pkt.arg1 == localId) remoteId = pkt.arg0
                }
                AdbProtocol.A_WRTE -> {
                    if (pkt.arg1 == localId && remoteId != 0) {
                        AdbProtocol.writePacket(outStream, AdbProtocol.A_OKAY, localId, remoteId)
                    }
                }
                AdbProtocol.A_CLSE -> {
                    if (pkt.arg1 == localId) {
                        if (remoteId != 0) {
                            AdbProtocol.writePacket(outStream, AdbProtocol.A_CLSE, localId, remoteId)
                        }
                        return
                    }
                }
            }
        }
    }

    private fun scanSubnetBlocking(port: Int): String? {
        val localIp = findLocalIpv4() ?: return null
        val prefix = localIp.substringBeforeLast('.') + "."
        val futures = (1..254).map { lastOctet ->
            val candidate = "$prefix$lastOctet"
            scanExecutor.submit<String?> {
                if (candidate == localIp) return@submit null
                try {
                    Socket().use { probe ->
                        probe.connect(InetSocketAddress(candidate, port), 600)
                        candidate
                    }
                } catch (_: Throwable) {
                    null
                }
            }
        }
        var found: String? = null
        for (future in futures) {
            try {
                val ip = future.get()
                if (ip != null && found == null) {
                    found = ip
                }
            } catch (_: Throwable) {
            }
        }
        return found
    }

    private fun closeStateOnly() {
        bridgeReady = false
        synchronized(flowLock) {
            bridgeAwaitingOkay = false
            flowLock.notifyAll()
        }
        readerThread?.interrupt()
        readerThread = null
        socket = null
        input = null
        output = null
    }

    private fun closeSocket() {
        val s = socket
        closeStateOnly()
        try { s?.close() } catch (_: Throwable) {}
    }

    private fun updateState(newState: ConnectionState, message: String?) {
        state = newState
        mainHandler.post { onStatusChanged(newState, message) }
    }

    private fun findLocalIpv4(): String? {
        return try {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return null
            for (intf in interfaces) {
                if (!intf.isUp || intf.isLoopback) continue
                for (addr in intf.inetAddresses) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress && addr.isSiteLocalAddress) {
                        return addr.hostAddress
                    }
                }
            }
            null
        } catch (_: Throwable) {
            null
        }
    }
}
