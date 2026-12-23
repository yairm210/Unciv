package com.unciv.screenreader

import com.badlogic.gdx.math.Vector2
import com.badlogic.gdx.scenes.scene2d.Actor
import com.badlogic.gdx.scenes.scene2d.Group
import com.badlogic.gdx.scenes.scene2d.InputEvent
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
import com.unciv.models.translations.tr
import com.unciv.ui.components.input.ActivationTypes
import com.unciv.ui.components.input.ActorAttachments
import com.unciv.ui.components.input.activate
import com.unciv.ui.components.input.semanticsOrNull
import com.unciv.ui.components.widgets.IconCircleButton
import com.unciv.ui.popups.activePopup
import com.unciv.ui.screens.basescreen.BaseScreen

/**
 *  Finds the controls on a screen, describes them as [ScreenReaderNode]s, and operates them.
 *
 *  What a control means comes from its [semantics][com.unciv.ui.components.input.ActorSemantics]
 *  or the text it shows, and only failing both from [ScreenReaderFallback].
 */
object ScreenReaderUi {
    private val numberOnly = Regex("[+\\-±]?[\\p{Nd}.,/() ]+")

    /** The part of the screen that takes input: the topmost popup, or the whole screen. */
    fun activeRoot(screen: BaseScreen): Group = screen.activePopup ?: screen.stage.root

    /** A screen's name is the label of its root actor */
    fun screenTitle(screen: BaseScreen): String {
        val semantics = screen.stage.root.semanticsOrNull
        return semantics?.spokenText?.invoke()
            ?: semantics?.label?.trLabel()
            ?: ScreenReaderFallback.screenTitle(screen)
    }

    private fun String.trLabel() = tr(hideIcons = true, hideStats = true).trimEnd(':')

    //region Finding controls

    /** Every control under [root] the player can move to, in layout order */
    fun focusableActors(root: Group): List<Actor> {
        val result = ArrayList<Actor>()
        for (child in root.children) collect(child, result)
        return result
    }

    private fun collect(actor: Actor, focusableActors: MutableList<Actor>) {
        if (!isShown(actor)) return
        val focusable = actor.semanticsOrNull?.focusable
        if (focusable == true || focusable == null && isControl(actor)) {
            focusableActors += actor
            return
        }

        val firstDescendantIndex = focusableActors.size
        if (actor is Group) for (child in actor.children) collect(child, focusableActors)
        if (focusable == false || !isClickable(actor)) return

        val focusableDescendants = focusableActors.subList(firstDescendantIndex, focusableActors.size)
        when {
            // The shell and the picture of a round button are both clickable
            focusableDescendants.size == 1 && isJustPicture(focusableDescendants[0]) -> focusableDescendants[0] = actor
            focusableDescendants.isNotEmpty() -> {
                // A clickable row with its own text, and one or two buttons inside: list the row, then its buttons.
                // Otherwise it's only a container.
                val ownText = textInside(actor)
                if (focusableDescendants.size <= 2 && ownText.isNotEmpty() && ownText != focusableDescendants.joinToString(", ") { textInside(it) })
                    focusableActors.add(firstDescendantIndex, actor)
            }
            // A clickable background without anything to say is of no use
            hasLabel(actor) || textInside(actor).isNotEmpty() || ScreenReaderFallback.pictureName(actor) != null -> focusableActors += actor
        }
    }

    private fun isShown(actor: Actor) = actor.isVisible && actor.semanticsOrNull?.hidden != true

    private fun isControl(actor: Actor) =
        actor is Button || actor is SelectBox<*> || actor is TextField || actor is Slider

    /** Includes tables with [Touchable.childrenOnly], as clicks on the children reach their listeners,
     *  but not ScrollPanes: their ClickListener only reacts to the mouse entering or leaving. */
    private fun isClickable(actor: Actor) = actor.touchable != Touchable.disabled && actor !is ScrollPane &&
        (hasActivation(actor) || actor.listeners.any { it is ClickListener })

    private fun hasActivation(actor: Actor) = ActorAttachments.getOrNull(actor)?.activationActions != null

    private fun hasLabel(actor: Actor) = actor.semanticsOrNull?.run { label ?: defaultLabel ?: spokenText } != null

    private fun isJustPicture(actor: Actor) =
        !hasActivation(actor) && !hasLabel(actor) && actor is Button && actor !is CheckBox && textInside(actor).isEmpty()

    //endregion
    //region Describing controls

