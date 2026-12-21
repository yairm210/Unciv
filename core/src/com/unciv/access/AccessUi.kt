package com.unciv.access

import com.badlogic.gdx.graphics.g2d.TextureAtlas
import com.badlogic.gdx.math.Vector2
import com.badlogic.gdx.scenes.scene2d.Actor
import com.badlogic.gdx.scenes.scene2d.Group
import com.badlogic.gdx.scenes.scene2d.InputEvent
import com.badlogic.gdx.scenes.scene2d.Stage
import com.badlogic.gdx.scenes.scene2d.Touchable
import com.badlogic.gdx.scenes.scene2d.ui.Button
import com.badlogic.gdx.scenes.scene2d.ui.CheckBox
import com.badlogic.gdx.scenes.scene2d.ui.Image
import com.badlogic.gdx.scenes.scene2d.ui.Label
import com.badlogic.gdx.scenes.scene2d.ui.ScrollPane
import com.badlogic.gdx.scenes.scene2d.ui.SelectBox
import com.badlogic.gdx.scenes.scene2d.ui.Slider
import com.badlogic.gdx.scenes.scene2d.ui.TextField
import com.badlogic.gdx.scenes.scene2d.utils.ClickListener
import com.badlogic.gdx.scenes.scene2d.utils.Disableable
import com.badlogic.gdx.scenes.scene2d.utils.TextureRegionDrawable
import com.unciv.ui.components.input.ActivationTypes
import com.unciv.ui.components.input.ActorAttachments
import com.unciv.ui.components.input.activate
import com.unciv.ui.popups.activePopup
import com.unciv.ui.screens.basescreen.BaseScreen
import com.unciv.ui.screens.worldscreen.worldmap.WorldMapHolder
import java.util.WeakHashMap

/**
 * Finds what a player can focus on the current screen, names it, and presses it.
 *
 * Unciv draws its whole interface itself, so a screen reader sees nothing.
 * This walks the widget tree instead: buttons, checkboxes, dropdowns, text fields,
 * and anything that reacts to a click, in the order they're laid out.
 */
object AccessUi {

    /** The part of the screen that takes input: the topmost popup, or the whole screen. */
    fun activeRoot(screen: BaseScreen): Group = screen.activePopup ?: screen.stage.root

    /** Everything focusable under [root], in layout order. */
    fun focusables(root: Group): List<Actor> {
        val result = ArrayList<Actor>()
        collect(root, result)
        return tidy(result)
    }

    /** Why an unavailable button is unavailable, from the label the game puts after it. */
    private val reasons = WeakHashMap<Actor, String>()

    /** Rows that stand for the one small button inside them. */
    private val rowButton = WeakHashMap<Actor, Actor>()

    /** Better names for some items, worked out from their neighbours in [tidy]. */
    private val names = WeakHashMap<Actor, String>()

    /**
     * Merges an icon with the number next to it ("Gold" + "12" becomes "Gold 12", one item), and names
     * a pair of arrow buttons around something "Previous" and "Next".
     */
    private fun tidy(all: MutableList<Actor>): List<Actor> {
        val items = LinkedHashSet(all).toList()
        val out = ArrayList<Actor>(items.size)
        var i = 0
        while (i < items.size) {
            val a = items[i]
            val b = items.getOrNull(i + 1)
            val icon = if (textInside(a).isEmpty()) iconName(a) else null
            if (icon != null && b != null && b.parent === a.parent && b !is Button && iconName(b) == null
                && textInside(b).let { it.isNotEmpty() && it.any(Char::isDigit) && it.length < 30 }) {
                names[a] = icon + " " + textInside(b)
                out += a
                i += 2
                continue
            }
            // An unavailable button followed by its reason ("Research The Wheel first"): one item.
            if ((a as? Disableable)?.isDisabled == true && b is Label) {
                reasons[a] = textInside(b)
                out += a
                i += 2
                continue
            }
            out += a
            i++
        }
        val arrows = out.filter { textInside(it).isEmpty() && iconName(it) == "Back Arrow" }
        for (group in arrows.groupBy { it.parent }.values) if (group.size == 2) {
            names[group[0]] = "Previous"
            names[group[1]] = "Next"
        }
        return out
    }

