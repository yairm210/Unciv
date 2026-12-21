package com.unciv.access

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.Input.Keys
import com.badlogic.gdx.InputAdapter
import com.badlogic.gdx.InputMultiplexer
import com.badlogic.gdx.InputProcessor
import com.badlogic.gdx.scenes.scene2d.Actor
import com.badlogic.gdx.scenes.scene2d.Group
import com.badlogic.gdx.scenes.scene2d.ui.TextField
import com.badlogic.gdx.utils.Timer
import com.unciv.UncivGame
import com.unciv.models.translations.tr
import com.unciv.ui.screens.LoadingScreen
import com.unciv.ui.screens.basescreen.BaseScreen
import com.unciv.ui.screens.worldscreen.WorldScreen

/**
 * Keyboard control and automatic announcements for screen reader users.
 *
 * Keys (only while a screen reader is running, see [Access.enabled]):
 *   Tab / Shift+Tab   next / previous button, checkbox, dropdown, text field...
 *   Enter             press it (Shift+Enter goes backwards through a dropdown or slider)
 *   Alt+R             read the whole screen or popup
 *
 * Screen changes and popups are announced as they happen. Unciv's own keys keep working.
 */
object AccessController {

    private var screen: BaseScreen? = null
    private var focus: Actor? = null

    /** What the player last heard when focus moved, to find the same item again after a screen rebuilds. */
    private var focusText: String? = null

    /** Called by UncivGame whenever the screen changes. Returns the input processor to use. */
    fun onScreenChanged(newScreen: BaseScreen): InputProcessor {
        screen = newScreen
        lastPopupRoot = newScreen.stage.root
        focus = null
        startWatcher()
        Access.safely { announceScreen(newScreen) }
        return inputFor(newScreen)
    }

    /** The screen's input with the accessibility keys in front. For places that reset the input processor. */
    fun inputFor(screen: BaseScreen): InputProcessor = InputMultiplexer(keys, screen.stage)

    private fun announceScreen(screen: BaseScreen) {
        when (screen) {
            is LoadingScreen -> Access.say("Loading")
            is WorldScreen -> {
                val civ = screen.selectedGameView.civView
                Access.say("${civ.civName.tr()}, turn ${screen.gameInfo.turns + 1}. " + Access.hint("Press Tab.", ""))
            }
            else -> Access.say(AccessUi.screenTitle(screen) + ". " + Access.hint("Press Tab.", ""))
        }
    }

    // ----- Keys -----

    private val keys = object : InputAdapter() {
        override fun keyDown(keycode: Int): Boolean {
            if (!Access.enabled) return false
            val screen = screen ?: return false
            return Access.safely { handleKey(screen, keycode) } ?: false
        }
    }

    private fun shift() = Gdx.input.isKeyPressed(Keys.SHIFT_LEFT) || Gdx.input.isKeyPressed(Keys.SHIFT_RIGHT)
    private fun alt() = Gdx.input.isKeyPressed(Keys.ALT_LEFT) || Gdx.input.isKeyPressed(Keys.ALT_RIGHT)

    private fun handleKey(screen: BaseScreen, keycode: Int): Boolean {
        // While typing in a text box, only Tab (to leave it) is ours.
        val typing = screen.stage.keyboardFocus is TextField
        if (typing && keycode != Keys.TAB) return false

        val activeRoot = AccessUi.activeRoot(screen)
        if (alt() && keycode == Keys.R) {
            Access.say(AccessUi.textInside(activeRoot).ifEmpty { "Nothing to read" })
            return true
        }
        when (keycode) {
            Keys.TAB -> {
                if (typing) screen.stage.keyboardFocus = null
                moveFocus(screen, if (shift()) -1 else 1)
                return true
            }
            Keys.ENTER, Keys.NUMPAD_ENTER -> {
                val target = currentFocus(activeRoot) ?: return false
                AccessUi.press(target, backwards = shift())?.let { Access.say(it) }
                return true
            }
        }
        return false
    }

    /**
     * The focused item, if still on screen. Many screens rebuild their lists after a click,
     * which replaces every widget: then the item with the same words takes the focus over.
     */
    private fun currentFocus(activeRoot: Group): Actor? {
        focus?.takeIf { it.stage != null && isUnder(it, activeRoot) }?.let { return it }
        val text = focusText ?: return null
        val again = AccessUi.focusables(activeRoot).firstOrNull { AccessUi.describe(it) == text } ?: return null
        focus = again
        return again
    }

    private fun isUnder(actor: Actor, root: Group): Boolean {
        var a: Actor? = actor
        while (a != null) {
            if (a === root) return true
            a = a.parent
        }
        return false
    }

    private fun moveFocus(screen: BaseScreen, step: Int) {
        val activeRoot = AccessUi.activeRoot(screen)
        val items = AccessUi.focusables(activeRoot)
        if (items.isEmpty()) {
            Access.say("No buttons here")
            return
        }
        val current = currentFocus(activeRoot)?.let { items.indexOf(it) } ?: -1
        val next = when {
            current < 0 && step > 0 -> 0
            current < 0 -> items.lastIndex
            else -> (current + step + items.size) % items.size
        }
        val wrapped = current >= 0 && ((step > 0 && next < current) || (step < 0 && next > current))
        focus = items[next]
        focusText = AccessUi.describe(items[next])
        AccessUi.scrollIntoView(items[next])
        Access.say((if (wrapped) (if (step > 0) "Top. " else "Bottom. ") else "") + focusText)
    }

    // ----- Watcher: speaks changes the player didn't ask for, like a popup opening -----

    private var watcher: Timer.Task? = null
    private var lastPopupRoot: Group? = null
    private var ticks = 0

    private fun startWatcher() {
        if (watcher != null) return
        Access.updateEnabled()
        watcher = Timer.schedule(object : Timer.Task() {
            override fun run() {
                // A screen reader can start or stop any time: check every couple of seconds.
                if (++ticks % 8 == 0) Access.updateEnabled()
                if (!Access.enabled) return
                val screen = screen ?: return
                if (UncivGame.Current.screen !== screen) return
                Access.safely { watch(screen) }
            }
        }, 0.3f, 0.25f)
    }

    private fun watch(screen: BaseScreen) {
        // A popup opened or closed: read it, and start Tab from its first button.
        val activeRoot = AccessUi.activeRoot(screen)
        if (activeRoot === lastPopupRoot) return
        lastPopupRoot = activeRoot
        focus = null
        if (activeRoot !== screen.stage.root) {
            // A popup that opens in a text box (a name to enter): say so, and how to get out of it.
            val field = screen.stage.keyboardFocus as? TextField
            val hint = if (field != null) Access.hint(
                "The box has ${field.text.ifEmpty { "nothing" }}. Type, then Enter to confirm, or Tab for the buttons.",
                "Double-tap the box to type.")
                else Access.hint("Press Tab.", "")
            Access.say(AccessUi.textInside(activeRoot).ifEmpty { "Popup" } + ". " + hint)
        } else {
            Access.say("Closed. Back to " + AccessUi.screenTitle(screen))
        }
    }
}
