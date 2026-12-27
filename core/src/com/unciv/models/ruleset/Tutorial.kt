package com.unciv.models.ruleset

import com.unciv.models.ruleset.unique.Unique
import com.unciv.models.ruleset.unique.UniqueTarget
import com.unciv.models.stats.Stat
import com.unciv.ui.objectdescriptions.FormattedLineListBuilder.Companion.buildCivilopediaText
import com.unciv.ui.objectdescriptions.FormattedLineListBuilder.SeparatorType
import com.unciv.ui.screens.civilopediascreen.FormattedLine
import com.unciv.ui.screens.civilopediascreen.CivilopediaSubCategory

/**
 *  Container for json-read "Tutorial" text, potentially decorated.
 *  Two types for now - triggered (which can be hidden from Civilopedia via the usual unique) and Civilopedia-only.
 *  Triggered ones are displayed in a Popup, the relation is via `name` (the enum name cleaned by dropping leading '_'
 *  and replacing other '_' with blanks must match a json entry name exactly).
 *
 *  TODO WorldScreen.getCurrentTutorialTask() has similar, but independent Tutorials - consolidate
 *
 *  @see com.unciv.models.TutorialTrigger
 */
class Tutorial : RulesetObject() {
    // Has access to the full power of uniques for:
    // * Easier integration into Civilopedia
    // * HiddenWithoutReligion, HiddenFromCivilopedia work _directly_
    // * Future expansion - other meta tests to display or not are thinkable,
    //   e.g. modders may want to hide instructions until you discover the game element?
    // -SomeTrog
    override var name = ""  // overridden only to have the name seen first by TranslationFileWriter

    /**
     * The subcategory to place this tutorial within the Civilopedia.
     */
    var category: String? = null

    /** These lines will be displayed (when the Tutorial is _triggered_) one after another,
     *  and the Tutorial is marked as completed only once the last line is dismissed with "OK" */
    //todo migrate to civilopediaText then remove or deprecate?
    val steps: ArrayList<String>? = null

    override fun getUniqueTarget() = UniqueTarget.Tutorial
    override fun makeLink() = "Tutorial/$name"

    override fun getCivilopediaTextLines(ruleset: Ruleset): List<FormattedLine> {
        val lines = steps?.map { FormattedLine(it) }.orEmpty().toMutableList()
        // When this tutorial's name matches a stat, append the global uniques that reference it.
        val stat = Stat.safeValueOf(name)
        if (stat != null) {
            val matches = ruleset.globalUniques.uniqueObjects.filter { it.referencesStat(stat) }
            if (matches.isNotEmpty()) {
                lines += buildCivilopediaText {
                    addUniques(matches.asSequence(), leadingSeparator = SeparatorType.Space)
                }
            }
        }
        return lines
    }

    /**
     * Gets the subcategory of this Tutorial.
     *
     * @return The category, or "Tutorials" if one is not provided.
     */
    override fun getSubCategory(ruleset: Ruleset) = CivilopediaSubCategory.byTutorialCategory(category)
}

/** Whether [this] unique references [stat]: either a parameter equals a keyword
 *  (case-insensitive) or a whitespace-delimited token of the placeholder text equals one.
 *  Food additionally matches "growth", Happiness matches "unhappiness". */
private fun Unique.referencesStat(stat: Stat): Boolean {
    val keywords = stat.matchKeywords()
    if (allParams.any { it.lowercase() in keywords }) return true
    val textWords = placeholderText.lowercase().split(Regex("\\W+"))
    return textWords.any { it in keywords }
}

private fun Stat.matchKeywords(): Set<String> = when (this) {
    Stat.Food -> setOf("food", "growth")
    Stat.Happiness -> setOf("happiness", "unhappiness")
    else -> setOf(name.lowercase())
}
