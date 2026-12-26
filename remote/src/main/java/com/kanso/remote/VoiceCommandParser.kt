package com.kanso.remote

import android.view.KeyEvent
import java.net.URLEncoder

/**
 * Maps Thai and English voice phrases into fast key events or shell commands for KansoTV.
 */
internal object VoiceCommandParser {

    sealed class RemoteCommand(val label: String) {
        data class Key(val keyCode: Int, val repeat: Int = 1, val displayLabel: String) : RemoteCommand(displayLabel)
        data class Shell(val cmd: String, val displayLabel: String) : RemoteCommand(displayLabel)
        data class Unmatched(val rawText: String) : RemoteCommand(rawText)
    }

    const val CMD_TV = "am start -n com.android.tv/.TvActivity"
    const val CMD_YOUTUBE = "am start -n com.google.android.youtube.tv/com.google.android.apps.youtube.tv.cobalt.activity.ShellActivity"
    const val CMD_HOME = "am start -n com.kanso.tv/.MainActivity"
    const val CMD_SETTINGS = "am start -a android.settings.SETTINGS"
    const val CMD_BROWSER = "am start -n com.android.chrome/com.google.android.apps.chrome.Main"
    const val CMD_CLEAR_RAM = "am kill-all >/dev/null 2>&1; for p in com.instagram.android com.facebook.lite com.ecloud.eairplay com.ecloud.eshare.server com.ecloud.emedia com.zeasn.deviceportal.asdprovider.hikeen com.zeasn.services.general cn.zeasn.overseas.tv.vstoresubclient.hikeen com.haiersoft.launcherproject2995hk com.google.android.tvlauncher com.google.android.leanbacklauncher com.android.chrome com.android.browser com.android.tv com.google.android.tv com.iqiyi.i18n.tv; do am force-stop \"\$p\" >/dev/null 2>&1; done; am kill-all >/dev/null 2>&1"
    const val CMD_RESTART_YOUTUBE = "for p in com.google.android.youtube.tv com.google.android.youtube com.teamsmart.videomanager.tv com.instagram.android com.facebook.lite com.ecloud.eairplay com.ecloud.eshare.server com.ecloud.emedia com.zeasn.deviceportal.asdprovider.hikeen com.zeasn.services.general cn.zeasn.overseas.tv.vstoresubclient.hikeen com.haiersoft.launcherproject2995hk com.android.chrome com.android.tv; do am force-stop \"\$p\" >/dev/null 2>&1; done; am kill-all >/dev/null 2>&1; sleep 0.3; am start -n com.google.android.youtube.tv/com.google.android.apps.youtube.tv.cobalt.activity.ShellActivity || am start -a android.intent.action.VIEW -d https://www.youtube.com com.google.android.youtube.tv || am start -n com.teamsmart.videomanager.tv/.MainActivity"

