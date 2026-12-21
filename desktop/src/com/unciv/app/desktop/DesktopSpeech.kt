package com.unciv.app.desktop

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Platform
import com.sun.jna.WString
import com.sun.jna.platform.win32.COM.util.Factory
import com.sun.jna.platform.win32.COM.util.IDispatch
import com.sun.jna.platform.win32.COM.util.IUnknown
import com.sun.jna.platform.win32.COM.util.annotation.ComMethod
import com.sun.jna.platform.win32.COM.util.annotation.ComObject
import com.unciv.access.SpeechOutput
import com.unciv.utils.Log
import java.io.File
import java.util.concurrent.Executors

/**
 * Screen reader speech on Windows.
 *
 * Talks to NVDA directly through its controller client DLL when NVDA is running,
 * and falls back to the built-in Windows voice (SAPI) otherwise.
 * On other systems it only prints, for now.
 */
class DesktopSpeech : SpeechOutput {

    @Suppress("FunctionName")
    interface NvdaController : Library {
        fun nvdaController_testIfRunning(): Int
        fun nvdaController_speakText(text: WString): Int
        fun nvdaController_cancelSpeech(): Int
    }

    @ComObject(progId = "SAPI.SpVoice")
    interface SpVoice : IUnknown, IDispatch {
        @ComMethod(name = "Speak")
        fun speak(text: String, flags: Int): Int
    }

    private val nvda: NvdaController? = if (Platform.isWindows()) loadNvda() else null

    // SAPI is COM, which wants all calls on one thread.
    private val sapiThread = Executors.newSingleThreadExecutor { Thread(it, "Screen reader voice").apply { isDaemon = true } }
    private var sapiFactory: Factory? = null
    private var sapi: SpVoice? = null

    private fun loadNvda(): NvdaController? {
        val dll = "nvdaControllerClient64"
        // Packed in the jar (see desktop/screen_reader), where JNA finds it; when run from the
        // source tree, the working directory is android/assets.
        val dev = File("../../desktop/screen_reader/win32-x86-64/$dll.dll")
        return try {
            Native.load(if (dev.exists()) dev.absolutePath else dll, NvdaController::class.java)
        } catch (e: Throwable) {
            Log.debug("NVDA controller client not found (%s)", e.message)
            null
        }
    }

    override fun isScreenReaderRunning() = nvdaRunning()

    private fun nvdaRunning(): Boolean = try {
        nvda?.nvdaController_testIfRunning() == 0
    } catch (_: Throwable) {
        false
    }

    override val name: String
        get() = if (nvdaRunning()) "NVDA" else if (Platform.isWindows()) "Windows voice" else "console"

    override fun speak(text: String, interrupt: Boolean) {
        if (System.getenv("UNCIV_ACCESS_LOG") != null) println("[ACCESS] " + (if (interrupt) "! " else "  ") + text)
        if (nvdaRunning()) {
            if (interrupt) nvda!!.nvdaController_cancelSpeech()
            nvda!!.nvdaController_speakText(WString(text))
            return
        }
        if (!Platform.isWindows()) return
        sapiThread.execute {
            try {
                if (sapi == null) {
                    sapiFactory = Factory()
                    sapi = sapiFactory!!.createObject(SpVoice::class.java)
                }
                // 1 = speak asynchronously, 2 = purge what's queued first
                sapi!!.speak(text, if (interrupt) 3 else 1)
            } catch (e: Throwable) {
                Log.error("Windows voice failed", e)
            }
        }
    }

    override fun silence() {
        if (nvdaRunning()) nvda!!.nvdaController_cancelSpeech()
        else sapiThread.execute { try { sapi?.speak("", 3) } catch (_: Throwable) {} }
    }
}
