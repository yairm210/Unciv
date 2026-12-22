package com.unciv.app.desktop

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.WString
import com.sun.jna.platform.win32.COM.util.Factory
import com.sun.jna.platform.win32.COM.util.IDispatch
import com.sun.jna.platform.win32.COM.util.IUnknown
import com.sun.jna.platform.win32.COM.util.annotation.ComMethod
import com.sun.jna.platform.win32.COM.util.annotation.ComObject
import com.unciv.utils.Concurrency
import com.unciv.utils.Log
import com.unciv.utils.PlatformAccessibility
import kotlinx.coroutines.channels.Channel
import java.io.File

/**
 *  Speaks through the NVDA screen reader while it's running, using its official
 *  [controller client](https://github.com/nvaccess/nvda/tree/master/extras/controllerClient),
 *  and through the voice built into Windows (SAPI) otherwise.
 */
internal class WindowsAccessibility : PlatformAccessibility {
    @Suppress("FunctionName") // Names are given by the library
    private interface NvdaController : Library {
        fun nvdaController_testIfRunning(): Int
        fun nvdaController_speakText(text: WString): Int
        fun nvdaController_cancelSpeech(): Int
    }

    /** Can't be private, as JNA calls it through reflection */
    @ComObject(progId = "SAPI.SpVoice")
    interface SpVoice : IUnknown, IDispatch {
        @ComMethod(name = "Speak")
        fun speak(text: String, flags: Int): Int
    }

    private companion object {
        const val nvdaLibrary = "nvdaControllerClient64"
        // SpeechVoiceSpeakFlags
        const val speakAsync = 1
        const val purgeBeforeSpeak = 2
    }

    private class Announcement(val text: String, val interrupt: Boolean)

    /** Both voices are other processes, so talking to them must neither block the GL thread nor get out of order */
    private val announcements = Channel<Announcement>(Channel.UNLIMITED)
    private var isStarted = false

    private val nvda: NvdaController? by lazy(::loadNvda)
    /** All calls are marshalled to a thread owned by [Factory], as COM requires */
    private val windowsVoice: SpVoice by lazy { Factory().createObject(SpVoice::class.java) }

    override fun isScreenReaderRunning() = nvda?.nvdaController_testIfRunning() == 0

    override fun announce(text: String, interrupt: Boolean) {
        announcements.trySend(Announcement(text, interrupt))
        if (isStarted) return
        isStarted = true
        Concurrency.run("Screen reader speech") {
            for (announcement in announcements) speak(announcement)
        }
    }

    private fun speak(announcement: Announcement) {
        val nvda = nvda
        try {
            if (nvda != null && isScreenReaderRunning()) {
                if (announcement.interrupt) nvda.nvdaController_cancelSpeech()
                nvda.nvdaController_speakText(WString(announcement.text))
            } else
                windowsVoice.speak(announcement.text, if (announcement.interrupt) speakAsync or purgeBeforeSpeak else speakAsync)
        } catch (ex: Exception) {
            Log.error("Speech failed", ex)
        }
    }

    private fun loadNvda(): NvdaController? {
        // Packed in the jar like the Discord libraries. When running from source, the working directory is android/assets.
        val sourceFile = File("../../desktop/screen_reader/win32-x86-64/$nvdaLibrary.dll")
        val path = if (sourceFile.exists()) sourceFile.absolutePath else nvdaLibrary
        return try {
            Native.load(path, NvdaController::class.java)
        } catch (ex: UnsatisfiedLinkError) {
            Log.debug("NVDA controller client not available: %s", ex.message)
            null
        }
    }
}
