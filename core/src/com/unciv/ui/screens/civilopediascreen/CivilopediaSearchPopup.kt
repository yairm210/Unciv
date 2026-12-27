package com.unciv.ui.screens.civilopediascreen

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.scenes.scene2d.Actor
import com.badlogic.gdx.scenes.scene2d.ui.Cell
import com.badlogic.gdx.scenes.scene2d.ui.SelectBox
import com.badlogic.gdx.scenes.scene2d.ui.TextButton
import com.badlogic.gdx.utils.Align
import com.unciv.UncivGame
import com.unciv.models.ruleset.BeliefType
import com.unciv.models.ruleset.Ruleset
import com.unciv.models.ruleset.RulesetCache
import com.unciv.models.ruleset.unique.IHasUniques
import com.unciv.models.stats.INamed
import com.unciv.models.translations.tr
import com.unciv.ui.components.widgets.UncivTextField
import com.unciv.ui.components.extensions.addSeparator
import com.unciv.ui.components.extensions.disable
import com.unciv.ui.components.extensions.enable
import com.unciv.ui.components.extensions.toLabel
import com.unciv.ui.components.input.KeyCharAndCode
import com.unciv.ui.components.input.onClick
import com.unciv.ui.components.widgets.ExpanderTab
import com.unciv.ui.popups.Popup
import com.unciv.ui.popups.ToastPopup
import com.unciv.ui.screens.basescreen.BaseScreen
import com.unciv.utils.Concurrency
import com.unciv.utils.launchOnGLThread
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import com.badlogic.gdx.utils.Array as GdxArray

/** Maps precomposed accented Latin characters to their base form for diacritic-insensitive search.
 * We're not using java.text.normalizer because it's not supported by TeaVM - 
 * https://github.com/konsoletyper/teavm/issues/1446 */
private val diacriticBaseMap: Map<Char, Char> = mapOf(
    // Latin-1 Supplement (U+00C0–U+00FF)
    'À' to 'A', 'Á' to 'A', 'Â' to 'A', 'Ã' to 'A', 'Ä' to 'A', 'Å' to 'A', 'Ç' to 'C',
    'È' to 'E', 'É' to 'E', 'Ê' to 'E', 'Ë' to 'E',
    'Ì' to 'I', 'Í' to 'I', 'Î' to 'I', 'Ï' to 'I', 'Ñ' to 'N',
    'Ò' to 'O', 'Ó' to 'O', 'Ô' to 'O', 'Õ' to 'O', 'Ö' to 'O',
    'Ù' to 'U', 'Ú' to 'U', 'Û' to 'U', 'Ü' to 'U', 'Ý' to 'Y',
    'à' to 'a', 'á' to 'a', 'â' to 'a', 'ã' to 'a', 'ä' to 'a', 'å' to 'a', 'ç' to 'c',
    'è' to 'e', 'é' to 'e', 'ê' to 'e', 'ë' to 'e',
    'ì' to 'i', 'í' to 'i', 'î' to 'i', 'ï' to 'i', 'ñ' to 'n',
    'ò' to 'o', 'ó' to 'o', 'ô' to 'o', 'õ' to 'o', 'ö' to 'o',
    'ù' to 'u', 'ú' to 'u', 'û' to 'u', 'ü' to 'u',
    'ý' to 'y', 'ÿ' to 'y',
    // Latin Extended-A (U+0100–U+017F)
    'Ā' to 'A', 'ā' to 'a', 'Ă' to 'A', 'ă' to 'a', 'Ą' to 'A', 'ą' to 'a',
    'Ć' to 'C', 'ć' to 'c', 'Ĉ' to 'C', 'ĉ' to 'c', 'Ċ' to 'C', 'ċ' to 'c', 'Č' to 'C', 'č' to 'c',
    'Ď' to 'D', 'ď' to 'd', 'Đ' to 'D', 'đ' to 'd',
    'Ē' to 'E', 'ē' to 'e', 'Ĕ' to 'E', 'ĕ' to 'e', 'Ė' to 'E', 'ė' to 'e', 'Ę' to 'E', 'ę' to 'e', 'Ě' to 'E', 'ě' to 'e',
    'Ĝ' to 'G', 'ĝ' to 'g', 'Ğ' to 'G', 'ğ' to 'g', 'Ġ' to 'G', 'ġ' to 'g', 'Ģ' to 'G', 'ģ' to 'g',
    'Ĥ' to 'H', 'ĥ' to 'h', 'Ħ' to 'H', 'ħ' to 'h',
    'Ĩ' to 'I', 'ĩ' to 'i', 'Ī' to 'I', 'ī' to 'i', 'Ĭ' to 'I', 'ĭ' to 'i', 'Į' to 'I', 'į' to 'i', 'İ' to 'I',
    'Ĵ' to 'J', 'ĵ' to 'j',
    'Ķ' to 'K', 'ķ' to 'k', 'ĸ' to 'k',
    'Ĺ' to 'L', 'ĺ' to 'l', 'Ļ' to 'L', 'ļ' to 'l', 'Ľ' to 'L', 'ľ' to 'l', 'Ŀ' to 'L', 'ŀ' to 'l', 'Ł' to 'L', 'ł' to 'l',
    'Ń' to 'N', 'ń' to 'n', 'Ņ' to 'N', 'ņ' to 'n', 'Ň' to 'N', 'ň' to 'n', 'ŉ' to 'n',
    'Ō' to 'O', 'ō' to 'o', 'Ŏ' to 'O', 'ŏ' to 'o', 'Ő' to 'O', 'ő' to 'o',
    'Ŕ' to 'R', 'ŕ' to 'r', 'Ŗ' to 'R', 'ŗ' to 'r', 'Ř' to 'R', 'ř' to 'r',
    'Ś' to 'S', 'ś' to 's', 'Ŝ' to 'S', 'ŝ' to 's', 'Ş' to 'S', 'ş' to 's', 'Š' to 'S', 'š' to 's',
    'Ţ' to 'T', 'ţ' to 't', 'Ť' to 'T', 'ť' to 't', 'Ŧ' to 'T', 'ŧ' to 't',
    'Ũ' to 'U', 'ũ' to 'u', 'Ū' to 'U', 'ū' to 'u', 'Ŭ' to 'U', 'ŭ' to 'u', 'Ů' to 'U', 'ů' to 'u', 'Ű' to 'U', 'ű' to 'u', 'Ų' to 'U', 'ų' to 'u',
    'Ŵ' to 'W', 'ŵ' to 'w',
    'Ŷ' to 'Y', 'ŷ' to 'y', 'Ÿ' to 'Y',
    'Ź' to 'Z', 'ź' to 'z', 'Ż' to 'Z', 'ż' to 'z', 'Ž' to 'Z', 'ž' to 'z',
)

