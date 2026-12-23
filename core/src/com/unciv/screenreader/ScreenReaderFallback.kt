package com.unciv.screenreader

import com.badlogic.gdx.graphics.g2d.TextureAtlas
import com.badlogic.gdx.scenes.scene2d.Actor
import com.badlogic.gdx.scenes.scene2d.Group
import com.badlogic.gdx.scenes.scene2d.ui.Image
import com.badlogic.gdx.scenes.scene2d.ui.Label
import com.badlogic.gdx.scenes.scene2d.utils.TextureRegionDrawable
import com.unciv.models.translations.tr
import com.unciv.ui.screens.basescreen.BaseScreen
import com.unciv.utils.Log

/**
 *  Last resort for controls that neither show text nor have a label set with [semantics][com.unciv.ui.components.input.semantics]:
 *  Guesses from what's around. When you see the log messages from here, please give that control a label instead.
 */
internal object ScreenReaderFallback {
    private val backgroundImage = Regex("(?i)circle|whiteDot|background|border|frame|shadow")

    fun label(actor: Actor): String? {
        val guess = pictureName(actor) ?: return null
        Log.debug("No screen reader label for %s, guessed '%s' from its picture", actor, guess)
        return guess
    }

    /** The first picture's file name: for anything from a ruleset (resources, nations...) that is its actual name. */
    fun pictureName(actor: Actor): String? {
        if (actor is Image) {
            val region = (actor.drawable as? TextureRegionDrawable)?.region as? TextureAtlas.AtlasRegion ?: return null
            val name = region.name.substringAfterLast('/')
            if (name.isEmpty() || backgroundImage.containsMatchIn(name)) return null
            return splitWords(name).tr(hideIcons = true, hideStats = true)
        }
        return (actor as? Group)?.children?.firstNotNullOfOrNull { pictureName(it) }
    }

    /** The text right before [actor] in its table, like "Difficulty:" before a dropdown */
    fun captionBefore(actor: Actor): String? {
        val siblings = actor.parent?.children ?: return null
        val label = siblings.getOrNull(siblings.indexOf(actor, true) - 1) as? Label ?: return null
        val caption = SpokenText.removeMarkup(label.text.toString()).trimEnd(':').ifEmpty { return null }
        Log.debug("No screen reader label for %s, guessed '%s' from the text before it", actor, caption)
        return caption
    }

    /** "SaveGameScreen" becomes "Save game", capitalized like the game's own texts so that its translation is found */
    fun screenTitle(screen: BaseScreen): String {
        val words = splitWords(screen.javaClass.simpleName.removeSuffix("Screen"))
        return (words.take(1) + words.drop(1).lowercase()).tr(hideIcons = true, hideStats = true)
    }

    private val camelCaseBoundary = Regex("([a-z])([A-Z])")
    private fun splitWords(name: String) = camelCaseBoundary.replace(name, "$1 $2")

    private fun com.badlogic.gdx.utils.SnapshotArray<Actor>.getOrNull(index: Int) =
        if (index in 0 until size) get(index) else null
}
