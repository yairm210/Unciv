package com.unciv.ui.screens.worldscreen

import com.badlogic.gdx.graphics.g2d.Batch
import com.badlogic.gdx.scenes.scene2d.Stage
import com.badlogic.gdx.scenes.scene2d.ui.Table
import com.badlogic.gdx.utils.viewport.StretchViewport
import com.unciv.dev.FontDesktop
import com.unciv.logic.civilization.Civilization
import com.unciv.testing.GdxTestRunner
import com.unciv.testing.TestGame
import com.unciv.ui.components.fonts.Fonts
import com.unciv.ui.images.ImageGetter
import com.unciv.ui.screens.worldscreen.topbar.WorldScreenTopBar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`

@RunWith(GdxTestRunner::class)
class WorldScreenTopBarTest {
    @Test
    fun leftAttachmentFollowsTheCurrentNameOnTheFirstUpdate() {
        val game = TestGame()
        Fonts.fontImplementation = FontDesktop()
        ImageGetter.setNewRuleset(game.ruleset)
        val rome = game.addCiv(game.ruleset.nations.getValue("Rome"))
        val netherlands = game.addCiv(game.ruleset.nations.getValue("The Netherlands"))

        // Use a narrow stage so both civilizations need the side attachments.
        val stage = Stage(StretchViewport(600f, 800f), mock(Batch::class.java))
        val screen = mock(WorldScreen::class.java)
        `when`(screen.gameInfo).thenReturn(game.gameInfo)
        `when`(screen.stage).thenReturn(stage)
        val bar = WorldScreenTopBar(screen)
        stage.addActor(bar)
        val update = bar.javaClass.methods.single { it.name.startsWith("update$") }

        fun leftWidth(civ: Civilization): Float {
            `when`(screen.selectedCiv).thenReturn(civ)
            update.invoke(bar, civ)
            bar.validate()
            // The floating controls are direct children, outside the table's cells.
            for (control in bar.children.filterIsInstance<Table>()) control.validate()
            return bar.children.filterIsInstance<BackgroundActor>().minBy { it.x }.width
        }

        try {
            val shortWidth = leftWidth(rome)
            val longWidth = leftWidth(netherlands)
            val settledWidth = leftWidth(netherlands)
            val restoredWidth = leftWidth(rome)
            assertTrue("Expected wider attachment for The Netherlands ($settledWidth) than Rome ($shortWidth)", settledWidth > shortWidth)
            assertEquals("Returning to Rome should shrink the attachment immediately", shortWidth, restoredWidth, 0.01f)
            assertEquals("The first selection should already fit", settledWidth, longWidth, 0.01f)
        } finally {
            stage.dispose()
        }
    }
}
