package com.unciv.screenreader

import com.unciv.logic.map.HexCoord
import com.unciv.testing.GdxTestRunner
import com.unciv.testing.TestGame
import com.unciv.ui.objectdescriptions.TileDescription
import com.unciv.view.GameView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** What the [MapCursor] needs to know about the map */
@RunWith(GdxTestRunner::class)
class MapReadingTest {
    private val testGame = TestGame()

    @Before
    fun setUp() {
        testGame.makeHexagonalMap(1)
    }

    private fun getMap() = GameView(testGame.gameInfo, testGame.addCiv(), spectatorMode = true).tileMapView

    @Test
    fun neighborsLeadBackWhereTheyCameFrom() {
        val map = getMap()
        val center = map.getTile(testGame.getTile(HexCoord.Zero))
        for (clockPosition in listOf(2, 4, 6, 8, 10, 12)) {
            val neighbor = map.getClockPositionNeighbor(center, clockPosition)!!
            assertNotEquals(center.position(), neighbor.position())
            val oppositePosition = if (clockPosition > 6) clockPosition - 6 else clockPosition + 6
            assertEquals(center.position(), map.getClockPositionNeighbor(neighbor, oppositePosition)!!.position())
        }
    }

    @Test
    fun nothingIsBeyondTheEdge() {
        val map = getMap()
        val center = map.getTile(testGame.getTile(HexCoord.Zero))
        val top = map.getClockPositionNeighbor(center, 12)!!
        assertNull(map.getClockPositionNeighbor(top, 12))
    }

    @Test
    fun tileTextIsOneLine() {
        val civ = testGame.addCiv()
        val tile = testGame.setTileTerrainAndFeatures(HexCoord.Zero, "Grassland", "Forest")
        testGame.addUnit("Warrior", civ, tile)
        val text = TileDescription.getPlainText(GameView(testGame.gameInfo, civ, spectatorMode = true).getTile(tile))
        assertTrue(text, text.startsWith("Grassland, Forest, "))
        assertTrue(text, "Warrior" in text)
    }
}
