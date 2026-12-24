package com.unciv.ui.components.tilegroups.citybutton

import com.badlogic.gdx.scenes.scene2d.Group
import com.unciv.dev.FontDesktop
import com.unciv.logic.map.HexCoord
import com.unciv.models.tilesets.TileSetCache
import com.unciv.testing.GdxTestRunner
import com.unciv.testing.TestGame
import com.unciv.ui.components.fonts.Fonts
import com.unciv.ui.components.tilegroups.TileSetStrings
import com.unciv.ui.components.tilegroups.WorldTileGroup
import com.unciv.ui.images.ImageGetter
import com.unciv.ui.screens.basescreen.BaseScreen
import com.unciv.view.GameView
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(GdxTestRunner::class)
class CityButtonTest {

    /** #16287: with World Wrap, TileGroupMap moves a tile's actors a whole map width when the view
     *  crosses the edge. A city button moving up or down at that moment must keep that shift. */
    @Test
    fun movingTheButtonKeepsAWorldWrapShift() {
        val testGame = TestGame()
        Fonts.fontImplementation = FontDesktop()
        ImageGetter.setNewRuleset(testGame.ruleset)
        BaseScreen.setSkin()
        TileSetCache.loadTileSetConfigs()
        testGame.makeHexagonalMap(2)
        val civ = testGame.addCiv()
        val city = testGame.addCity(civ, testGame.getTile(HexCoord.Zero))
        val gameView = GameView(testGame.gameInfo, civ)
        val tileGroup = WorldTileGroup(gameView.tileMapView.getTile(city.getCenterTile()), TileSetStrings())

        // Like TileLayerCityButton: the button sits in a wrapper Group placed at the tile, and moves the wrapper
        val wrapper = Group().apply { setPosition(tileGroup.x, tileGroup.y) }
        val button = CityButton(gameView.getForeignCityView(city), tileGroup).apply { height = 50f }
        wrapper.addActor(button)
        val mapWidth = 1000f

        fun crossTheWorldWrapEdge() {
            wrapper.x += mapWidth
            tileGroup.x += mapWidth
        }

        button.moveButtonDown()
        wrapper.act(0.2f)
        crossTheWorldWrapEdge()
        wrapper.act(0.3f)
        wrapper.act(0f) // runs the action that marks the button as moved
        assertEquals(tileGroup.x, wrapper.x)
        assertEquals(tileGroup.y - button.height, wrapper.y, 0.01f)

        button.moveButtonUp()
        wrapper.act(0.2f)
        crossTheWorldWrapEdge()
        wrapper.act(0.3f)
        wrapper.act(0f)
        assertEquals(tileGroup.x, wrapper.x)
        assertEquals(tileGroup.y, wrapper.y, 0.01f)
    }
}