    fun parse(rawInput: String): RemoteCommand {
        val text = rawInput.trim()
        if (text.isEmpty()) return RemoteCommand.Unmatched("")
        val lower = text.lowercase()

        extractQueryAfterPrefix(
            text, lower,
            listOf("ค้นหาในยูทูบ", "ค้นหายูทูบ", "ค้นหา", "เปิดเพลง", "ดูคลิป", "search youtube", "search")
        )?.let { query ->
            return buildYouTubeSearchCommand(query)
        }

        extractQueryAfterPrefix(
            text, lower,
            listOf("เข้าเว็บ", "เปิดเว็บ", "กูเกิล", "google")
        )?.let { query ->
            return buildWebSearchCommand(query)
        }

        if (matchesAny(lower, listOf("รีสตาร์ทยูทูบ", "รีสตาร์ท ยูทูบ", "รีเซ็ตยูทูบ", "เปิดยูทูบใหม่", "restart youtube"))) {
            return RemoteCommand.Shell(CMD_RESTART_YOUTUBE, "รีสตาร์ท YouTube")
        }
        if (matchesAny(lower, listOf("ล้างแรม", "เคลียร์แรม", "เคลียร์ ram", "ล้าง ram", "บูสต์ทีวี", "clear ram", "boost tv"))) {
            return RemoteCommand.Shell(CMD_CLEAR_RAM, "ล้าง RAM ทีวี")
        }
        if (matchesAny(lower, listOf("ดูทีวี", "เปิดทีวี", "ช่องทีวี", "ทีวี", "watch tv", "live tv", "tv"))) {
            return RemoteCommand.Shell(CMD_TV, "เปิด TV")
        }
        if (matchesAny(lower, listOf("เปิดยูทูบ", "ยูทูบ", "youtube"))) {
            return RemoteCommand.Shell(CMD_YOUTUBE, "เปิด YouTube")
        }
        if (matchesAny(lower, listOf("กลับหน้าหลัก", "หน้าหลัก", "หน้าแรก", "โฮม", "home", "kanso"))) {
            return RemoteCommand.Shell(CMD_HOME, "กลับหน้าหลัก KansoTV")
        }
        if (matchesAny(lower, listOf("เปิดตั้งค่า", "ตั้งค่า", "การตั้งค่า", "settings"))) {
            return RemoteCommand.Shell(CMD_SETTINGS, "เปิดตั้งค่า")
        }
        if (matchesAny(lower, listOf("เปิดเบราว์เซอร์", "เบราว์เซอร์", "โครม", "chrome", "browser"))) {
            return RemoteCommand.Shell(CMD_BROWSER, "เปิด Browser")
        }

        if (matchesAny(lower, listOf("เพิ่มเสียง", "ดังขึ้น", "เร่งเสียง", "volume up"))) {
            return RemoteCommand.Key(KeyEvent.KEYCODE_VOLUME_UP, 2, "เพิ่มเสียง")
        }
        if (matchesAny(lower, listOf("ลดเสียง", "เบาเสียง", "volume down"))) {
            return RemoteCommand.Key(KeyEvent.KEYCODE_VOLUME_DOWN, 2, "ลดเสียง")
        }
        if (matchesAny(lower, listOf("ปิดเสียง", "เปิดเสียง", "เงียบ", "mute"))) {
            return RemoteCommand.Key(KeyEvent.KEYCODE_VOLUME_MUTE, 1, "สลับปิดเสียง")
        }
        if (matchesAny(lower, listOf("ย้อนกลับ", "กลับ", "back"))) {
            return RemoteCommand.Key(KeyEvent.KEYCODE_BACK, 1, "ย้อนกลับ")
        }
        if (matchesAny(lower, listOf("หยุด", "เล่น", "พัก", "pause", "play"))) {
            return RemoteCommand.Key(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, 1, "เล่น / หยุด")
        }
        if (matchesAny(lower, listOf("ช่องถัดไป", "เปลี่ยนช่องขึ้น", "channel up"))) {
            return RemoteCommand.Key(KeyEvent.KEYCODE_CHANNEL_UP, 1, "ช่องถัดไป")
        }
        if (matchesAny(lower, listOf("ช่องก่อนหน้า", "เปลี่ยนช่องลง", "channel down"))) {
            return RemoteCommand.Key(KeyEvent.KEYCODE_CHANNEL_DOWN, 1, "ช่องก่อนหน้า")
        }
        if (matchesAny(lower, listOf("ขึ้น", "เลื่อนขึ้น", "up"))) {
            return RemoteCommand.Key(KeyEvent.KEYCODE_DPAD_UP, 1, "ขึ้น")
        }
        if (matchesAny(lower, listOf("ลง", "เลื่อนลง", "down"))) {
            return RemoteCommand.Key(KeyEvent.KEYCODE_DPAD_DOWN, 1, "ลง")
        }
        if (matchesAny(lower, listOf("ซ้าย", "left"))) {
            return RemoteCommand.Key(KeyEvent.KEYCODE_DPAD_LEFT, 1, "ซ้าย")
        }
        if (matchesAny(lower, listOf("ขวา", "right"))) {
            return RemoteCommand.Key(KeyEvent.KEYCODE_DPAD_RIGHT, 1, "ขวา")
        }
        if (matchesAny(lower, listOf("ตกลง", "เลือก", "โอเค", "ok", "enter"))) {
            return RemoteCommand.Key(KeyEvent.KEYCODE_DPAD_CENTER, 1, "ตกลง (OK)")
        }

        return RemoteCommand.Unmatched(text)
    }

    fun buildYouTubeSearchCommand(query: String): RemoteCommand.Shell {
        val encoded = URLEncoder.encode(query.trim(), "UTF-8")
        val cmd = "am start -a android.intent.action.VIEW -d 'https://www.youtube.com/results?search_query=$encoded' com.google.android.youtube.tv"
        return RemoteCommand.Shell(cmd, "ค้น YouTube: ${query.trim()}")
    }

    fun buildWebSearchCommand(query: String): RemoteCommand.Shell {
        val encoded = URLEncoder.encode(query.trim(), "UTF-8")
        val cmd = "am start -a android.intent.action.VIEW -d 'https://www.google.com/search?q=$encoded' com.android.chrome"
        return RemoteCommand.Shell(cmd, "ค้น Google: ${query.trim()}")
    }

    fun buildAsciiInputCommand(text: String): String? {
        val ascii = text.filter { it.code in 32..126 }.trim()
        if (ascii.isEmpty()) return null
        val escaped = ascii
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("'", "\\'")
            .replace(" ", "%s")
            .replace("&", "\\&")
            .replace(";", "\\;")
            .replace("(", "\\(")
            .replace(")", "\\)")
        return "input text \"$escaped\""
    }

    fun parseHostPort(raw: String): Pair<String, Int>? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        val parts = trimmed.split(':')
        val host = parts[0].trim()
        if (host.isEmpty()) return null
        val port = if (parts.size >= 2) parts[1].trim().toIntOrNull() ?: 5555 else 5555
        if (port !in 1..65535) return null
        return host to port
    }

    private fun extractQueryAfterPrefix(
        original: String,
        lower: String,
        prefixes: List<String>
    ): String? {
        for (prefix in prefixes) {
            if (lower.startsWith(prefix)) {
                val rest = original.substring(prefix.length).trim()
                if (rest.isNotEmpty()) return rest
            }
        }
        return null
    }

    private fun matchesAny(lower: String, keywords: List<String>): Boolean =
        keywords.any { lower == it || lower.contains(it) }
}
