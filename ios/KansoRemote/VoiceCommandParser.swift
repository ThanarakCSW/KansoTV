import Foundation

/// Maps Thai and English voice phrases into fast key events or shell commands for KansoTV.
enum VoiceCommandParser {

    enum RemoteCommand: Equatable {
        case key(keyCode: Int, repeatCount: Int, displayLabel: String)
        case shell(cmd: String, displayLabel: String)
        case unmatched(rawText: String)
    }

    // Android KeyEvent codes used by RemoteShellBridge / `input keyevent`
    enum KeyCode {
        static let home = 3
        static let back = 4
        static let dpadUp = 19
        static let dpadDown = 20
        static let dpadLeft = 21
        static let dpadRight = 22
        static let dpadCenter = 23
        static let volumeUp = 24
        static let volumeDown = 25
        static let mediaPlayPause = 85
        static let volumeMute = 164
        static let channelUp = 166
        static let channelDown = 167
    }

    static let cmdTV = "am start -n com.android.tv/.TvActivity"
    static let cmdYouTube = "am start -n com.google.android.youtube.tv/com.google.android.apps.youtube.tv.cobalt.activity.ShellActivity"
    static let cmdHome = "am start -n com.kanso.tv/.MainActivity"
    static let cmdSettings = "am start -a android.settings.SETTINGS"
    static let cmdBrowser = "am start -n com.android.chrome/com.google.android.apps.chrome.Main"
    static let cmdClearRam = "am kill-all >/dev/null 2>&1; for p in com.instagram.android com.facebook.lite com.ecloud.eairplay com.ecloud.eshare.server com.ecloud.emedia com.zeasn.deviceportal.asdprovider.hikeen com.zeasn.services.general cn.zeasn.overseas.tv.vstoresubclient.hikeen com.haiersoft.launcherproject2995hk com.google.android.tvlauncher com.google.android.leanbacklauncher com.android.chrome com.android.browser com.android.tv com.google.android.tv com.iqiyi.i18n.tv; do am force-stop \"$p\" >/dev/null 2>&1; done; am kill-all >/dev/null 2>&1"
    static let cmdRestartYouTube = "for p in com.google.android.youtube.tv com.google.android.youtube com.teamsmart.videomanager.tv com.instagram.android com.facebook.lite com.ecloud.eairplay com.ecloud.eshare.server com.ecloud.emedia com.zeasn.deviceportal.asdprovider.hikeen com.zeasn.services.general cn.zeasn.overseas.tv.vstoresubclient.hikeen com.haiersoft.launcherproject2995hk com.android.chrome com.android.tv; do am force-stop \"$p\" >/dev/null 2>&1; done; am kill-all >/dev/null 2>&1; sleep 0.3; am start -n com.google.android.youtube.tv/com.google.android.apps.youtube.tv.cobalt.activity.ShellActivity || am start -a android.intent.action.VIEW -d https://www.youtube.com com.google.android.youtube.tv || am start -n com.teamsmart.videomanager.tv/.MainActivity"

    static func parse(_ rawInput: String) -> RemoteCommand {
        let text = rawInput.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !text.isEmpty else { return .unmatched(rawText: "") }
        let lower = text.lowercased()

        if let query = extractQuery(
            original: text,
            lower: lower,
            prefixes: ["ค้นหาในยูทูบ", "ค้นหายูทูบ", "ค้นหา", "เปิดเพลง", "ดูคลิป", "search youtube", "search"]
        ) {
            return buildYouTubeSearchCommand(query)
        }

        if let query = extractQuery(
            original: text,
            lower: lower,
            prefixes: ["เข้าเว็บ", "เปิดเว็บ", "กูเกิล", "google"]
        ) {
            return buildWebSearchCommand(query)
        }

        if matchesAny(lower, ["รีสตาร์ทยูทูบ", "รีสตาร์ท ยูทูบ", "รีเซ็ตยูทูบ", "เปิดยูทูบใหม่", "restart youtube"]) {
            return .shell(cmd: cmdRestartYouTube, displayLabel: "รีสตาร์ท YouTube")
        }
        if matchesAny(lower, ["ล้างแรม", "เคลียร์แรม", "เคลียร์ ram", "ล้าง ram", "บูสต์ทีวี", "clear ram", "boost tv"]) {
            return .shell(cmd: cmdClearRam, displayLabel: "ล้าง RAM ทีวี")
        }
        if matchesAny(lower, ["ดูทีวี", "เปิดทีวี", "ช่องทีวี", "ทีวี", "watch tv", "live tv", "tv"]) {
            return .shell(cmd: cmdTV, displayLabel: "เปิด TV")
        }
        if matchesAny(lower, ["เปิดยูทูบ", "ยูทูบ", "youtube"]) {
            return .shell(cmd: cmdYouTube, displayLabel: "เปิด YouTube")
        }
        if matchesAny(lower, ["กลับหน้าหลัก", "หน้าหลัก", "หน้าแรก", "โฮม", "home", "kanso"]) {
            return .shell(cmd: cmdHome, displayLabel: "กลับหน้าหลัก KansoTV")
        }
        if matchesAny(lower, ["เปิดตั้งค่า", "ตั้งค่า", "การตั้งค่า", "settings"]) {
            return .shell(cmd: cmdSettings, displayLabel: "เปิดตั้งค่า")
        }
        if matchesAny(lower, ["เปิดเบราว์เซอร์", "เบราว์เซอร์", "โครม", "chrome", "browser"]) {
            return .shell(cmd: cmdBrowser, displayLabel: "เปิด Browser")
        }

        if matchesAny(lower, ["เพิ่มเสียง", "ดังขึ้น", "เร่งเสียง", "volume up"]) {
            return .key(keyCode: KeyCode.volumeUp, repeatCount: 2, displayLabel: "เพิ่มเสียง")
        }
        if matchesAny(lower, ["ลดเสียง", "เบาเสียง", "volume down"]) {
            return .key(keyCode: KeyCode.volumeDown, repeatCount: 2, displayLabel: "ลดเสียง")
        }
        if matchesAny(lower, ["ปิดเสียง", "เปิดเสียง", "เงียบ", "mute"]) {
            return .key(keyCode: KeyCode.volumeMute, repeatCount: 1, displayLabel: "สลับปิดเสียง")
        }
        if matchesAny(lower, ["ย้อนกลับ", "กลับ", "back"]) {
            return .key(keyCode: KeyCode.back, repeatCount: 1, displayLabel: "ย้อนกลับ")
        }
        if matchesAny(lower, ["หยุด", "เล่น", "พัก", "pause", "play"]) {
            return .key(keyCode: KeyCode.mediaPlayPause, repeatCount: 1, displayLabel: "เล่น / หยุด")
        }
        if matchesAny(lower, ["ช่องถัดไป", "เปลี่ยนช่องขึ้น", "channel up"]) {
            return .key(keyCode: KeyCode.channelUp, repeatCount: 1, displayLabel: "ช่องถัดไป")
        }
        if matchesAny(lower, ["ช่องก่อนหน้า", "เปลี่ยนช่องลง", "channel down"]) {
            return .key(keyCode: KeyCode.channelDown, repeatCount: 1, displayLabel: "ช่องก่อนหน้า")
        }
        if matchesAny(lower, ["ขึ้น", "เลื่อนขึ้น", "up"]) {
            return .key(keyCode: KeyCode.dpadUp, repeatCount: 1, displayLabel: "ขึ้น")
        }
        if matchesAny(lower, ["ลง", "เลื่อนลง", "down"]) {
            return .key(keyCode: KeyCode.dpadDown, repeatCount: 1, displayLabel: "ลง")
        }
        if matchesAny(lower, ["ซ้าย", "left"]) {
            return .key(keyCode: KeyCode.dpadLeft, repeatCount: 1, displayLabel: "ซ้าย")
        }
        if matchesAny(lower, ["ขวา", "right"]) {
            return .key(keyCode: KeyCode.dpadRight, repeatCount: 1, displayLabel: "ขวา")
        }
        if matchesAny(lower, ["ตกลง", "เลือก", "โอเค", "ok", "enter"]) {
            return .key(keyCode: KeyCode.dpadCenter, repeatCount: 1, displayLabel: "ตกลง (OK)")
        }

        return .unmatched(rawText: text)
    }

