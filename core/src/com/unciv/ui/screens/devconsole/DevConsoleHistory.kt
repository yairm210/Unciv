package com.unciv.ui.screens.devconsole

import com.badlogic.gdx.scenes.scene2d.Stage
import com.badlogic.gdx.scenes.scene2d.ui.Label
import com.unciv.models.metadata.GameSettings
import com.unciv.ui.components.input.KeyCharAndCode
import com.unciv.ui.components.input.keyShortcuts
import com.unciv.ui.components.input.onClick
import com.unciv.ui.popups.Popup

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
        init {
            for ((index, entry) in console.history.withIndex()) {
                val label = Label(entry, skin)
                label.onClick {
                    console.navigateHistory(index, absolute = true)
                    close()
                }
                add(label).row()
            }

            clickBehindToClose = true
            stageToShowOn.keyboardFocus = this
            if (console.screen.game.settings.forbidPopupClickBehindToClose) {
                addCloseButton()
            } else {
                keyShortcuts.add(KeyCharAndCode.BACK) { close() }

            showListeners.add {
                getScrollPane()?.run { scrollY = maxY }
            }
            closeListeners.add {
                stageToShowOn.keyboardFocus = console.textField
            }

            open(true)
        }
    }
}