    private fun collect(actor: Actor, into: MutableList<Actor>) {
        if (!actor.isVisible) return
        // The map has thousands of clickable tiles: Tab skips it (a later change adds a map cursor).
        if (actor is WorldMapHolder) return
        if (actor is Button || actor is SelectBox<*> || actor is TextField || actor is Slider) {
            into += actor
            return
        }
        val sizeBefore = into.size
        if (actor is Group) for (child in actor.children) collect(child, into)
        if (!isFocusable(actor)) return
        val inner = into.subList(sizeBefore, into.size)
        // A clickable panel whose text all belongs to the buttons inside it (like the main menu)
        // is just a container: list its buttons, not it. A clickable row with its own text and a
        // small button inside (like a city's build list) is listed first, then its button.
        val ownText = textInside(actor)
        // A clickable panel with no words or icon of its own (a background strip) says nothing useful.
        if (inner.isEmpty() && ownText.isEmpty() && iconName(actor) == null) return
        val innerText = inner.joinToString(", ") { textInside(it) }
        if (inner.isEmpty() || (inner.size <= 2 && ownText.isNotEmpty() && ownText != innerText)) into.add(sizeBefore, actor)
        // A row with words and one small icon button (a build list's "+"): one stop, and pressing
        // the row presses that button, so there's no separate wordless "New" to land on by mistake.
        if (ownText.isNotEmpty() && into.size == sizeBefore + 2 && into[sizeBefore] === actor) {
            val small = into[sizeBefore + 1]
            if (textInside(small).isEmpty() && small !is CheckBox) {
                rowButton[actor] = small
                into.removeAt(sizeBefore + 1)
            }
        }
    }




    private fun isFocusable(actor: Actor): Boolean = when (actor) {
        is Button, is SelectBox<*>, is TextField, is Slider -> true
        // A table that reacts to clicks counts even when only its children take touches (the default
        // for tables): clicks on those children reach its listener. Like the diplomacy screen's civs.
        else -> actor.touchable != Touchable.disabled && (hasActivation(actor) || actor.listeners.any { it is ClickListener })
    }

    private fun hasActivation(actor: Actor): Boolean {
        val attachments = actor.userObject as? ActorAttachments ?: return false
        return attachments.activationActions != null
    }

    /** All the text shown inside [actor], in reading order. */
    fun textInside(actor: Actor): String {
        val parts = ArrayList<String>()
        var lastIcon: String? = null
        val number = Regex("^[+\\-±]?[0-9.,/() ]+$")
        fun walk(a: Actor) {
            if (!a.isVisible) return
            when (a) {
                is Image -> lastIcon = iconName(a)
                is Label -> a.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let {
                    // A bare number right after an icon ("5" after the food icon) is read as "Food 5".
                    val plain = stripMarkup(it)
                    parts += if (lastIcon != null && number.matches(plain)) "$lastIcon $plain" else it
                    lastIcon = null
                }
                is TextField -> (a.text.ifEmpty { a.messageText ?: "" }).takeIf { it.isNotBlank() }?.let { parts += it }
                is Group -> for (child in a.children) walk(child)
            }
        }
        walk(actor)
        return parts.map(::stripMarkup).filter { it.isNotBlank() }.distinct().joinToString(", ")
    }

    /** Removes libGDX color markup like "[#004085bf]" or "[RED]" and the closing "[]". */
    private fun stripMarkup(text: String) = text.replace(Regex("\\[(#[0-9a-fA-F]{6,8}|[A-Z_]+)?]"), "").trim()

    /** Buttons that are only a symbol or a picture: name them after it. */
    private val symbolNames = mapOf("?" to "Civilopedia", "+" to "Add", "-" to "Remove", "×" to "Close", "X" to "Close")

    /** "OtherIcons/Github" -> "Github", from the pictures inside [actor], skipping plain backgrounds. */
    private fun iconName(actor: Actor): String? {
        val background = Regex("(?i)circle|whiteDot|background|border|frame|shadow")
        fun find(a: Actor): String? {
            if (a is Image) {
                val region = (a.drawable as? TextureRegionDrawable)?.region as? TextureAtlas.AtlasRegion
                val name = region?.name?.substringAfterLast('/')
                if (!name.isNullOrBlank() && !background.containsMatchIn(name))
                    return name.replace(Regex("([a-z])([A-Z])"), "$1 $2")
                        .replace(Regex("^Unit Flag Selection (\\w+)$"), "$1 unit")
                        .replace(Regex("^Unit Flag Selection$"), "Unit")
                        .replace(Regex("^Map Overlay Toggle (.+)$"), "Show $1 on map")
                        .replace(Regex("^(Diplomacy|Espionage) W$"), "$1")
            }
            if (a is Group) for (c in a.children) find(c)?.let { return it }
            return null
        }
        return find(actor)
    }

    /** A label shown just before [actor] in its table, like "Difficulty:" before a dropdown. */
    private fun captionBefore(actor: Actor): String? {
        val siblings = actor.parent?.children ?: return null
        val index = siblings.indexOf(actor, true)
        if (index <= 0) return null
        val before = siblings[index - 1]
        return (before as? Label)?.text?.toString()?.let(::stripMarkup)?.trimEnd(':')?.takeIf { it.isNotEmpty() }
    }



