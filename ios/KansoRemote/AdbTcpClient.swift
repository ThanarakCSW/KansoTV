import Darwin
import Foundation

/// Persistent TCP ADB client for iOS with subnet auto-discovery,
/// RemoteShellBridge key injection, and immediate socket release on backgrounding.
final class AdbTcpClient: ObservableObject {

    enum ConnectionState: Equatable {
        case disconnected
        case connecting
        case scanning
        case waitingTvAuth
        case tvBusy
        case connected
    }

    private enum ConnectOutcome {
        case connected
        case unreachable
        case tvBusy
    }

    @Published private(set) var state: ConnectionState = .disconnected

    private let keyManager = AdbKeyManager()
    private let commandQueue = DispatchQueue(label: "com.kanso.remote.adb.writer")
    private let stateLock = NSLock()
    private let flowCond = NSCondition()

    private var socketFD: Int32 = -1
    private var targetHost: String = ""
    private var targetPort: Int = 5555
    private var disconnectEpoch: Int = 0
    private var nextLocalId: UInt32 = 1

    private var bridgeReady = false
    private var bridgeLocalId: UInt32 = 0
    private var bridgeRemoteId: UInt32 = 0
    private var bridgeAwaitingOkay = false
    private var readerThread: Thread?

    func connectAuto(
        preferredHost: String,
        port: Int,
        forceScan: Bool = false,
        onDiscoveredHost: @escaping (String) -> Void
    ) {
        let epoch = currentEpoch()
        commandQueue.async { [weak self] in
            guard let self else { return }
            if epoch != self.currentEpoch() { return }

            if !forceScan && !preferredHost.isEmpty {
                switch self.connectInternal(host: preferredHost, port: port, connectTimeoutMs: 1500) {
                case .connected:
                    return
                case .tvBusy:
                    Thread.sleep(forTimeInterval: 1.0)
                    if epoch != self.currentEpoch() { return }
                    switch self.connectInternal(host: preferredHost, port: port, connectTimeoutMs: 1500) {
                    case .connected:
                        return
                    case .tvBusy:
                        self.updateState(.tvBusy)
                        return
                    case .unreachable:
                        break
                    }
                case .unreachable:
                    break
                }
            }

            if epoch != self.currentEpoch() { return }
            self.updateState(.scanning)
            guard let discovered = self.scanLocalSubnet(port: port) else {
                self.updateState(.disconnected)
                return
            }
            if epoch != self.currentEpoch() { return }

            DispatchQueue.main.async { onDiscoveredHost(discovered) }
            switch self.connectInternal(host: discovered, port: port, connectTimeoutMs: 2000) {
            case .connected:
                break
            case .tvBusy:
                self.updateState(.tvBusy)
            case .unreachable:
                self.updateState(.disconnected)
            }
        }
    }

    func disconnect() {
        stateLock.lock()
        disconnectEpoch += 1
        let fdToClose = socketFD
        socketFD = -1
        stateLock.unlock()

        flowCond.lock()
        bridgeReady = false
        bridgeAwaitingOkay = false
        flowCond.broadcast()
        flowCond.unlock()

        readerThread?.cancel()
        readerThread = nil
        updateState(.disconnected)

        if fdToClose >= 0 {
            DispatchQueue.global(qos: .userInitiated).async {
                Darwin.shutdown(fdToClose, SHUT_RDWR)
                Darwin.close(fdToClose)
            }
        }
    }

    func sendKey(_ keyCode: Int, repeatCount: Int = 1) {
        commandQueue.async { [weak self] in
            guard let self else { return }
            for _ in 0..<max(1, repeatCount) {
                if self.isBridgeReady() {
                    if !self.writeBridgeLine("k \(keyCode)\n") { break }
                } else {
                    if !self.runShellInternal("input keyevent \(keyCode)") { break }
                }
            }
        }
    }

    func sendShell(_ command: String) {
        commandQueue.async { [weak self] in
            guard let self else { return }
            if self.isBridgeReady() {
                _ = self.writeBridgeLine("s \(command)\n")
            } else {
                _ = self.runShellInternal(command)
            }
        }
    }

