import Foundation

/// Low-level AOSP ADB protocol framing (24-byte little-endian header + payload).
enum AdbProtocol {
    static let aCNXN: UInt32 = 0x4e58_4e43
    static let aAUTH: UInt32 = 0x4854_5541
    static let aOPEN: UInt32 = 0x4e45_504f
    static let aOKAY: UInt32 = 0x5941_4b4f
    static let aCLSE: UInt32 = 0x4553_4c43
    static let aWRTE: UInt32 = 0x4554_5257

    static let aVersion: UInt32 = 0x0100_0000
    static let maxPayload: UInt32 = 256 * 1024

    static let authToken: UInt32 = 1
    static let authSignature: UInt32 = 2
    static let authRSAPublicKey: UInt32 = 3

    static let headerSize = 24

    struct Packet: Equatable {
        let command: UInt32
        let arg0: UInt32
        let arg1: UInt32
        let data: Data
    }

    static func payloadChecksum(_ data: Data) -> UInt32 {
        var sum: UInt32 = 0
        for byte in data {
            sum &+= UInt32(byte)
        }
        return sum
    }

    static func encodePacket(
        command: UInt32,
        arg0: UInt32,
        arg1: UInt32,
        data: Data = Data()
    ) -> Data {
        var out = Data(capacity: headerSize + data.count)
        appendLE(command, to: &out)
        appendLE(arg0, to: &out)
        appendLE(arg1, to: &out)
        appendLE(UInt32(data.count), to: &out)
        appendLE(payloadChecksum(data), to: &out)
        appendLE(command ^ 0xFFFF_FFFF, to: &out)
        out.append(data)
        return out
    }

    static func decodeHeader(_ headerData: Data) throws -> (command: UInt32, arg0: UInt32, arg1: UInt32, length: Int) {
        guard headerData.count == headerSize else {
            throw NSError(domain: "AdbProtocol", code: 1, userInfo: [NSLocalizedDescriptionKey: "Invalid header size"])
        }
        let command = readLE(headerData, offset: 0)
        let arg0 = readLE(headerData, offset: 4)
        let arg1 = readLE(headerData, offset: 8)
        let length = Int(readLE(headerData, offset: 12))
        let magic = readLE(headerData, offset: 20)
        guard magic == (command ^ 0xFFFF_FFFF) else {
            throw NSError(domain: "AdbProtocol", code: 2, userInfo: [NSLocalizedDescriptionKey: "Invalid magic"])
        }
        guard length >= 0 && length <= Int(maxPayload) else {
            throw NSError(domain: "AdbProtocol", code: 3, userInfo: [NSLocalizedDescriptionKey: "Invalid payload length"])
        }
        return (command, arg0, arg1, length)
    }

    private static func appendLE(_ value: UInt32, to data: inout Data) {
        var le = value.littleEndian
        withUnsafeBytes(of: &le) { data.append(contentsOf: $0) }
    }

    private static func readLE(_ data: Data, offset: Int) -> UInt32 {
        let b0 = UInt32(data[data.startIndex + offset])
        let b1 = UInt32(data[data.startIndex + offset + 1]) << 8
        let b2 = UInt32(data[data.startIndex + offset + 2]) << 16
        let b3 = UInt32(data[data.startIndex + offset + 3]) << 24
        return b0 | b1 | b2 | b3
    }
}
