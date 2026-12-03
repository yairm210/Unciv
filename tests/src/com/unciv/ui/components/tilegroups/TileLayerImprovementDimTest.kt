package com.unciv.ui.components.tilegroups

import com.unciv.dev.FontDesktop
import com.unciv.logic.map.HexCoord
import com.unciv.models.tilesets.TileSetCache
import com.unciv.testing.GdxTestRunner
import com.unciv.testing.TestGame
import com.unciv.ui.components.fonts.Fonts
import com.unciv.ui.images.ImageGetter
import com.unciv.view.GameView
import org.junit.Assert
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(GdxTestRunner::class)
class TileLayerImprovementDimTest {

    private lateinit var testGame: TestGame

    @Before
    fun setUp() {
        testGame = TestGame()
        Fonts.fontImplementation = FontDesktop()
        ImageGetter.setNewRuleset(testGame.ruleset)
        TileSetCache.loadTileSetConfigs()
    }

    @Test
    fun improvementIsUndimmedByTheNextUpdate() {
        testGame.makeHexagonalMap(2)
        val civ = testGame.addCiv()
        val tile = testGame.setTileTerrain(HexCoord(1, 0), "Grassland")
        tile.setImprovement("Farm")
        tile.setExplored(civ, true)

        val gameView = GameView(testGame.gameInfo, civ)
        val tileGroup = TileGroup(gameView.tileMapView.getTile(tile), TileSetStrings())
        tileGroup.update(gameView.civView)
        val icon = tileGroup.layerImprovement.improvementIcon
        Assert.assertNotNull(icon)
        Assert.assertEquals(1f, icon!!.color.a, 0f)

        tileGroup.layerImprovement.dimImprovement(true)
        Assert.assertEquals(0.5f, icon.color.a, 0f)

        tileGroup.update(gameView.civView)
        Assert.assertEquals(1f, tileGroup.layerImprovement.improvementIcon!!.color.a, 0f)
    }
}
