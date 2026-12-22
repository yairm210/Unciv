package com.unciv.utils

import com.unciv.screenreader.ScreenReaderNode

/**
 *  How a platform talks to its screen reader. Reached through [PlatformSpecific.screenReader].
 *
 *  There are two kinds of screen reader API, and this serves both:
 *  - Ones that take text and speak it, like NVDA's controller client or a plain text to speech voice, only need [announce].
 *  - Ones where the app describes its widgets and the screen reader decides what to say, like AT-SPI (Orca) or TalkBack,
 *    override [onFocus] to pass on the role, value and state of the [ScreenReaderNode] instead of a finished sentence.
 *
 *  All methods are called on the GL thread unless noted, and must not block it.
 */
interface PlatformScreenReader {
    /** Whether a screen reader is running right now - this turns screen reader support on or off.
     *  Called every few seconds, **not** on the GL thread. */
    fun isScreenReaderRunning(): Boolean = false

    /** Speak [text], which is already translated.
     *  @param interrupt Stop whatever is being said, otherwise wait for it to finish */
    fun announce(text: String, interrupt: Boolean) {}

    /** The player moved the focus to [node]. [spokenText] is its description as text, possibly with some context. */
    fun onFocus(node: ScreenReaderNode, spokenText: String) = announce(spokenText, true)

    /** For platforms without screen reader support */
    object None : PlatformScreenReader
}