    /** What a screen reader should say when [actor] gets focus. */
    fun describe(actor: Actor): String {
        names[actor]?.let { return "$it, button" }
        val disabled = (actor as? Disableable)?.isDisabled == true
        val text = when (actor) {
            is CheckBox -> "${actor.text}, checkbox, " + if (actor.isChecked) "checked" else "not checked"
            is SelectBox<*> -> listOfNotNull(captionBefore(actor), actor.selected?.toString(), "dropdown").joinToString(", ")
            is TextField -> listOfNotNull(captionBefore(actor) ?: actor.messageText, "edit", actor.text.ifEmpty { "blank" }).joinToString(", ")
            is Slider -> listOfNotNull(captionBefore(actor), "slider", formatNumber(actor.value)).joinToString(", ")
            else -> {
                val text = textInside(actor)
                val inside = symbolNames[text] ?: text.takeIf { it.any(Char::isLetterOrDigit) }
                    ?: iconName(actor)?.let { icon -> valueBeside(actor)?.let { "$icon $it" } ?: icon } ?: actor.name ?: ""
                val role = if (actor is Button) "button" else ""
                listOf(inside.ifEmpty { "unlabeled" }, role).filter { it.isNotEmpty() }.joinToString(", ")
            }
        }
        return describePlain(text, disabled, actor)
    }


    /** A number the game puts right after an icon button, like a city's "Production" icon and its "5". */
    private fun valueBeside(actor: Actor): String? {
        val siblings = actor.parent?.children ?: return null
        val index = siblings.indexOf(actor, true)
        if (index < 0 || index + 1 >= siblings.size) return null
        val next = siblings[index + 1] as? Label ?: return null
        return next.text.toString().trim().takeIf { it.isNotEmpty() && it.length < 12 && it.any(Char::isDigit) }
    }


    private fun describePlain(text: String, disabled: Boolean, actor: Actor): String {
        if (!disabled) return text
        // "Negotiate Peace 10 turns" while greyed out means it opens up in 10 turns.
        Regex("^(.*[A-Za-z])(?<! for),? (\\d+) turns?(, button)?$").find(Access.clean(text))?.let { m ->
            return listOfNotNull(m.groupValues[1] + ", button, unavailable for ${m.groupValues[2]} turns", reasons[actor]).joinToString(", ")
        }
        return listOfNotNull(text, "unavailable", reasons[actor]).joinToString(", ")
    }

    private fun formatNumber(value: Float) = if (value == value.toInt().toFloat()) value.toInt().toString() else "%.1f".format(value)

    /**
     * Press [actor] as if it were clicked. Returns what to say afterwards, if anything
     * (for widgets that change in place, like checkboxes and dropdowns).
     */
    fun press(actor: Actor, backwards: Boolean = false): String? {
        if ((actor as? Disableable)?.isDisabled == true) return "Unavailable"
        // Pressing a row with one small button (a build's "+") is a click on that button, which in the
        // game also reaches the row: "+" selects the build, then the row's own click adds it.
        rowButton[actor]?.let { small ->
            val said = press(small, backwards)
            if (!actor.activate(ActivationTypes.Tap)) click(actor)
            return said
        }
        when (actor) {
            is CheckBox -> {
                if (!actor.activate(ActivationTypes.Tap)) click(actor)
                return if (actor.isChecked) "checked" else "not checked"
            }
            is SelectBox<*> -> return cycle(actor, if (backwards) -1 else 1)
            is TextField -> {
                actor.stage?.keyboardFocus = actor
                return "Editing. Type, then press Tab to leave."
            }
            is Slider -> {
                actor.value = actor.value + if (backwards) -actor.stepSize else actor.stepSize
                return formatNumber(actor.value)
            }
        }
        if (!actor.activate(ActivationTypes.Tap)) click(actor)
        return null
    }

    private fun <T> cycle(box: SelectBox<T>, step: Int): String? {
        val items = box.items
        if (items.size == 0) return "Empty"
        val next = ((box.selectedIndex + step) % items.size + items.size) % items.size
        box.selectedIndex = next  // fires the ChangeEvent the game listens for
        return box.selected?.toString()
    }

    /** Simulates a mouse click in the middle of [actor]. */
    private fun click(actor: Actor) {
        val stage = actor.stage ?: return
        val center = actor.localToStageCoordinates(Vector2(actor.width / 2, actor.height / 2))
        for (type in listOf(InputEvent.Type.touchDown, InputEvent.Type.touchUp)) {
            val event = InputEvent()
            event.type = type
            event.stage = stage
            event.stageX = center.x
            event.stageY = center.y
            event.pointer = 0
            event.button = 0
            actor.fire(event)
        }
    }

    /** Scrolls [actor] into view if it's inside a scrolling list. */
    fun scrollIntoView(actor: Actor) {
        var parent = actor.parent
        while (parent != null) {
            if (parent is ScrollPane) {
                val pos = actor.localToActorCoordinates(parent.actor, Vector2(0f, 0f))
                parent.scrollTo(pos.x, pos.y, actor.width, actor.height)
                return
            }
            parent = parent.parent
        }
    }

    /** "MainMenuScreen" becomes "Main menu". */
    fun screenTitle(screen: BaseScreen): String {
        val words = screen::class.simpleName.orEmpty()
            .removeSuffix("Screen")
            .replace(Regex("([a-z])([A-Z])"), "$1 $2")
            .lowercase()
        return words.replaceFirstChar { it.uppercase() }
    }

    internal fun stageOf(screen: BaseScreen): Stage = screen.stage
}
