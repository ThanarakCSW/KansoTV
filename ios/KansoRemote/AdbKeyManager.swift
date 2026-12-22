import Foundation
import Security

/// Manages persistent RSA-2048 keys in Keychain (with UserDefaults fallback) and formats
/// AOSP's 524-byte RSAPublicKey C struct + PKCS#1 v1.5 SHA-1 token signatures.
final class AdbKeyManager {
    private static let keyWords = 64
    private static let defaultsKey = "kanso_ios_adb_private_rsa_der"

    private lazy var keyPair: (privateKey: SecKey, publicKey: SecKey) = {
        loadOrCreateKeyPair()
    }()

    func signToken(_ token: Data) -> Data? {
        var error: Unmanaged<CFError>?
        let sig = SecKeyCreateSignature(
            keyPair.privateKey,
            .rsaSignatureDigestPKCS1v15SHA1,
            token as CFData,
            &error
        )
        return sig as Data?
    }

    func adbPublicKeyPayload() -> Data? {
        guard let pubDER = SecKeyCopyExternalRepresentation(keyPair.publicKey, nil) as Data?,
              let structBytes = try? Self.encodeAdbPublicKeyStruct(pkcs1PublicKeyDER: pubDER) else {
            return nil
        }
        let b64 = structBytes.base64EncodedString()
        return "\(b64) kanso@ios\0".data(using: .utf8)
    }

    private func loadOrCreateKeyPair() -> (SecKey, SecKey) {
        if let b64 = UserDefaults.standard.string(forKey: Self.defaultsKey),
           let privData = Data(base64Encoded: b64) {
            let attrs: [String: Any] = [
                kSecAttrKeyType as String: kSecAttrKeyTypeRSA,
                kSecAttrKeyClass as String: kSecAttrKeyClassPrivate,
                kSecAttrKeySizeInBits as String: 2048
            ]
            if let priv = SecKeyCreateWithData(privData as CFData, attrs as CFDictionary, nil),
               let pub = SecKeyCopyPublicKey(priv) {
                return (priv, pub)
            }
        }

        let params: [String: Any] = [
            kSecAttrKeyType as String: kSecAttrKeyTypeRSA,
            kSecAttrKeySizeInBits as String: 2048,
            kSecPrivateKeyAttrs as String: [
                kSecAttrIsPermanent as String: false
            ]
        ]
        var error: Unmanaged<CFError>?
        guard let priv = SecKeyCreateRandomKey(params as CFDictionary, &error),
              let pub = SecKeyCopyPublicKey(priv) else {
            fatalError("Failed to generate RSA-2048 key pair: \(String(describing: error?.takeRetainedValue()))")
        }

        if let privData = SecKeyCopyExternalRepresentation(priv, nil) as Data? {
            UserDefaults.standard.set(privData.base64EncodedString(), forKey: Self.defaultsKey)
        }
        return (priv, pub)
    }

    // MARK: - Pure Swift AOSP RSAPublicKey Struct Encoding

    static func encodeAdbPublicKeyStruct(pkcs1PublicKeyDER der: Data) throws -> Data {
        let (modulusBE, exponent) = try parsePKCS1PublicKey(der)
        guard modulusBE.count == 256 else {
            throw NSError(domain: "AdbKeyManager", code: 1, userInfo: [NSLocalizedDescriptionKey: "Expected 2048-bit modulus, got \(modulusBE.count) bytes"])
        }

        // Convert 256-byte big-endian modulus into 64 little-endian UInt32 words (lowest 32-bit word first).
        let nWords = bigEndianBytesToLEWords(modulusBE)
        let n0inv = computeN0Inv(n0: nWords[0])
        let rrWords = computeR2ModN(nWords: nWords)

        var out = Data(capacity: 524)
        appendLE(UInt32(keyWords), to: &out)
        appendLE(n0inv, to: &out)
        for w in nWords { appendLE(w, to: &out) }
        for w in rrWords { appendLE(w, to: &out) }
        appendLE(exponent, to: &out)
        return out
    }

    static func computeN0Inv(n0: UInt32) -> UInt32 {
        var inv: UInt32 = 1
        for _ in 0..<5 {
            inv = inv &* (2 &- n0 &* inv)
        }
        return 0 &- inv
    }