/**
 * Strips diacritical marks so searches like "Orome" match "Oromë", "Eowyn" match "Éowyn", etc.
 *
 * Replaces precomposed accented Latin characters with their base form, then filters out any
 * remaining combining marks by [CharCategory]. Uses a static lookup table instead of
 * `java.text.Normalizer` for TeaVM (web build) compatibility.
 */
private fun String.removeDiacritics(): String = buildString(length) {
    for (c in this@removeDiacritics) {
        val base = diacriticBaseMap[c]
        if (base != null) {
            append(base)
        } else if (c.category != CharCategory.NON_SPACING_MARK &&
            c.category != CharCategory.COMBINING_SPACING_MARK &&
            c.category != CharCategory.ENCLOSING_MARK) {
            append(c)
        }
    }
}

class CivilopediaSearchPopup(
    private val pediaScreen: CivilopediaScreen,
    private val linkAction: (String) -> Unit
) : Popup(pediaScreen) {
    private var ruleset = pediaScreen.ruleset
    private val searchText = UncivTextField("")   // Always focused, "hint" never seen
    private val modSelect = ModSelectBox()
    private lateinit var resultExpander: ExpanderTab
    private val resultCell: Cell<Actor?>
    private val searchButton: TextButton

    private var searchJob: Job? = null
    private var checkLine: (String) -> Boolean = { _ -> false }
    private var bodySeparatorAdded = false

    init {
        searchText.maxLength = 100

        add("Search text:".toLabel())
        add(searchText).growX().row()
        add("Mod filter:".toLabel())
        add(modSelect).growX().row()
        resultCell = add().colspan(2).growX()
        row()

        searchButton = addButton("Search!", KeyCharAndCode.RETURN) {
            startSearch(searchText.text)
        }.actor
        addCloseButton()
        showListeners.add {
            keyboardFocus = searchText
            searchText.selectAll()
        }
        closeListeners.add {
            if (isSearchRunning()) searchJob!!.cancel()
        }
    }

    private fun isSearchRunning() = searchJob?.isActive == true

    private fun startSearch(text: String) {
        searchButton.disable()
        Gdx.input.setOnscreenKeyboardVisible(false)  // UncivTextField's FocusListener will give it back when needed

        val normalizedText = text.removeDiacritics()

        @Suppress("LiftReturnOrAssignment")
        if (normalizedText.isEmpty()) {
            checkLine = { true }
        } else if (".*" in normalizedText || '\\' in normalizedText || '|' in normalizedText) {
            try {
                val regex = Regex(normalizedText, RegexOption.IGNORE_CASE)
                checkLine = { regex.containsMatchIn(it) }
            } catch (ex: Exception) {
                ToastPopup("Invalid regular expression", pediaScreen, 4000)
                searchButton.enable()
                return
            }
        } else {
            val words = normalizedText.split(' ').toSet()
            checkLine = { line -> words.all { line.contains(it, ignoreCase = true) } }
        }

        ruleset = modSelect.selectedRuleset()

        if (::resultExpander.isInitialized) {
            resultExpander.innerTable.clear()
        } else {
            resultExpander = ExpanderTab("Results") {}
            resultCell.setActor(resultExpander)
            resultExpander.innerTable.defaults().growX().pad(2f)
        }

        searchJob = Concurrency.run("PediaSearch") {
            searchLoop()
        }
        searchJob!!.invokeOnCompletion {
            searchJob = null
            Concurrency.runOnGLThread {
                finishSearch()
            }
        }
    }

    private fun CoroutineScope.searchLoop() {
        val gameInfo = UncivGame.getGameInfoOrNull()
        // Collect all searchable entries first so we can run two passes:
        // title matches first, then (after a separator) body-only matches.
        val entries = ArrayList<ICivilopediaText>()
        for (category in CivilopediaCategories.entries) {
            if (!isActive) break
            if (category == CivilopediaCategories.Personality)
                continue  // Personalities are not searchable because they contain the same text over and over again
            if (!ruleset.modOptions.isBaseRuleset && category == CivilopediaCategories.Tutorial)
                continue  // Search tutorials only when the mod filter is a base ruleset
            for (entry in category.getCategoryIterator(ruleset, gameInfo)) {
                if (!isActive) break
                if (entry !is INamed) continue
                if (!ruleset.modOptions.isBaseRuleset) {
                    val sort = entry.getSortGroup(ruleset)
                    if (category == CivilopediaCategories.UnitType && sort < 2)
                        continue  // Search "Domain:" entries only when the mod filter is a base ruleset
                    if (category == CivilopediaCategories.Belief && sort == BeliefType.None.ordinal)
                        continue  // Search "Beliefs" and "Religions" from `getCivilopediaBeliefsEntry`/`getCivilopediaReligionEntry` only when the mod filter is a base ruleset
                }
                if (entry is IHasUniques && entry.isHiddenFromCivilopedia(gameInfo, ruleset)) continue
                entries.add(entry)
            }
        }

        // Pass 1: entries whose title (name) contains the search text.
        val titleMatches = mutableSetOf<ICivilopediaText>()
        for (entry in entries) {
            if (!isActive) break
            val nameText = (entry as INamed).name.tr(hideIcons = true).removeDiacritics()
            if (!checkLine(nameText)) continue
            titleMatches.add(entry)
            addResult(entry)
        }

        // Pass 2: entries where the text appears only within the entry body.
        // A separator is shown between the two groups when both have results.
        bodySeparatorAdded = false
        val needSeparator = titleMatches.isNotEmpty()
        for (entry in entries) {
            if (!isActive) break
            if (entry in titleMatches) continue
            searchBody(entry, needSeparator)
        }
    }

    private fun CoroutineScope.searchBody(entry: ICivilopediaText, needSeparator: Boolean) {
        val scope = sequence {
            yieldAll(entry.civilopediaText)
            yieldAll(entry.getCivilopediaTextLines(ruleset))
        }
        for (line in scope) {
            if (!isActive) break
            val lineText = line.text.tr(hideIcons = true).removeDiacritics()
            if (!checkLine(lineText)) continue
            addResult(entry, isBodyMatch = true, needSeparator = needSeparator)
            break
        }
    }

    private fun CoroutineScope.addResult(entry: ICivilopediaText, isBodyMatch: Boolean = false, needSeparator: Boolean = false) {
        launchOnGLThread {
            if (isBodyMatch && needSeparator && !bodySeparatorAdded) {
                bodySeparatorAdded = true
                resultExpander.innerTable.addSeparator().pad(10f, 0f, 10f, 0f)
            }
            val actor = entry.getIconName().toLabel(alignment = Align.left)
            val link = entry.makeLink()
            resultExpander.innerTable.add(actor).row()
            actor.onClick {
                linkAction(link)
                close()
            }
        }
    }

    private fun finishSearch() {
        searchButton.enable()
        if (!resultExpander.innerTable.cells.isEmpty) return
        val nothingFound = FormattedLine("Nothing found!", color = "#f53", header = 3, centered = true)
            .render(0f)
        resultExpander.innerTable.add(nothingFound)
    }

    class ModSelectEntry(val key: String, val translate: Boolean = false) {
        override fun toString() = if (translate) key.tr() else key
    }

    private inner class ModSelectBox : SelectBox<ModSelectEntry>(BaseScreen.skin) {
        init {
            val mods = pediaScreen.ruleset.mods
            val entries = GdxArray<ModSelectEntry>(mods.size + 1)
            entries.add(ModSelectEntry("-Combined-", true))
            // This intersect is needed when pedia was called from the MainMenuScreen with an easter egg ruleset active -
            // they are not in the cache and have their elements not marked with originRuleset anyway.
            for (mod in mods.intersect(RulesetCache.keys)) entries.add(ModSelectEntry(mod))
            items = entries
            selectedIndex = 0
        }

        fun selectedRuleset(): Ruleset =
            if (selectedIndex == 0) pediaScreen.ruleset
            else RulesetCache[selected.key]!!  // `!!` guarded by the intersect above
    }
}
