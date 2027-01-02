package com.unciv.ui.screens.worldscreen

import com.badlogic.gdx.Input
import com.badlogic.gdx.graphics.g2d.Batch
import com.badlogic.gdx.utils.viewport.StretchViewport
import com.unciv.Constants
import com.unciv.UncivGame
import com.unciv.dev.FontDesktop
import com.unciv.logic.civilization.diplomacy.DiplomacyFlags
import com.unciv.logic.trade.Trade
import com.unciv.logic.trade.TradeOffer
import com.unciv.logic.trade.TradeOfferType
import com.unciv.logic.trade.TradeRequest
import com.unciv.testing.GdxTestRunner
import com.unciv.testing.TestGame
import com.unciv.ui.audio.MusicController
import com.unciv.ui.components.fonts.Fonts
import com.unciv.ui.components.input.installShortcutDispatcher
import com.unciv.ui.images.ImageGetter
import com.unciv.ui.screens.basescreen.BaseScreen
import com.unciv.ui.screens.basescreen.UncivStage
import com.unciv.ui.screens.worldscreen.status.NextTurnAction
import com.unciv.ui.screens.worldscreen.unit.AutoPlay
import com.unciv.view.GameView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Answers
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.mock

@RunWith(GdxTestRunner::class)
class TradePopupTest {
    @Test
    fun backDefersTheOfferUntilReviewedWithoutDecliningIt() {
        val game = TestGame()
        Fonts.fontImplementation = FontDesktop()
        ImageGetter.setNewRuleset(game.ruleset)
        UncivGame.Current.musicController = mock(MusicController::class.java)
        val player = game.addCiv(game.ruleset.nations.getValue("Rome"), isPlayer = true)
        val sender = game.addCiv(game.ruleset.nations.getValue("Greece"))
        game.addCity(player, game.getTile(0, 0))
        val diplomacy = sender.getDiplomacyManagerOrMeet(player)
        val trade = Trade()
        trade.ourOffers.add(TradeOffer(Constants.acceptEmbassy, TradeOfferType.Embassy, speed = game.gameInfo.speed))
        val request = TradeRequest(sender.civID, trade)
        player.tradeRequests.add(request)

        val stage = UncivStage(StretchViewport(1000f, 700f), mock(Batch::class.java))
        stage.installShortcutDispatcher { null }
        val screen = mock(WorldScreen::class.java, Answers.CALLS_REAL_METHODS)
        WorldScreen::class.java.getDeclaredField("viewingCiv").apply {
            isAccessible = true
            set(screen, player)
        }
        BaseScreen::class.java.getDeclaredField("stage").apply {
            isAccessible = true
            set(screen, stage)
        }
        doReturn(stage).`when`(screen).stage
        doReturn(game.gameInfo).`when`(screen).gameInfo
        doReturn(GameView(game.gameInfo, player)).`when`(screen).selectedGameView
        doReturn(mock(AutoPlay::class.java)).`when`(screen).autoPlay

        doReturn(true).`when`(screen).isPlayersTurn
        fun nextAction() = NextTurnAction.entries.first { it.isChoice(screen) }

        try {
            TradePopup(screen).open()
            // The button caches its action while the dialog is still open.
            val action = nextAction()
            assertTrue("Back should dismiss the offer", stage.keyDown(Input.Keys.BACK))
            assertTrue(stage.actors.isEmpty)
            assertSame(request, player.tradeRequests.single())
            assertFalse(diplomacy.hasFlag(DiplomacyFlags.DeclinedEmbassy))
            assertTrue(screen.shouldUpdate)

            doReturn(false).`when`(screen).isPlayersTurn
            assertEquals(NextTurnAction.Waiting, nextAction())
            doReturn(true).`when`(screen).failedUpload
            assertEquals(NextTurnAction.RetryUpload, nextAction())
            doReturn(false).`when`(screen).failedUpload
            doReturn(true).`when`(screen).isPlayersTurn

            assertEquals("Trade request", action.getText(screen))
            assertSame(action, nextAction())
            screen.shouldUpdate = false
            action.action(screen)
            assertTrue(action.isChoice(screen))
            assertTrue(screen.shouldUpdate)
            assertSame(request, player.tradeRequests.single())

            TradePopup(screen).open()
            assertTrue(stage.keyDown(Input.Keys.N))
            assertTrue(player.tradeRequests.isEmpty())
            assertFalse(action.isChoice(screen))
            assertTrue(diplomacy.hasFlag(DiplomacyFlags.DeclinedEmbassy))
        } finally {
            stage.dispose()
        }
    }
}
