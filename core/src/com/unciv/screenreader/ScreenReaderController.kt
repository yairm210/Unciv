package com.unciv.screenreader

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.Input.Keys
import com.badlogic.gdx.InputAdapter
import com.badlogic.gdx.InputMultiplexer
import com.badlogic.gdx.InputProcessor
import com.badlogic.gdx.scenes.scene2d.Actor
import com.badlogic.gdx.scenes.scene2d.Group
import com.badlogic.gdx.scenes.scene2d.ui.TextField
import com.unciv.models.translations.tr
import com.unciv.ui.components.extensions.isAltKeyPressed
import com.unciv.ui.components.extensions.isShiftKeyPressed
import com.unciv.ui.screens.basescreen.BaseScreen
import kotlin.math.abs

/**
 *  Keyboard control and announcements for screen reader users.
 *
 *  Keys, only while [ScreenReader.enabled] - Unciv's own shortcuts keep working:
 *  - Tab / Shift+Tab: next / previous control
 *  - Enter: press it, or go to the next value of a dropdown or slider (Shift+Enter: the previous value)
 *  - Alt+R: read the whole screen or popup
 *
 *  Screen changes and popups are announced as they happen.
 */
object ScreenReaderController {
    private var screen: BaseScreen? = null
    /** The popup or screen the player was last told about */
    private var announcedRoot: Group? = null

    private const val screenTitleDuration = 1000L
    private var screenChangeTime = 0L

    private var focus: Actor? = null
    /** These find the same control again after a screen rebuilt its widgets: its label, its position, and how many there were */
    private var focusLabel: String? = null
    private var focusIndex = 0
    private var focusCount = 0

    /** To be called whenever the screen changes.
     *  @return The input processor to use, see [inputFor] */
    fun onScreenChanged(newScreen: BaseScreen): InputProcessor {
        screen = newScreen
        announcedRoot = newScreen.stage.root
        screenChangeTime = System.currentTimeMillis()
        clearFocus()
        if (ScreenReader.enabled) ScreenReader.say(ScreenReaderUi.screenTitle(newScreen))
        return inputFor(newScreen)
    }

    /** The screen's normal input with the screen reader keys in front */
    fun inputFor(screen: BaseScreen): InputProcessor = InputMultiplexer(keys, screen.stage)

    /** To be called every frame: notices when a screen reader is started, or a popup opens or closes. */
    fun onRender(screen: BaseScreen) {
        if (screen !== this.screen) return // e.g. rendered once more for a screenshot
        ScreenReader.checkScreenReader(::welcome)
        if (ScreenReader.enabled) announcePopupChange(screen)
    }

    private fun welcome() {
        val screen = screen ?: return
        announcedRoot = screen.stage.root
        ScreenReader.say(listOf(
            "Screen reader support is on".tr(),
            "Press Tab to go through the controls, Enter to use one, and Alt+R to read everything".tr(),
            ScreenReaderUi.screenTitle(screen)
        ).joinToString(". "))
    }

    private fun announcePopupChange(screen: BaseScreen) {
        val activeRoot = ScreenReaderUi.activeRoot(screen)
        if (activeRoot === announcedRoot) return
        announcedRoot = activeRoot
        clearFocus()
        if (activeRoot === screen.stage.root) {
            ScreenReader.say("Back to [${ScreenReaderUi.screenTitle(screen)}]".tr(hideIcons = true))
            return
        }
        // Some screens open a popup right away, that shouldn't cut off which screen it is
        val isNewScreen = System.currentTimeMillis() - screenChangeTime < screenTitleDuration
        ScreenReader.say(ScreenReaderUi.textInside(activeRoot), interrupt = !isNewScreen)
        // Popups asking for a name or number open with the text box already active
        val textField = screen.stage.keyboardFocus as? TextField ?: return
        ScreenReader.say(ScreenReaderUi.describe(textField).spokenText + ". " + ScreenReaderUi.typingHint(), interrupt = false)
    }

    //region Keys