    private func connectInternal(host: String, port: Int, connectTimeoutMs: Int) -> ConnectOutcome {
        closeSocket()
        targetHost = host
        targetPort = port
        updateState(.connecting)

        var tcpConnected = false
        var receivedHandshakePacket = false

        do {
            let fd = try openTcpSocket(host: host, port: port, timeoutMs: connectTimeoutMs)
            tcpConnected = true

            stateLock.lock()
            socketFD = fd
            stateLock.unlock()

            try writePacket(
                fd: fd,
                command: AdbProtocol.aCNXN,
                arg0: AdbProtocol.aVersion,
                arg1: AdbProtocol.maxPayload,
                data: "host::\0".data(using: .utf8) ?? Data()
            )

            var sentPubKey = false
            while true {
                let pkt = try readPacket(fd: fd, timeoutMs: sentPubKey ? 30000 : 4500)
                receivedHandshakePacket = true

                switch pkt.command {
                case AdbProtocol.aCNXN:
                    startBridgeIfAvailable(fd: fd)
                    updateState(.connected)
                    return .connected
                case AdbProtocol.aAUTH:
                    guard pkt.arg0 == AdbProtocol.authToken else {
                        throw NSError(domain: "AdbTcpClient", code: 10, userInfo: nil)
                    }
                    if !sentPubKey {
                        guard let sig = keyManager.signToken(pkt.data) else {
                            throw NSError(domain: "AdbTcpClient", code: 11, userInfo: nil)
                        }
                        try writePacket(
                            fd: fd,
                            command: AdbProtocol.aAUTH,
                            arg0: AdbProtocol.authSignature,
                            arg1: 0,
                            data: sig
                        )
                        sentPubKey = true
                    } else {
                        updateState(.waitingTvAuth)
                        guard let pubPayload = keyManager.adbPublicKeyPayload() else {
                            throw NSError(domain: "AdbTcpClient", code: 12, userInfo: nil)
                        }
                        try writePacket(
                            fd: fd,
                            command: AdbProtocol.aAUTH,
                            arg0: AdbProtocol.authRSAPublicKey,
                            arg1: 0,
                            data: pubPayload
                        )
                    }
                default:
                    break
                }
            }
        } catch let err as NSError {
            closeSocket()
            if tcpConnected && !receivedHandshakePacket && err.code == ETIMEDOUT {
                updateState(.tvBusy)
                return .tvBusy
            }
            updateState(.disconnected)
            return .unreachable
        }
    }

    private func startBridgeIfAvailable(fd: Int32) {
        do {
            let localId = allocateLocalId()
            try writePacket(
                fd: fd,
                command: AdbProtocol.aOPEN,
                arg0: localId,
                arg1: 0,
                data: "shell:\0".data(using: .utf8) ?? Data()
            )

            var remoteId: UInt32 = 0
            var launched = false
            var accumulated = ""
            let deadline = Date().addingTimeInterval(8.0)

            while Date() < deadline {
                let pkt = try readPacket(fd: fd, timeoutMs: 8000)
                if pkt.arg1 != localId { continue }
                switch pkt.command {
                case AdbProtocol.aOKAY:
                    remoteId = pkt.arg0
                    if !launched {
                        launched = true
                        let bootCmd =
                            "P=$(pm path com.kanso.tv | head -n 1); P=${P#package:}; " +
                            "if [ -n \"$P\" ]; then CLASSPATH=\"$P\" exec app_process / com.kanso.tv.RemoteShellBridge; " +
                            "else echo NO_BRIDGE; fi\n"
                        try writePacket(
                            fd: fd,
                            command: AdbProtocol.aWRTE,
                            arg0: localId,
                            arg1: remoteId,
                            data: bootCmd.data(using: .utf8) ?? Data()
                        )
                    }
                case AdbProtocol.aWRTE:
                    if remoteId != 0 {
                        try writePacket(fd: fd, command: AdbProtocol.aOKAY, arg0: localId, arg1: remoteId)
                    }
                    if let chunk = String(data: pkt.data, encoding: .utf8) {
                        accumulated += chunk
                    }
                    if accumulated.contains("READY") {
                        flowCond.lock()
                        bridgeLocalId = localId
                        bridgeRemoteId = remoteId
                        bridgeAwaitingOkay = false
                        bridgeReady = true
                        flowCond.unlock()
                        startReaderThread(fd: fd)
                        return
                    }
                    if accumulated.contains("NO_BRIDGE") {
                        if remoteId != 0 {
                            try? writePacket(fd: fd, command: AdbProtocol.aCLSE, arg0: localId, arg1: remoteId)
                        }
                        return
                    }
                case AdbProtocol.aCLSE:
                    if remoteId != 0 {
                        try? writePacket(fd: fd, command: AdbProtocol.aCLSE, arg0: localId, arg1: remoteId)
                    }
                    return
                default:
                    break
                }
            }
        } catch {
            flowCond.lock()
            bridgeReady = false
            flowCond.unlock()
        }
    }

