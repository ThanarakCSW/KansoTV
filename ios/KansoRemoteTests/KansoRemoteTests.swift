import XCTest
@testable import KansoRemote

final class KansoRemoteTests: XCTestCase {

    func testAdbProtocolPacketRoundTrip() throws {
        let payload = Data("host::\0".utf8)
        let encoded = AdbProtocol.encodePacket(
            command: AdbProtocol.aCNXN,
            arg0: AdbProtocol.aVersion,
            arg1: AdbProtocol.maxPayload,
            data: payload
        )
        let header = encoded.prefix(AdbProtocol.headerSize)
        let (cmd, arg0, arg1, length) = try AdbProtocol.decodeHeader(header)
        XCTAssertEqual(cmd, AdbProtocol.aCNXN)
        XCTAssertEqual(arg0, AdbProtocol.aVersion)
        XCTAssertEqual(arg1, AdbProtocol.maxPayload)
        XCTAssertEqual(length, payload.count)
        XCTAssertEqual(encoded.dropFirst(AdbProtocol.headerSize), payload)
    }

    func testAdbKeyManagerMontgomeryAndStruct() throws {
        let params: [String: Any] = [
            kSecAttrKeyType as String: kSecAttrKeyTypeRSA,
            kSecAttrKeySizeInBits as String: 2048,
            kSecPrivateKeyAttrs as String: [kSecAttrIsPermanent as String: false]
        ]
        var err: Unmanaged<CFError>?
        let priv = try XCTUnwrap(SecKeyCreateRandomKey(params as CFDictionary, &err))
        let pub = try XCTUnwrap(SecKeyCopyPublicKey(priv))
        let pubDER = try XCTUnwrap(SecKeyCopyExternalRepresentation(pub, nil) as Data?)

        let structBytes = try AdbKeyManager.encodeAdbPublicKeyStruct(pkcs1PublicKeyDER: pubDER)
        XCTAssertEqual(structBytes.count, 524)

        let len = structBytes.withUnsafeBytes { $0.load(fromByteOffset: 0, as: UInt32.self).littleEndian }
        let n0inv = structBytes.withUnsafeBytes { $0.load(fromByteOffset: 4, as: UInt32.self).littleEndian }
        let n0 = structBytes.withUnsafeBytes { $0.load(fromByteOffset: 8, as: UInt32.self).littleEndian }
        XCTAssertEqual(len, 64)
        XCTAssertEqual(n0inv &* n0 &+ 1, 0)
    }

    func testVoiceCommandParserThaiAndEnglish() {
        XCTAssertEqual(
            VoiceCommandParser.parse("ดูทีวี"),
            .shell(cmd: VoiceCommandParser.cmdTV, displayLabel: "เปิด TV")
        )
        XCTAssertEqual(
            VoiceCommandParser.parse("เพิ่มเสียง"),
            .key(keyCode: VoiceCommandParser.KeyCode.volumeUp, repeatCount: 2, displayLabel: "เพิ่มเสียง")
        )
        if case .shell(let cmd, let label) = VoiceCommandParser.parse("ค้นหา เพลงชิลล์") {
            XCTAssertTrue(cmd.contains("search_query="))
            XCTAssertTrue(label.contains("เพลงชิลล์"))
        } else {
            XCTFail("Expected YouTube search command")
        }
        XCTAssertNil(VoiceCommandParser.buildAsciiInputCommand("สวัสดี"))
        XCTAssertEqual(VoiceCommandParser.buildAsciiInputCommand("hello world"), "input text \"hello%sworld\"")
        XCTAssertEqual(
            VoiceCommandParser.parse("ล้างแรม"),
            .shell(cmd: VoiceCommandParser.cmdClearRam, displayLabel: "ล้าง RAM ทีวี")
        )
        XCTAssertEqual(
            VoiceCommandParser.parse("เปิดยูทูบใหม่"),
            .shell(cmd: VoiceCommandParser.cmdRestartYouTube, displayLabel: "รีสตาร์ท YouTube")
        )
    }
}
