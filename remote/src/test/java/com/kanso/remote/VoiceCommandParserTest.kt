package com.kanso.remote

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceCommandParserTest {

    @Test
    fun parse_thaiAndEnglishAppCommands() {
        val tv = VoiceCommandParser.parse("ดูทีวี")
        assertTrue(tv is VoiceCommandParser.RemoteCommand.Shell)
        assertEquals("am start -n com.android.tv/.TvActivity", (tv as VoiceCommandParser.RemoteCommand.Shell).cmd)

        val yt = VoiceCommandParser.parse("เปิดยูทูบ")
        assertTrue(yt is VoiceCommandParser.RemoteCommand.Shell)
        assertTrue((yt as VoiceCommandParser.RemoteCommand.Shell).cmd.contains("youtube.tv"))

        val home = VoiceCommandParser.parse("กลับหน้าหลัก")
        assertEquals("am start -n com.kanso.tv/.MainActivity", (home as VoiceCommandParser.RemoteCommand.Shell).cmd)

        val vol = VoiceCommandParser.parse("เพิ่มเสียง") as VoiceCommandParser.RemoteCommand.Key
        assertEquals(KeyEvent.KEYCODE_VOLUME_UP, vol.keyCode)
        assertEquals(2, vol.repeat)

        val clearRam = VoiceCommandParser.parse("ล้างแรม") as VoiceCommandParser.RemoteCommand.Shell
        assertEquals(VoiceCommandParser.CMD_CLEAR_RAM, clearRam.cmd)
        assertTrue(clearRam.cmd.contains("am kill-all"))

        val restartYt = VoiceCommandParser.parse("เปิดยูทูบใหม่") as VoiceCommandParser.RemoteCommand.Shell
        assertEquals(VoiceCommandParser.CMD_RESTART_YOUTUBE, restartYt.cmd)
        assertTrue(restartYt.cmd.contains("am force-stop com.google.android.youtube.tv"))
    }

    @Test
    fun parse_voiceSearchExtractsQuery() {
        val cmd = VoiceCommandParser.parse("ค้นหา เพลงชิลล์") as VoiceCommandParser.RemoteCommand.Shell
        assertTrue(cmd.cmd.contains("https://www.youtube.com/results?search_query="))
        assertTrue(cmd.displayLabel.contains("เพลงชิลล์"))
    }

    @Test
    fun buildAsciiInputCommand_handlesSpacesAndNonAscii() {
        assertNull(VoiceCommandParser.buildAsciiInputCommand("สวัสดี"))
        assertEquals("input text \"hello%sworld\"", VoiceCommandParser.buildAsciiInputCommand("hello world"))
    }

    @Test
    fun parseHostPort_defaultsTo5555() {
        assertEquals("192.168.0.104" to 5555, VoiceCommandParser.parseHostPort("192.168.0.104"))
        assertEquals("192.168.0.104" to 5556, VoiceCommandParser.parseHostPort("192.168.0.104:5556"))
        assertNull(VoiceCommandParser.parseHostPort(""))
    }
}
