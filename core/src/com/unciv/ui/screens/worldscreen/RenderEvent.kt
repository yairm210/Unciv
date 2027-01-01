package com.unciv.ui.screens.worldscreen

import com.badlogic.gdx.scenes.scene2d.ui.Table
import com.badlogic.gdx.utils.Align
import com.unciv.view.CivView
import com.unciv.models.ruleset.Event
import com.unciv.models.ruleset.EventChoice
import com.unciv.models.ruleset.unique.UniqueType
import com.unciv.ui.components.UncivTooltip.Companion.addTooltip
import com.unciv.ui.components.extensions.addSeparator
import com.unciv.ui.components.extensions.toTextButton
import com.unciv.ui.components.input.KeyCharAndCode
import com.unciv.ui.components.input.keyShortcuts
import com.unciv.ui.components.input.onActivation
import com.unciv.ui.components.widgets.WrappableLabel
import com.unciv.ui.screens.civilopediascreen.FormattedLine
import com.unciv.ui.screens.civilopediascreen.MarkupRenderer

/** Renders an [Event] and those of its choices named in [choiceTexts] for [AlertPopup] or a floating tutorial task on [WorldScreen].
 *  Choosing is left to the caller: [onChoice] is told which [EventChoice] was picked and decides what to do about it. */
class RenderEvent(
    event: Event,
    /** The [EventChoice.text]s to offer, as decided by the caller (for alerts: [com.unciv.view.PopupAlertView.actionNames]) */
    choiceTexts: Collection<String>,
    val civView: CivView,
    /** Width the texts wrap to - an upper limit rather than a size: [WrappableLabel.optimizePrefWidth]
     *  can bring a label below it, and a child that cannot wrap at all makes the result wider.
     *
     *  It is fixed at construction because it is baked into the children there, and their preferred
     *  width is settled from that moment on: [WrappableLabel.getPrefWidth] is the minimum of the
     *  measured width, the `expectedWidth` handed to the constructor, and the value
     *  [WrappableLabel.optimizePrefWidth] computes once - from that same `expectedWidth`, and
     *  clamped to it. Laying an existing instance out again therefore cannot widen or narrow it -
     *  the Table would follow, it recomputes its columns from zero on every run, but the labels
     *  keep reporting the width they were built for. To change this width, build a new one. */
    val labelWidth: Float,
    val openCivilopedia: (String) -> Unit,
    /** Name of the pending popup alert this renders: a choice then resolves through [CivView.activateAlertAction].
     *  `null` for events without an alert (floating tutorial tasks) - there [onChoice] has to apply the choice itself. */
    val alertName: String? = null,
    val onChoice: (EventChoice) -> Unit
) : Table() {
    /** The [EventChoice.text]s actually rendered as buttons - the rest of [choiceTexts] (e.g. a fallback Close) is up to the caller */
    val renderedChoiceTexts: Set<String>

    //todo check generated translations

    init {
        defaults().fillX().center().pad(5f)

        if (event.text.isNotEmpty()) {
            add(WrappableLabel(event.text, labelWidth).apply {
                wrap = true
                setAlignment(Align.center)
                optimizePrefWidth()
            }).row()
        }
        if (event.civilopediaText.isNotEmpty()) {
            add(event.renderCivilopediaText(labelWidth, openCivilopedia)).row()
        }

        val choices = event.choices.filter { it.text in choiceTexts }
        renderedChoiceTexts = choices.map { it.text }.toSet()
        for (choice in choices) addChoice(choice)
    }

    private fun addChoice(choice: EventChoice) {
        addSeparator()

        val button = choice.text.toTextButton()
        button.onActivation {
            if (alertName != null) civView.activateAlertAction(alertName, choice.text)
            onChoice(choice)
        }
        val key = KeyCharAndCode.parse(choice.keyShortcut)
        if (key != KeyCharAndCode.UNKNOWN) {
            button.keyShortcuts.add(key)
            button.addTooltip(key)
        }
        add(button).row()

        val lines = (
            choice.civilopediaText.asSequence()
                + choice.uniqueObjects.filter { it.isTriggerable || it.type == UniqueType.Comment }
                    .filterNot { it.isHiddenToUsers() }
                    .map { FormattedLine(it) }
            ).asIterable()
        add(MarkupRenderer.render(lines, labelWidth, linkAction = openCivilopedia)).row()
    }
}