    private val keys = object : InputAdapter() {
        override fun keyDown(keycode: Int): Boolean {
            if (!ScreenReader.enabled) return false
            val screen = screen ?: return false
            return handleKey(screen, keycode)
        }
    }

    private fun handleKey(screen: BaseScreen, keycode: Int): Boolean {
        val isTyping = screen.stage.keyboardFocus is TextField
        if (isTyping && keycode != Keys.TAB) return false

        val activeRoot = ScreenReaderUi.activeRoot(screen)
        when (keycode) {
            Keys.TAB -> {
                if (isTyping) screen.stage.keyboardFocus = null
                moveFocus(activeRoot, if (Gdx.input.isShiftKeyPressed()) -1 else 1)
            }
            Keys.ENTER, Keys.NUMPAD_ENTER -> {
                val oldTarget = focus
                val target = getFocus(activeRoot) ?: return false
                val before = ScreenReaderUi.describe(target)
                if (target !== oldTarget && before.label != focusLabel) {
                    // The screen rebuilt itself and has something else here now - never press what the player hasn't heard of
                    focusLabel = before.label
                    ScreenReader.focus(before)
                    return true
                }
                val result = ScreenReaderUi.press(target, backwards = Gdx.input.isShiftKeyPressed())
                ScreenReader.say(result ?: whatChanged(before, activeRoot))
            }
            Keys.R -> {
                if (!Gdx.input.isAltKeyPressed()) return false
                ScreenReader.say(ScreenReaderUi.textInside(activeRoot).ifEmpty { "Nothing to read here".tr() })
            }
            else -> return false
        }
        return true
    }

    /** What pressing a button did to that button. Empty if nothing, or if it led to another screen or popup, which gets announced. */
    private fun whatChanged(before: ScreenReaderNode, oldRoot: Group): String {
        val screen = screen ?: return ""
        if (ScreenReaderUi.activeRoot(screen) !== oldRoot) return ""
        val control = getFocus(oldRoot) ?: return ""
        val after = ScreenReaderUi.describe(control)
        focusLabel = after.label
        return when {
            after.label != before.label -> after.spokenText
            after.spokenState != before.spokenState -> after.spokenState
            else -> ""
        }
    }

    //endregion
    //region Focus

    private fun clearFocus() {
        focus = null
        focusLabel = null
    }

    /** The focused control if it's still there, or its replacement: many screens rebuild all widgets after a click. */
    private fun getFocus(activeRoot: Group): Actor? {
        focus?.takeIf { it.stage != null && it.isDescendantOf(activeRoot) }?.let { return it }
        val label = focusLabel ?: return null
        focus = findReplacement(ScreenReaderUi.focusableActors(activeRoot), label)
        return focus
    }

    private fun findReplacement(controls: List<Actor>, label: String): Actor? {
        if (controls.size == focusCount) return controls.getOrNull(focusIndex)
        val indexesWithSameLabel = controls.indices.filter { ScreenReaderUi.describe(controls[it]).label == label }
        val closestIndex = indexesWithSameLabel.minByOrNull { abs(it - focusIndex) } ?: return null
        return controls[closestIndex]
    }

    private fun moveFocus(activeRoot: Group, step: Int) {
        val controls = ScreenReaderUi.focusableActors(activeRoot)
        if (controls.isEmpty()) {
            ScreenReader.say("No controls here".tr())
            return
        }
        val current = controls.indexOf(getFocus(activeRoot))
        val target = when {
            current >= 0 -> current + step
            step > 0 -> 0
            else -> controls.lastIndex
        }
        val context = when {
            target < 0 -> "Bottom".tr() + ". "
            target > controls.lastIndex -> "Top".tr() + ". "
            else -> ""
        }
        focusIndex = target.mod(controls.size)
        focusCount = controls.size
        val control = controls[focusIndex]
        val node = ScreenReaderUi.describe(control)
        focus = control
        focusLabel = node.label
        ScreenReaderUi.scrollIntoView(control)
        ScreenReader.focus(node, context)
    }

    //endregion
}