    private static let urlValueAllowed = CharacterSet.alphanumerics.union(CharacterSet(charactersIn: "-._~"))

    static func buildYouTubeSearchCommand(_ query: String) -> RemoteCommand {
        let trimmed = query.trimmingCharacters(in: .whitespacesAndNewlines)
        let encoded = trimmed.addingPercentEncoding(withAllowedCharacters: urlValueAllowed) ?? trimmed
        let cmd = "am start -a android.intent.action.VIEW -d 'https://www.youtube.com/results?search_query=\(encoded)' com.google.android.youtube.tv"
        return .shell(cmd: cmd, displayLabel: "ค้น YouTube: \(trimmed)")
    }

    static func buildWebSearchCommand(_ query: String) -> RemoteCommand {
        let trimmed = query.trimmingCharacters(in: .whitespacesAndNewlines)
        let encoded = trimmed.addingPercentEncoding(withAllowedCharacters: urlValueAllowed) ?? trimmed
        let cmd = "am start -a android.intent.action.VIEW -d 'https://www.google.com/search?q=\(encoded)' com.android.chrome"
        return .shell(cmd: cmd, displayLabel: "ค้น Google: \(trimmed)")
    }

    static func buildAsciiInputCommand(_ text: String) -> String? {
        let asciiScalars = text.unicodeScalars.filter { $0.value >= 32 && $0.value <= 126 }
        let ascii = String(String.UnicodeScalarView(asciiScalars)).trimmingCharacters(in: .whitespacesAndNewlines)
        guard !ascii.isEmpty else { return nil }
        let escaped = ascii
            .replacingOccurrences(of: "\\", with: "\\\\")
            .replacingOccurrences(of: "\"", with: "\\\"")
            .replacingOccurrences(of: "'", with: "\\'")
            .replacingOccurrences(of: " ", with: "%s")
            .replacingOccurrences(of: "&", with: "\\&")
            .replacingOccurrences(of: ";", with: "\\;")
            .replacingOccurrences(of: "(", with: "\\(")
            .replacingOccurrences(of: ")", with: "\\)")
        return "input text \"\(escaped)\""
    }

    static func parseHostPort(_ raw: String) -> (host: String, port: Int)? {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return nil }
        let parts = trimmed.split(separator: ":", maxSplits: 1).map(String.init)
        let host = parts[0].trimmingCharacters(in: .whitespacesAndNewlines)
        guard !host.isEmpty else { return nil }
        let port = parts.count >= 2 ? (Int(parts[1].trimmingCharacters(in: .whitespacesAndNewlines)) ?? 5555) : 5555
        guard (1...65535).contains(port) else { return nil }
        return (host, port)
    }

    private static func extractQuery(original: String, lower: String, prefixes: [String]) -> String? {
        for prefix in prefixes {
            if lower.hasPrefix(prefix) {
                let rest = String(original.dropFirst(prefix.count)).trimmingCharacters(in: .whitespacesAndNewlines)
                if !rest.isEmpty { return rest }
            }
        }
        return nil
    }

    private static func matchesAny(_ lower: String, _ keywords: [String]) -> Bool {
        keywords.contains { lower == $0 || lower.contains($0) }
    }
}