    static func bigEndianBytesToLEWords(_ bytes: Data) -> [UInt32] {
        var padded = [UInt8](repeating: 0, count: 256)
        let slice = Array(bytes.suffix(256))
        let offset = 256 - slice.count
        for i in 0..<slice.count {
            padded[offset + i] = slice[i]
        }

        var words = [UInt32](repeating: 0, count: keyWords)
        for wordIndex in 0..<keyWords {
            let end = 256 - (wordIndex * 4)
            let b3 = UInt32(padded[end - 4]) << 24
            let b2 = UInt32(padded[end - 3]) << 16
            let b1 = UInt32(padded[end - 2]) << 8
            let b0 = UInt32(padded[end - 1])
            words[wordIndex] = b3 | b2 | b1 | b0
        }
        return words
    }

    /// Computes (2^4096) mod N using repeated doubling and conditional subtraction.
    private static func computeR2ModN(nWords: [UInt32]) -> [UInt32] {
        var r = [UInt32](repeating: 0, count: keyWords + 1)
        r[0] = 1
        for _ in 0..<4096 {
            // Shift left by 1 bit
            var carry: UInt32 = 0
            for i in 0..<r.count {
                let nextCarry = r[i] >> 31
                r[i] = (r[i] << 1) | carry
                carry = nextCarry
            }
            if compareGE(r, nWords) {
                subtractInPlace(&r, nWords)
            }
        }
        return Array(r.prefix(keyWords))
    }

    private static func compareGE(_ r: [UInt32], _ n: [UInt32]) -> Bool {
        if r[keyWords] != 0 { return true }
        for i in stride(from: keyWords - 1, through: 0, by: -1) {
            if r[i] != n[i] {
                return r[i] > n[i]
            }
        }
        return true
    }

    private static func subtractInPlace(_ r: inout [UInt32], _ n: [UInt32]) {
        var borrow: UInt64 = 0
        for i in 0..<keyWords {
            let lhs = UInt64(r[i])
            let rhs = UInt64(n[i]) + borrow
            if lhs >= rhs {
                r[i] = UInt32(lhs - rhs)
                borrow = 0
            } else {
                r[i] = UInt32((1 << 32) + lhs - rhs)
                borrow = 1
            }
        }
        if borrow > 0 {
            r[keyWords] = r[keyWords] &- UInt32(borrow)
        }
    }

    static func parsePKCS1PublicKey(_ der: Data) throws -> (Data, UInt32) {
        let bytes = Array(der)
        var idx = 0
        guard try readTagAndLength(bytes, idx: &idx, expectedTag: 0x30) > 0 else {
            throw NSError(domain: "AdbKeyManager", code: 2, userInfo: [NSLocalizedDescriptionKey: "Invalid ASN.1 sequence"])
        }
        let modLen = try readTagAndLength(bytes, idx: &idx, expectedTag: 0x02)
        var modBytes = Array(bytes[idx..<(idx + modLen)])
        idx += modLen
        while modBytes.count > 256 && modBytes.first == 0x00 {
            modBytes.removeFirst()
        }

        let expLen = try readTagAndLength(bytes, idx: &idx, expectedTag: 0x02)
        var exp: UInt32 = 0
        for i in 0..<expLen {
            exp = (exp << 8) | UInt32(bytes[idx + i])
        }
        return (Data(modBytes), exp)
    }

    private static func readTagAndLength(_ bytes: [UInt8], idx: inout Int, expectedTag: UInt8) throws -> Int {
        guard idx < bytes.count, bytes[idx] == expectedTag else {
            throw NSError(domain: "AdbKeyManager", code: 3, userInfo: [NSLocalizedDescriptionKey: "Unexpected ASN.1 tag"])
        }
        idx += 1
        guard idx < bytes.count else {
            throw NSError(domain: "AdbKeyManager", code: 4, userInfo: [NSLocalizedDescriptionKey: "Truncated ASN.1 length"])
        }
        let first = bytes[idx]
        idx += 1
        if first < 0x80 {
            return Int(first)
        }
        let count = Int(first & 0x7F)
        guard count > 0, count <= 4, idx + count <= bytes.count else {
            throw NSError(domain: "AdbKeyManager", code: 5, userInfo: [NSLocalizedDescriptionKey: "Invalid ASN.1 length bytes"])
        }
        var length = 0
        for _ in 0..<count {
            length = (length << 8) | Int(bytes[idx])
            idx += 1
        }
        return length
    }

    private static func appendLE(_ value: UInt32, to data: inout Data) {
        var le = value.littleEndian
        withUnsafeBytes(of: &le) { data.append(contentsOf: $0) }
    }
}
