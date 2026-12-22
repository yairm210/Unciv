package com.unciv.app.desktop

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3ApplicationConfiguration
import com.badlogic.gdx.utils.Os
import com.badlogic.gdx.utils.SharedLibraryLoader
import com.sun.jna.platform.win32.Kernel32Util
import com.unciv.UncivGame
import com.unciv.utils.PlatformAccessibility
import java.lang.management.GarbageCollectorMXBean
import java.lang.management.ManagementFactory



class DesktopGame(config: Lwjgl3ApplicationConfiguration, override var customDataDirectory: String?) : UncivGame() {

    private var discordUpdater = DiscordUpdater()
    private val windowListener = UncivWindowListener()

    override val accessibility: PlatformAccessibility =
        if (SharedLibraryLoader.os == Os.Windows) WindowsAccessibility() else PlatformAccessibility.None

    init {
        config.setWindowListener(windowListener)

        discordUpdater.setOnUpdate {

            if (!isInitialized)
                return@setOnUpdate null

            val info = DiscordGameInfo()
            val game = gameInfo

            if (game != null) {
                info.gameTurn = game.turns
                info.gameLeader = game.getCurrentPlayerCivilization().nation.leaderName
                info.gameNation = game.getCurrentPlayerCivilization().nation.name
            }

            return@setOnUpdate info

        }

        discordUpdater.startUpdates()
    }

    override fun installAudioHooks() {
        (Gdx.app as HardenGdxAudio).installHooks(
            musicController.getAudioLoopCallback(),
            musicController.getAudioExceptionHandler()
        )
    }

    override fun notifyTurnStarted() {
        windowListener.turnStarted()
    }

    override fun dispose() {
        discordUpdater.stopUpdates()
        super.dispose()
    }

    override fun getSystemErrorMessage(errorCode: Int): String? {
        return try {
            if (System.getProperty("os.name")?.contains("Windows") == true)
                Kernel32Util.formatMessage(errorCode)
            else null
        } catch (_: Throwable) {
            null
        }
    }
}
