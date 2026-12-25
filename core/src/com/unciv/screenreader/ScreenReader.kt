package com.unciv.screenreader

import com.unciv.utils.Concurrency
import com.unciv.utils.Log
import com.unciv.utils.PlatformScreenReader
import com.unciv.utils.PlatformSpecific
import com.unciv.utils.launchOnGLThread

/**
 *  Screen reader support: makes Unciv playable without seeing the screen.
 *
 *  - What a control means is set by the code building it, see [ActorSemantics][com.unciv.ui.components.input.ActorSemantics].
 *  - [ScreenReaderUi] collects the controls on screen as [ScreenReaderNode]s, and [ScreenReaderController] moves between them.
 *  - Each platform passes that on to its screen reader by implementing [PlatformScreenReader].
 */
object ScreenReader {
    private const val checkInterval = 2000L
    /** The same announcement again within this time is a double trigger. Moving the focus always speaks. */
    private const val repeatInterval = 500L

    /**
     *  Whether screen reader support is on: only while a screen reader is running, or when forced by setting the
     *  environment variable `UNCIV_SCREEN_READER` (to use the Windows voice without a screen reader).
     *  While off, the game is unchanged: no speech, and Tab or Enter do what they always do.
     */
    var enabled = false
        private set

    private val forced = System.getenv("UNCIV_SCREEN_READER") != null
    private fun getPlatform(): PlatformScreenReader = PlatformSpecific.current.screenReader

    private var lastCheckMillis = 0L
    private var lastText = ""
    private var lastSpokenMillis = 0L

    /** Screen readers can be started or stopped any time. Cheap enough to be called every frame.
     *  @param onEnabled Called on the GL thread after [enabled] changed to `true` */
    fun checkScreenReader(onEnabled: () -> Unit) {
        val now = System.currentTimeMillis()
        if (now - lastCheckMillis < checkInterval) return
        lastCheckMillis = now
        val platform = getPlatform()
        if (platform === PlatformScreenReader.None) return
        Concurrency.run("Screen reader check") {
            val running = forced || platform.isScreenReaderRunning()
            if (running == enabled) return@run
            launchOnGLThread {
                if (running == enabled) return@launchOnGLThread
                enabled = running
                if (running) onEnabled()
            }
        }
    }

    /** Speak [text], which must already be translated.
     *  @param interrupt Stop whatever is being said, otherwise wait for it to finish
     *  @param mayRepeat Speak even if it is the same as what was just said */
    fun say(text: String, interrupt: Boolean = true, mayRepeat: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!mayRepeat && text == lastText && now - lastSpokenMillis < repeatInterval) return
        lastText = text
        lastSpokenMillis = now
        cleanAndSend(text) { getPlatform().say(it, interrupt) }
    }

    /** @param context Is spoken before the node itself */
    fun focus(node: ScreenReaderNode, context: String = "") =
        cleanAndSend(context + node.spokenText) { getPlatform().onFocus(node, it) }

    private inline fun cleanAndSend(text: String, send: (String) -> Unit) {
        if (!enabled) return
        val spoken = SpokenText.clean(text)
        if (spoken.isEmpty()) return
        Log.debug("Screen reader: %s", spoken)
        send(spoken)
    }
}
