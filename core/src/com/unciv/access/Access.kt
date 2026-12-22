package com.unciv.access

import com.unciv.utils.Concurrency
import com.unciv.utils.Log
import com.unciv.utils.PlatformAccessibility
import com.unciv.utils.PlatformSpecific
import com.unciv.utils.launchOnGLThread

/**
 *  Screen reader support: makes Unciv playable without seeing the screen.
 *
 *  - What a control means is set by the code building it, see [ActorSemantics][com.unciv.ui.components.input.ActorSemantics].
 *  - [AccessUi] collects the controls on screen as [AccessNode]s, and [AccessController] moves between them.
 *  - Each platform passes that on to its screen reader by implementing [PlatformAccessibility].
 */
object Access {
    private const val checkInterval = 2000L
    /** The same announcement again within this time is a double trigger. Moving the focus always speaks. */
    private const val repeatInterval = 500L

    /**
     *  Whether accessibility is on: only while a screen reader is running, or when forced by setting the
     *  environment variable `UNCIV_ACCESS` (to use the Windows voice without a screen reader).
     *  While off, the game is unchanged: no speech, and Tab or Enter do what they always do.
     */
    var enabled = false
        private set

    private val forced = System.getenv("UNCIV_ACCESS") != null
    private val platform: PlatformAccessibility get() = PlatformSpecific.current.accessibility

    private var lastCheck = 0L
    private var lastText = ""
    private var lastTime = 0L

    /** Screen readers can be started or stopped any time. Cheap enough to be called every frame.
     *  @param onEnabled Called on the GL thread after [enabled] changed to `true` */
    fun checkScreenReader(onEnabled: () -> Unit) {
        val now = System.currentTimeMillis()
        if (now - lastCheck < checkInterval) return
        lastCheck = now
        val platform = platform
        if (platform === PlatformAccessibility.None) return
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
     *  @param interrupt Stop whatever is being said, otherwise wait for it to finish */
    fun say(text: String, interrupt: Boolean = true) {
        val now = System.currentTimeMillis()
        if (text == lastText && now - lastTime < repeatInterval) return
        lastText = text
        lastTime = now
        speak(text) { platform.announce(it, interrupt) }
    }

    /** Tell the screen reader that the player moved to [node]
     *  @param context Is spoken before the node itself */
    fun focus(node: AccessNode, context: String = "") =
        speak(context + node.spokenText) { platform.onFocus(node, it) }

    private inline fun speak(text: String, output: (String) -> Unit) {
        if (!enabled) return
        val spoken = SpokenText.clean(text)
        if (spoken.isEmpty()) return
        Log.debug("Screen reader: %s", spoken)
        safely { output(spoken) }
    }

    /** Run [block], logging any errors: A problem with accessibility must never crash the game. */
    inline fun <T> safely(block: () -> T): T? = try {
        block()
    } catch (ex: Exception) {
        Log.error("Error in screen reader support", ex)
        null
    }
}
