package com.unciv.view

import com.unciv.testing.BaseTestRunner
import com.unciv.testing.TestGame
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(BaseTestRunner::class)
class BorderViewTest {
    private val game = TestGame().apply { makeHexagonalMap(3) }
    private val viewer = game.addCiv()
    private val owner = game.addCiv()
    private val view = GameView(game.gameInfo, viewer)

    @Test
    fun ownedTilesReuseTheOwnerViewWithinOnePerspective() {
        val center = game.getTile(0, 0)
        game.addCity(owner, center)
        val tile = view.getTile(center)
        val ownerView = view.getForeignCivView(owner)
        assertSame(ownerView, tile.getOwner())
        assertSame(ownerView, view.getTile(center.neighbors.first()).getOwner())
        assertNotSame(ownerView, GameView(game.gameInfo, owner).getTile(center).getOwner())
    }

    @Test
    fun sharedNeighborUsesCachedTileOnlyWhileExplored() {
        val center = game.getTile(0, 0)
        val neighbor = center.neighbors.first()
        val shared = center.neighbors.first { it in neighbor.neighbors }
        shared.setExplored(viewer, true)
        val centerView = view.getTile(center)
        val neighborView = view.getTile(neighbor)
        fun sharedNeighbors() = listOf(
            view.tileMapView.getLeftSharedNeighbor(centerView, neighborView),
            view.tileMapView.getRightSharedNeighbor(centerView, neighborView)
        ).filterNotNull()

        assertSame(view.getTile(shared), sharedNeighbors().single())
        shared.setExplored(viewer, false)
        assertNull(sharedNeighbors().firstOrNull())
    }
}