    private func startReaderThread(fd: Int32) {
        let t = Thread { [weak self] in
            guard let self else { return }
            while !Thread.current.isCancelled && self.isBridgeReady() {
                do {
                    let pkt = try self.readPacket(fd: fd, timeoutMs: -1)
                    if pkt.arg1 != self.bridgeLocalId { continue }
                    switch pkt.command {
                    case AdbProtocol.aOKAY:
                        self.flowCond.lock()
                        self.bridgeAwaitingOkay = false
                        self.flowCond.broadcast()
                        self.flowCond.unlock()
                    case AdbProtocol.aWRTE:
                        self.flowCond.lock()
                        try? self.writePacket(
                            fd: fd,
                            command: AdbProtocol.aOKAY,
                            arg0: self.bridgeLocalId,
                            arg1: self.bridgeRemoteId
                        )
                        self.flowCond.unlock()
                    case AdbProtocol.aCLSE:
                        self.closeSocket()
                        self.updateState(.disconnected)
                        return
                    default:
                        break
                    }
                } catch {
                    if self.isBridgeReady() {
                        self.closeSocket()
                        self.updateState(.disconnected)
                    }
                    return
                }
            }
        }
        t.name = "KansoAdbReader"
        t.start()
        readerThread = t
    }

    private func writeBridgeLine(_ line: String) -> Bool {
        let fd = currentFD()
        guard fd >= 0, let data = line.data(using: .utf8) else { return false }

        do {
            flowCond.lock()
            let deadline = Date().addingTimeInterval(0.5)
            while bridgeAwaitingOkay && bridgeReady && Date() < deadline {
                flowCond.wait(until: deadline)
            }
            guard bridgeReady else {
                flowCond.unlock()
                return false
            }
            bridgeAwaitingOkay = true
            try writePacket(
                fd: fd,
                command: AdbProtocol.aWRTE,
                arg0: bridgeLocalId,
                arg1: bridgeRemoteId,
                data: data
            )
            flowCond.unlock()
            return true
        } catch {
            flowCond.unlock()
            closeSocket()
            if !targetHost.isEmpty,
               connectInternal(host: targetHost, port: targetPort, connectTimeoutMs: 1500) == .connected,
               isBridgeReady() {
                let retryFD = currentFD()
                guard retryFD >= 0 else { return false }
                flowCond.lock()
                bridgeAwaitingOkay = true
                let ok = (try? writePacket(
                    fd: retryFD,
                    command: AdbProtocol.aWRTE,
                    arg0: bridgeLocalId,
                    arg1: bridgeRemoteId,
                    data: data
                )) != nil
                flowCond.unlock()
                return ok
            }
            return false
        }
    }

    private func runShellInternal(_ command: String) -> Bool {
        if currentFD() < 0 || state != .connected {
            guard !targetHost.isEmpty,
                  connectInternal(host: targetHost, port: targetPort, connectTimeoutMs: 1500) == .connected else {
                return false
            }
            if isBridgeReady() {
                return writeBridgeLine("s \(command)\n")
            }
        }
        do {
            try executeShellOnOpenSocket(fd: currentFD(), command: command)
            return true
        } catch {
            closeSocket()
            updateState(.disconnected)
            return false
        }
    }

    private func executeShellOnOpenSocket(fd: Int32, command: String) throws {
        guard fd >= 0 else { throw NSError(domain: "AdbTcpClient", code: 20, userInfo: nil) }
        let localId = allocateLocalId()
        let dest = "shell:\(command)\0".data(using: .utf8) ?? Data()
        try writePacket(fd: fd, command: AdbProtocol.aOPEN, arg0: localId, arg1: 0, data: dest)

        var remoteId: UInt32 = 0
        while true {
            let pkt = try readPacket(fd: fd, timeoutMs: 8000)
            if pkt.arg1 != localId { continue }
            switch pkt.command {
            case AdbProtocol.aOKAY:
                remoteId = pkt.arg0
            case AdbProtocol.aWRTE:
                if remoteId != 0 {
                    try writePacket(fd: fd, command: AdbProtocol.aOKAY, arg0: localId, arg1: remoteId)
                }
            case AdbProtocol.aCLSE:
                if remoteId != 0 {
                    try? writePacket(fd: fd, command: AdbProtocol.aCLSE, arg0: localId, arg1: remoteId)
                }
                return
            default:
                break
            }
        }
    }

