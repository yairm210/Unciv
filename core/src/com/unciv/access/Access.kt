package com.unciv.access

import com.unciv.utils.Log

/**
 * Screen reader support: makes Unciv playable without seeing the screen.
 *
 * The core (this package) decides *what* to say and *what* can be focused.
 * Each platform supplies a [SpeechOutput]: NVDA / Windows voice on desktop, TalkBack on Android.
 */
object Access {

    /** Set by the platform launcher before the game starts. */
    var output: SpeechOutput = SpeechOutput.None

    /**
     * Whether accessibility is on: only while a screen reader is running (NVDA, TalkBack), or when
     * turned on by hand (UNCIV_ACCESS=1). Off, the game is unchanged: no speech, and Tab or the
     * arrow keys do what they always do.
     */
    var enabled = false
        private set

    /** Turned on by hand, even with no screen reader running (for Windows' own voice, or tests). */
    private val forced = System.getenv("UNCIV_ACCESS") != null

    /** Checks whether a screen reader is running; called every few seconds, as one can start or stop any time. */
    fun updateEnabled() {
        val now = forced || safely { output.isScreenReaderRunning() } == true
        if (now == enabled) return
        enabled = now
        if (now) say("Screen reader support on. " + hint("Press Tab.", ""))
    }

    /** True on touch screens (Android), where keyboard hints make no sense. */
    var touch = false

    /** The keyboard [keys] hint on a computer, the [touch] one on a phone. */
    fun hint(keys: String, touch: String) = if (this.touch) touch else keys

    private var lastText = ""
    private var lastTime = 0L

    /** Speak [text]. [interrupt] cuts off whatever is being said (use it for focus changes). */
    fun say(text: String?, interrupt: Boolean = true) {
        if (!enabled || text.isNullOrBlank()) return
        val clean = clean(text)
        val now = System.currentTimeMillis()
        // The same message twice in a row within half a second is almost always a double trigger.
        if (clean == lastText && now - lastTime < 500) return
        lastText = clean
        lastTime = now
        safely { output.speak(clean, interrupt) }
    }

    /** Text as it should be spoken: icon characters removed, symbols turned into words. */
    fun clean(text: String): String {
        // Unciv puts icons in text as private-use characters; a screen reader would read them as junk.
        var clean = text.replace(Regex("\\p{Co}"), "")
        clean = clean.replace("(☠)", ", uses up the unit")
        // The top bar's turn counter "⏳ 0 | 4,000 BC" (counted from 0) becomes "Turn 1, 4,000 BC".
        clean = Regex("⏳[\\s\\p{Z}]*(\\d+)[\\s\\p{Z}]*\\|").replace(clean) { "Turn ${it.groupValues[1].toInt() + 1}," }
        // "(⏳10)" is "in 10 turns".
        clean = Regex("⏳[\\s\\p{Z}]*(\\d+)").replace(clean) { "${it.groupValues[1]} turns" }
        clean = clean.replace("•", ", ").replace("±0", "0").replace("±", "plus or minus ")
        for ((symbol, word) in symbolWords) clean = clean.replace(symbol.toString(), " $word ")
        // Unciv pads with special spaces (thin, em...), which plain \\s doesn't catch.
        clean = clean.replace(Regex("[\\s\\p{Z}]+"), " ").replace("( ", "(").replace(" )", ")")
            .replace(" ,", ",").replace(" .", ".").replace(":,", ":").replace(Regex("\\.( ?\\.)+"), ".").replace(Regex("([!?])\\."), "$1").trim()
        // An icon named like the word next to it ("gold Gold"): say it once.
        clean = Regex("(?i)\\b(\\w+) (\\1)\\b").replace(clean, "$2")
        clean = Regex("\\b1 turns\\b").replace(clean, "1 turn")
        // "Gold per turn (5) 25 turns": the amount lasts that long.
        return Regex("\\) (\\d+) turns").replace(clean, ") for $1 turns")
    }

    /** Unciv's text symbols (see Fonts) spoken as words: "11⏳" becomes "11 turns". */
    private val symbolWords = mapOf(
        '⏳' to "turns", '†' to "strength", '‡' to "ranged strength", '➡' to "movement", '…' to "range",
        '♡' to "health", '⚙' to "production", '¤' to "gold", '⁂' to "food", '⍾' to "science",
        '♪' to "culture", '⌣' to "happiness", '☮' to "faith", '☠' to "death", '∞' to "never",
        '↑' to "", '↓' to "", '→' to "then", '◉' to "", '✯' to "", '⌚' to "",
    )

    /** Queue [text] after whatever is being said. */
    fun queue(text: String?) = say(text, interrupt = false)

    /** Run [block]; an accessibility failure must never crash the game, so errors are only logged. */
    inline fun <T> safely(block: () -> T): T? = try {
        block()
    } catch (e: Throwable) {
        Log.error("Screen reader support error", e)
        null
    }
}

/** Where speech goes. Implemented per platform. */
interface SpeechOutput {
    fun speak(text: String, interrupt: Boolean)

    /** Stop speaking right away. */
    fun silence() {}

    /** Whether a screen reader is running right now, which turns accessibility on. */
    fun isScreenReaderRunning(): Boolean = false

    /** Name of the screen reader or voice in use, for the welcome message. */
    val name: String get() = "speech"

    object None : SpeechOutput {
        override fun speak(text: String, interrupt: Boolean) {}
        override val name = "no speech"
    }
}
