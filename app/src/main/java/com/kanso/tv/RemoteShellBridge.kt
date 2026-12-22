package com.kanso.tv

import android.hardware.input.InputManager
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyCharacterMap
import android.view.KeyEvent
import java.io.BufferedReader
import java.io.InputStreamReader
import java.lang.reflect.Method
import java.util.concurrent.Executors

/**
 * Ephemeral shell-uid bridge invoked on demand over ADB by KansoRemote (`app_process`).
 * Runs zero background services when disconnected and exits immediately when stdin closes.
 */
object RemoteShellBridge {

    @JvmStatic
    fun main(args: Array<String>) {
        if (Looper.getMainLooper() == null) {
            @Suppress("DEPRECATION")
            Looper.prepareMainLooper()
        }

        val injector = createInjector()
        val shellExecutor = Executors.newSingleThreadExecutor { r ->
            Thread(r, "KansoBridgeShell").apply { isDaemon = true }
        }

        println("READY")
        System.out.flush()

        val reader = BufferedReader(InputStreamReader(System.`in`))
        while (true) {
            val line = reader.readLine() ?: break
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue

            when {
                trimmed.startsWith("k ") -> {
                    val keyCode = trimmed.substring(2).trim().toIntOrNull()
                    if (keyCode != null) {
                        injectKey(injector, keyCode)
                    }
                }
                trimmed.startsWith("s ") -> {
                    val cmd = trimmed.substring(2).trim()
                    if (cmd.isNotEmpty()) {
                        shellExecutor.execute {
                            try {
                                ProcessBuilder("sh", "-c", cmd)
                                    .redirectErrorStream(true)
                                    .start()
                                    .waitFor()
                            } catch (_: Throwable) {
                            }
                        }
                    }
                }
                trimmed == "ping" -> {
                    println("PONG")
                    System.out.flush()
                }
                trimmed == "quit" -> break
            }
        }
        shellExecutor.shutdownNow()
    }

    private data class Injector(val instance: Any, val injectMethod: Method)

    private fun createInjector(): Injector? {
        return try {
            val imClass = Class.forName("android.hardware.input.InputManager")
            val getInstance = imClass.getMethod("getInstance")
            val im = getInstance.invoke(null) ?: return null
            val inject = imClass.getMethod(
                "injectInputEvent",
                InputEvent::class.java,
                Int::class.javaPrimitiveType
            )
            Injector(im, inject)
        } catch (_: Throwable) {
            null
        }
    }

    private fun injectKey(injector: Injector?, keyCode: Int) {
        if (injector == null) return
        try {
            val now = SystemClock.uptimeMillis()
            val down = KeyEvent(
                now, now, KeyEvent.ACTION_DOWN, keyCode, 0, 0,
                KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD
            )
            val up = KeyEvent(
                now, now, KeyEvent.ACTION_UP, keyCode, 0, 0,
                KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD
            )
            // 0 = INJECT_INPUT_EVENT_MODE_ASYNC for non-blocking instant response
            injector.injectMethod.invoke(injector.instance, down, 0)
            injector.injectMethod.invoke(injector.instance, up, 0)
        } catch (_: Throwable) {
        }
    }
}