    // MARK: - POSIX Socket Helpers

    private func openTcpSocket(host: String, port: Int, timeoutMs: Int) throws -> Int32 {
        let fd = Darwin.socket(AF_INET, SOCK_STREAM, 0)
        guard fd >= 0 else {
            throw NSError(domain: NSPOSIXErrorDomain, code: Int(errno), userInfo: nil)
        }

        var yes: Int32 = 1
        setsockopt(fd, SOL_SOCKET, SO_NOSIGPIPE, &yes, socklen_t(MemoryLayout<Int32>.size))
        setsockopt(fd, IPPROTO_TCP, TCP_NODELAY, &yes, socklen_t(MemoryLayout<Int32>.size))

        let flags = fcntl(fd, F_GETFL, 0)
        _ = fcntl(fd, F_SETFL, flags | O_NONBLOCK)

        var addr = sockaddr_in()
        addr.sin_len = UInt8(MemoryLayout<sockaddr_in>.size)
        addr.sin_family = sa_family_t(AF_INET)
        addr.sin_port = UInt16(port).bigEndian
        guard inet_pton(AF_INET, host, &addr.sin_addr) == 1 else {
            Darwin.close(fd)
            throw NSError(domain: "AdbTcpClient", code: 30, userInfo: nil)
        }

        let res = withUnsafePointer(to: &addr) {
            $0.withMemoryRebound(to: sockaddr.self, capacity: 1) {
                Darwin.connect(fd, $0, socklen_t(MemoryLayout<sockaddr_in>.size))
            }
        }

        if res != 0 {
            if errno != EINPROGRESS {
                let err = Int(errno)
                Darwin.close(fd)
                throw NSError(domain: NSPOSIXErrorDomain, code: err, userInfo: nil)
            }
            var pfd = pollfd(fd: fd, events: Int16(POLLOUT), revents: 0)
            let pr = Darwin.poll(&pfd, 1, Int32(timeoutMs))
            if pr <= 0 {
                Darwin.close(fd)
                throw NSError(domain: NSPOSIXErrorDomain, code: Int(ETIMEDOUT), userInfo: nil)
            }
            var sockErr: Int32 = 0
            var len = socklen_t(MemoryLayout<Int32>.size)
            getsockopt(fd, SOL_SOCKET, SO_ERROR, &sockErr, &len)
            if sockErr != 0 {
                Darwin.close(fd)
                throw NSError(domain: NSPOSIXErrorDomain, code: Int(sockErr), userInfo: nil)
            }
        }

        _ = fcntl(fd, F_SETFL, flags) // restore blocking mode
        return fd
    }

    private func writePacket(
        fd: Int32,
        command: UInt32,
        arg0: UInt32,
        arg1: UInt32,
        data: Data = Data()
    ) throws {
        let packet = AdbProtocol.encodePacket(command: command, arg0: arg0, arg1: arg1, data: data)
        try packet.withUnsafeBytes { rawBuf in
            guard let base = rawBuf.baseAddress else { return }
            var offset = 0
            while offset < packet.count {
                let written = Darwin.send(fd, base.advanced(by: offset), packet.count - offset, 0)
                if written <= 0 {
                    throw NSError(domain: NSPOSIXErrorDomain, code: Int(errno), userInfo: nil)
                }
                offset += written
            }
        }
    }

    private func readPacket(fd: Int32, timeoutMs: Int32) throws -> AdbProtocol.Packet {
        let headerBytes = try readFully(fd: fd, count: AdbProtocol.headerSize, timeoutMs: timeoutMs)
        let (cmd, arg0, arg1, length) = try AdbProtocol.decodeHeader(headerBytes)
        let payload = length > 0 ? try readFully(fd: fd, count: length, timeoutMs: timeoutMs) : Data()
        return AdbProtocol.Packet(command: cmd, arg0: arg0, arg1: arg1, data: payload)
    }