    fun describe(actor: Actor): ScreenReaderNode {
        val semantics = actor.semanticsOrNull
        val label = semantics?.label?.trLabel()
            ?: when (actor) {
                is CheckBox -> actor.text.toString()
                is TextField -> actor.messageText?.ifEmpty { null } ?: ScreenReaderFallback.captionBefore(actor)
                is SelectBox<*>, is Slider -> ScreenReaderFallback.captionBefore(actor)
                else -> textInside(actor).takeIf(SpokenText::hasWords)
                    ?: semantics?.defaultLabel?.trLabel()
                    ?: ScreenReaderFallback.label(actor)
            }
            ?: "unlabeled".tr()
        return ScreenReaderNode(
            label,
            role = when {
                actor is CheckBox || semantics?.checked != null -> ScreenReaderRole.CheckBox
                actor is SelectBox<*> -> ScreenReaderRole.Dropdown
                actor is Slider -> ScreenReaderRole.Slider
                actor is TextField -> ScreenReaderRole.TextField
                else -> ScreenReaderRole.Button
            },
            value = semantics?.value?.invoke() ?: when (actor) {
                is SelectBox<*> -> actor.selected?.toString().orEmpty()
                is TextField -> if (actor.isPasswordMode) "" else actor.text
                is Slider -> actor.value.tr()
                else -> null
            },
            checked = semantics?.checked?.invoke() ?: (actor as? CheckBox)?.isChecked,
            selected = semantics?.selected?.invoke(),
            expanded = semantics?.expanded?.invoke(),
            enabled = !isDisabled(actor),
            spokenOverride = semantics?.spokenText?.invoke()
        )
    }

    private fun isDisabled(actor: Actor) = when (actor) {
        is Disableable -> actor.isDisabled
        is IconCircleButton -> actor.isDisabled
        else -> false
    }

    /** All the text shown inside [root], in reading order */
    fun textInside(root: Actor): String {
        val parts = LinkedHashSet<String>()
        var picture: Image? = null

        fun addText(text: String) {
            val plain = SpokenText.removeMarkup(text)
            if (plain.isEmpty()) return
            // A bare number right after a picture means "that much of this": 5 after a food icon is "Food 5"
            val unit = if (numberOnly.matches(plain)) picture?.let { ScreenReaderFallback.pictureName(it) } else null
            parts += if (unit == null) plain else "$unit $plain"
            picture = null
        }
        fun walk(actor: Actor) {
            if (!isShown(actor)) return
            val semantics = actor.semanticsOrNull
            if (actor !== root && semantics != null && (semantics.label ?: semantics.spokenText) != null) {
                val spoken = semantics.spokenText?.invoke()
                    ?: listOfNotNull(semantics.label?.trLabel(), semantics.value?.invoke()).joinToString(" ")
                addText(spoken)
                return
            }
            when (actor) {
                is Image -> picture = actor
                is Label -> addText(actor.text.toString())
                is TextField -> if (!actor.isPasswordMode) addText(actor.text.ifEmpty { actor.messageText.orEmpty() })
                is SelectBox<*> -> addText(actor.selected?.toString().orEmpty())
                is Group -> for (child in actor.children) walk(child)
            }
        }
        walk(root)
        return parts.joinToString(", ")
    }

    //endregion
    //region Operating controls

    /** Press [actor] as if it were clicked, or change its value.
     *  @param backwards For dropdowns and sliders: go to the previous value instead of the next
     *  @return What to say afterwards, `null` for buttons: only the caller can know what they changed */
    fun press(actor: Actor, backwards: Boolean = false): String? {
        if (isDisabled(actor)) return "unavailable".tr()
        val direction = if (backwards) -1 else 1
        val adjust = actor.semanticsOrNull?.adjust
        when {
            adjust != null -> adjust(direction)
            actor is Slider -> actor.value += direction * actor.stepSize
            actor is SelectBox<*> -> cycle(actor, direction)
            actor is TextField -> {
                actor.stage.keyboardFocus = actor
                return typingHint()
            }
            else -> {
                if (!actor.activate(ActivationTypes.Tap)) click(actor)
                if (actor !is CheckBox && actor.semanticsOrNull?.checked == null) return null
            }
        }
        return describe(actor).spokenState
    }

    fun typingHint() = "Type, then press Enter to confirm or Tab to leave the text box".tr()

    private fun cycle(selectBox: SelectBox<*>, direction: Int) {
        val count = selectBox.items.size
        if (count > 0) selectBox.selectedIndex = (selectBox.selectedIndex + direction).mod(count) // fires a ChangeEvent
    }

    /** Simulates a mouse click in the middle of [actor] */
    private fun click(actor: Actor) {
        val stage = actor.stage ?: return
        val center = actor.localToStageCoordinates(Vector2(actor.width / 2, actor.height / 2))
        for (type in listOf(InputEvent.Type.touchDown, InputEvent.Type.touchUp)) {
            actor.fire(InputEvent().apply {
                this.type = type
                this.stage = stage
                stageX = center.x
                stageY = center.y
            })
        }
    }

    fun scrollIntoView(actor: Actor) {
        val scrollPane = generateSequence(actor.parent) { it.parent }.firstOrNull { it is ScrollPane } as? ScrollPane ?: return
        val position = actor.localToAscendantCoordinates(scrollPane.actor, Vector2())
        scrollPane.scrollTo(position.x, position.y, actor.width, actor.height)
    }

    //endregion
}
