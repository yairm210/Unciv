package com.unciv.screenreader

import com.unciv.models.translations.tr
import com.unciv.ui.components.fonts.DiacriticSupport
import com.unciv.ui.components.fonts.Fonts

/**
 *  Turns text made for the eye into text made for the ear: Unciv's symbols become words, in the player's language,
 *  and markup and ruleset icons are removed.
 *
 *  Works on already translated text, so there must be no rules here that depend on the wording in some language.
 */
object SpokenText {
    /** Ruleset object icons are characters from the private use area */
    private val rulesetIcons = Regex("\\p{Co}")
    /** Gdx color markup like `[#004085bf]` or `[RED]`, and the closing `[]` */
    private val colorMarkup = Regex("\\[(#[0-9a-fA-F]{6,8}|[A-Z_]+)?]")
    /** Any whitespace, including the narrow ones Unciv uses for padding */
    private const val space = "[\\s\\p{Z}]*"
    private val turnsAfterSymbol = Regex("${Fonts.turn}$space(\\p{Nd}+)")
    private val turnsBeforeSymbol = Regex("(\\p{Nd}+)$space${Fonts.turn}")
    private val whitespace = Regex("[\\s\\p{Z}]+")
    private val spaceBeforePunctuation = Regex(" ([,.)])")
    private val repeatedPunctuation = Regex("([,.:;!?])(?: ?[,.])+")

    /** Translation keys of the symbols from [Fonts] that stand for a word */
    private val symbolNames = mapOf(
        Fonts.turn to "turns",
        Fonts.strength to "Strength",
        Fonts.rangedStrength to "Ranged strength",
        Fonts.movement to "Movement",
        Fonts.range to "Range",
        Fonts.health to "Health",
        Fonts.production to "Production",
        Fonts.gold to "Gold",
        Fonts.food to "Food",
        Fonts.science to "Science",
        Fonts.culture to "Culture",
        Fonts.happiness to "Happiness",
        Fonts.faith to "Faith",
    )
    /** Symbols that only decorate, or separate the text around them */
    private val separators = setOf('•', '|', Fonts.rightArrow)
    private val decorations = setOf(
        Fonts.sortUpArrow, Fonts.sortDownArrow, Fonts.status, Fonts.star, Fonts.clock, Fonts.pencil, '[', ']'
    )

    fun removeMarkup(text: String) = colorMarkup.replace(text, "").trim()

    /** Whether there is anything to say about [text], as opposed to only icons or punctuation */
    fun hasWords(text: String) = restoreDiacritics(text).any { it.isLetterOrDigit() }

    /** Languages using [DiacriticSupport] are displayed using a fake alphabet, a speech engine needs the real one.
     *  That uses the same private use area as the [rulesetIcons], so this must come before removing them. */
    private fun restoreDiacritics(text: String) =
        if (DiacriticSupport.isEmpty()) text
        else buildString(text.length * 2) { for (char in text) append(DiacriticSupport.getStringFor(char)) }

    fun clean(text: String): String {
        var result = rulesetIcons.replace(restoreDiacritics(colorMarkup.replace(text, "")), "")
        result = turnsAfterSymbol.replace(result) { turns(it.groupValues[1]) }
        result = turnsBeforeSymbol.replace(result) { turns(it.groupValues[1]) }
        result = replaceSymbols(result.replace("±0", "0"))
        result = whitespace.replace(result, " ").replace("( ", "(")
        result = spaceBeforePunctuation.replace(result, "$1")
        return repeatedPunctuation.replace(result, "$1").trim()
    }

    private fun turns(count: String) = if (count == "1") "1 ${"turn".tr()}" else "[$count] turns".tr()

    private fun replaceSymbols(text: String): String {
        if (text.none { it in symbolNames || it in separators || it in decorations }) return text
        val result = StringBuilder(text.length + 20)
        for ((index, char) in text.withIndex()) {
            val name = symbolNames[char]?.tr(hideIcons = true, hideStats = true)
            when {
                char in separators -> result.append(", ")
                char in decorations -> result.append(' ')
                name == null -> result.append(char)
                // Translating "Gold" already puts the symbol before the word, so don't say it twice
                text.substring(index + 1).trimStart().startsWith(name, ignoreCase = true)
                    || result.trimEnd().endsWith(name, ignoreCase = true) -> result.append(' ')
                else -> result.append(' ').append(name).append(' ')
            }
        }
        return result.toString()
    }
}