    private func readFully(fd: Int32, count: Int, timeoutMs: Int32) throws -> Data {
        var buffer = [UInt8](repeating: 0, count: count)
        var offset = 0
        while offset < count {
            if timeoutMs >= 0 {
                var pfd = pollfd(fd: fd, events: Int16(POLLIN), revents: 0)
                let pr = Darwin.poll(&pfd, 1, timeoutMs)
                if pr == 0 {
                    throw NSError(domain: NSPOSIXErrorDomain, code: Int(ETIMEDOUT), userInfo: nil)
                }
                if pr < 0 {
                    if errno == EINTR { continue }
                    throw NSError(domain: NSPOSIXErrorDomain, code: Int(errno), userInfo: nil)
                }
            }
            let n = buffer.withUnsafeMutableBytes { rawBuf -> Int in
                guard let base = rawBuf.baseAddress else { return -1 }
                return Darwin.recv(fd, base.advanced(by: offset), count - offset, 0)
            }
            if n <= 0 {
                throw NSError(domain: NSPOSIXErrorDomain, code: n == 0 ? Int(ECONNRESET) : Int(errno), userInfo: nil)
            }
            offset += n
        }
        return Data(buffer)
    }

    private func scanLocalSubnet(port: Int) -> String? {
        guard let localIp = findLocalWiFiIPv4() else { return nil }
        let parts = localIp.split(separator: ".")
        guard parts.count == 4 else { return nil }
        let prefix = "\(parts[0]).\(parts[1]).\(parts[2])."

        let group = DispatchGroup()
        let queue = DispatchQueue(label: "com.kanso.remote.scan", attributes: .concurrent)
        let semaphore = DispatchSemaphore(value: 24)
        let lock = NSLock()
        var found: String?

        for octet in 1...254 {
            let candidate = "\(prefix)\(octet)"
            if candidate == localIp { continue }
            semaphore.wait()
            lock.lock()
            let alreadyFound = found != nil
            lock.unlock()
            if alreadyFound {
                semaphore.signal()
                break
            }
            group.enter()
            queue.async {
                defer {
                    semaphore.signal()
                    group.leave()
                }
                if let probe = try? self.openTcpSocket(host: candidate, port: port, timeoutMs: 600) {
                    Darwin.close(probe)
                    lock.lock()
                    if found == nil { found = candidate }
                    lock.unlock()
                }
            }
        }
        group.wait()
        return found
    }

    private func findLocalWiFiIPv4() -> String? {
        var ifaddr: UnsafeMutablePointer<ifaddrs>?
        guard getifaddrs(&ifaddr) == 0, let first = ifaddr else { return nil }
        defer { freeifaddrs(ifaddr) }

        var fallback: String?
        var ptr: UnsafeMutablePointer<ifaddrs>? = first
        while let current = ptr {
            let flags = Int32(current.pointee.ifa_flags)
            let isUp = (flags & (IFF_UP | IFF_RUNNING)) == (IFF_UP | IFF_RUNNING)
            let isLoopback = (flags & IFF_LOOPBACK) != 0
            if isUp && !isLoopback, let sa = current.pointee.ifa_addr, sa.pointee.sa_family == UInt8(AF_INET) {
                var hostname = [CChar](repeating: 0, count: Int(NI_MAXHOST))
                if getnameinfo(sa, socklen_t(sa.pointee.sa_len), &hostname, socklen_t(hostname.count), nil, 0, NI_NUMERICHOST) == 0 {
                    let ip = String(cString: hostname)
                    let name = String(cString: current.pointee.ifa_name)
                    if name == "en0" { return ip }
                    if ip.hasPrefix("192.168.") || ip.hasPrefix("10.") { fallback = ip }
                }
            }
            ptr = current.pointee.ifa_next
        }
        return fallback
    }

    private func allocateLocalId() -> UInt32 {
        stateLock.lock()
        let id = nextLocalId
        nextLocalId &+= 1
        stateLock.unlock()
        return id
    }

    private func currentEpoch() -> Int {
        stateLock.lock()
        let e = disconnectEpoch
        stateLock.unlock()
        return e
    }

    private func currentFD() -> Int32 {
        stateLock.lock()
        let fd = socketFD
        stateLock.unlock()
        return fd
    }

    private func isBridgeReady() -> Bool {
        flowCond.lock()
        let ready = bridgeReady
        flowCond.unlock()
        return ready
    }

    private func closeSocket() {
        stateLock.lock()
        let fd = socketFD
        socketFD = -1
        stateLock.unlock()

        flowCond.lock()
        bridgeReady = false
        bridgeAwaitingOkay = false
        flowCond.broadcast()
        flowCond.unlock()

        readerThread?.cancel()
        readerThread = nil

        if fd >= 0 {
            Darwin.shutdown(fd, SHUT_RDWR)
            Darwin.close(fd)
        }
    }

    private func updateState(_ newState: ConnectionState) {
        DispatchQueue.main.async {
            self.state = newState
        }
    }
}
