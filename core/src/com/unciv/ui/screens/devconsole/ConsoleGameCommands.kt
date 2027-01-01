package com.unciv.ui.screens.devconsole

import com.unciv.Constants
import com.unciv.UncivGame
import com.unciv.logic.GameInfo
import com.unciv.logic.civilization.Civilization
import com.unciv.ui.popups.ConfirmPopup
import com.unciv.ui.popups.Popup
import com.unciv.ui.screens.savescreens.SaveGameScreen
import com.unciv.ui.screens.worldscreen.WorldScreen
import com.unciv.utils.Concurrency

internal class ConsoleGameCommands : ConsoleCommandNode {
    override val subcommands = hashMapOf<String, ConsoleCommand>(
        "setdifficulty" to ConsoleAction("game setdifficulty <difficulty>") { console, params ->
            val difficulty = params[0].findOrNull(console.gameInfo.ruleset.difficulties.values)
                ?: throw ConsoleErrorException("Unrecognized difficulty")
            console.gameInfo.difficulty = difficulty.name
            console.gameInfo.setTransients()
            DevConsoleResponse.OK
        },

        "setturn" to ConsoleAction("game setturn <nonNegativeAmount>") { console, params ->
            val turn = params[0].toInt()
            console.gameInfo.turns = turn
            console.gameInfo.setTransients()
            DevConsoleResponse.OK
        },

        "add-spectator" to ConsoleAction("game add-spectator") { console, _ ->
            val existingSpectator = console.gameInfo.getSpectatorOrNull()
            if (existingSpectator != null) throw ConsoleErrorException("Spectator already exists")
            console.gameInfo.getSpectator("")
            DevConsoleResponse.OK
        },

        "remove-spectator" to ConsoleAction("game remove-spectator") { console, _ ->
            val existingSpectator = console.gameInfo.getSpectatorOrNull()
                ?: throw ConsoleErrorException("No Spectator in this game")
            ConfirmPopup(console.screen, "Warning: This needs to save and reload an autosave", "Do it anyway") {
                doRemoveSpectator(console, existingSpectator)
            }.open(true)
            DevConsoleResponse.OK
        },
    )

    /** Similar to [GameInfo.getSpectator], but for single player only (no player id check), and won't automatically add one */
    private fun GameInfo.getSpectatorOrNull() = civilizations.firstOrNull { it.nation.isSpectator }

    private fun doRemoveSpectator(console: DevConsolePopup, existingSpectator: Civilization) {
        val app = UncivGame.Current
        val game = console.gameInfo
        fun stillPlaying() = UncivGame.Current === app && app.gameInfo === game &&
            app.getWorldScreenIfActive() === console.screen
        if (!stillPlaying()) return

        // Keep the live game intact if the save fails or the player navigates away.
        val snapshot = game.clone()
        if (game.currentPlayerCiv == existingSpectator) snapshot.currentPlayer = ""
        snapshot.civilizations.removeAll { it.civName == existingSpectator.civName }
        for (civ in snapshot.civilizations)
            civ.diplomacy.remove(Constants.spectator)

        val autosaves = app.files.autosaves
        val save = autosaves.saveAndReloadForDevConsole(snapshot)
        val saving = Popup(console.screen).apply {
            addGoodSizedLabel(SaveGameScreen.savingText)
            open(true)
        }
        Concurrency.runOnGLThread {
            val newGame = try {
                save.await()
            } finally {
                saving.close()
            }
            if (!stillPlaying() || autosaves.autoSaveJob !== save) return@runOnGLThread
            app.removeScreensOfType(WorldScreen::class)
            app.loadGame(newGame, callFromLoadScreen = true)
        }
    }
}
