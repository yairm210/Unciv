package com.unciv.ui.screens.devconsole

import com.badlogic.gdx.Input
import com.badlogic.gdx.scenes.scene2d.InputEvent
import com.badlogic.gdx.scenes.scene2d.InputListener
import com.badlogic.gdx.scenes.scene2d.Stage
import com.badlogic.gdx.scenes.scene2d.ui.Label
import com.unciv.models.metadata.GameSettings
import com.unciv.ui.components.extensions.scrollTo
import com.unciv.ui.components.input.KeyCharAndCode
import com.unciv.ui.components.input.keyShortcuts
import com.unciv.ui.components.input.onClick
import com.unciv.ui.images.ImageGetter
import com.unciv.ui.popups.Popup
import com.unciv.ui.screens.basescreen.BaseScreen

internal class DevConsoleHistory(
    private val settings: GameSettings,
) : Iterable<String> {

    @Suppress("ConstPropertyName")
    companion object {
        private const val maxHistorySize = 42

        fun DevConsolePopup.showHistory() {
            if (history.isEmpty()) return
            HistoryPopup(this, stageToShowOn)
        }

        fun migrateToTrimmed(settings: GameSettings) {
            val iter = settings.consoleCommandHistory.listIterator()
            for (entry in iter) {
                val trimmed = entry.trim()
                if (trimmed == entry) continue
                if (trimmed in settings.consoleCommandHistory)
                    iter.remove()
                else iter.set(trimmed)
            }
        }
    }

    init {
        migrateToTrimmed(settings)
    }

    private val entries: ArrayList<String> get() = settings.consoleCommandHistory
    private var current = entries.size

    fun isEmpty() = entries.isEmpty()

    fun add(text: String) {
        if (text.isBlank()) return
        val trimmed = text.trim()
        if (entries.isNotEmpty() && entries.last().equals(trimmed, true)) return
        if (entries.size >= maxHistorySize) {
            entries.removeAll { it.equals(trimmed, true) }
            if (entries.size >= maxHistorySize)
                entries.removeAt(0)
        }
        entries.add(trimmed)
        current = entries.size
        settings.save()
    }

    fun moveCurrent(delta: Int, absolute: Boolean): String? {
        if (entries.isEmpty()) return null
        current = if (absolute) delta else (current + delta).coerceIn(entries.indices)
        return entries[current]
    }

    override fun iterator() = entries.iterator()

    private class HistoryPopup(private val console: DevConsolePopup, stageToShowOn: Stage) : Popup(stageToShowOn) {
        private val labels = console.history.map { Label(" $it", skin) }
        private var selected = labels.lastIndex
        private val cellHeight: Float
        private val pageSize get() =
            getScrollPane()?.let { (it.height / cellHeight).toInt() - 1 }?.coerceAtLeast(3) ?: 8
        private val defaultStyle: Label.LabelStyle = skin.get(Label.LabelStyle::class.java)
        private val highlightStyle: Label.LabelStyle

        init {
            bottomTable.pad(5f)
            pad(10f).padBottom(0f)
            defaults().pad(0f)

            val highlightColor = BaseScreen.skin.getColor("color")
            highlightStyle = Label.LabelStyle(defaultStyle).apply {
                background = ImageGetter.getWhiteDotDrawable().tint(highlightColor)
            }
            val cellWidth = labels.maxOf { it.prefWidth } + 10f
            cellHeight = labels.maxOf { it.prefHeight } + 10f

            for ((index, label) in labels.withIndex()) {
                label.onClick {
                    console.navigateHistory(index, absolute = true)
                    close()
                }
                add(label).size(cellWidth, cellHeight).fill().row()
            }

            clickBehindToClose = true
            stageToShowOn.keyboardFocus = this
            if (console.screen.game.settings.forbidPopupClickBehindToClose) {
                addCloseButton()
            } else {
                keyShortcuts.add(KeyCharAndCode.BACK) { close() }
            }

            showListeners.add { highlight(selected) }
            closeListeners.add { stageToShowOn.keyboardFocus = console.textField }
            listeners.add(NavigationListener())

            open(true)
        }

        inner class NavigationListener : InputListener() {
            override fun keyDown(event: InputEvent, keycode: Int): Boolean {
                // let the shortcut dispatcher handle closing
                if (keycode == Input.Keys.ESCAPE || keycode == Input.Keys.BACK) return false
                when (keycode) {
                    Input.Keys.UP -> highlight(selected - 1)
                    Input.Keys.DOWN -> highlight(selected + 1)
                    Input.Keys.PAGE_UP -> highlight(selected - pageSize)
                    Input.Keys.PAGE_DOWN -> highlight(selected + pageSize)
                    Input.Keys.HOME -> highlight(0)
                    Input.Keys.END -> highlight(Int.MAX_VALUE)
                    Input.Keys.ENTER, Input.Keys.NUMPAD_ENTER -> choose(selected)
                }
                event.stop() // also blocks WASD panning
                return true
            }
        }

        private fun highlight(index: Int) {
            labels[selected].style = defaultStyle
            selected = index.coerceIn(labels.indices)
            val label = labels[selected]
            label.style = highlightStyle
            getScrollPane()?.scrollTo(label)
        }

        private fun choose(index: Int) {
            console.navigateHistory(index, absolute = true)
            close()
        }
    }
}
