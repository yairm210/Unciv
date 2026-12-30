package com.unciv.logic.civilization

import com.unciv.UncivGame
import com.unciv.json.json
import com.unciv.testing.BaseTestRunner
import com.unciv.testing.TestGame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.lang.ref.WeakReference

@RunWith(BaseTestRunner::class)
class DiplomacyActionTest {

    private fun createClonedGameWithDiplomacyAction(): Pair<com.unciv.logic.GameInfo, WeakReference<com.unciv.logic.GameInfo>> {
        val testGame = TestGame().apply { makeHexagonalMap(1) }
        val civA = testGame.addCiv(testGame.ruleset.nations["Rome"]!!, isPlayer = true)
        val civB = testGame.addCiv(testGame.ruleset.nations["Egypt"]!!)
        civA.addNotification("Met neighbor", DiplomacyAction(civB), NotificationCategory.Diplomacy)
        val previousGameRef = WeakReference(testGame.gameInfo)
        val clonedGame = testGame.gameInfo.clone().also {
            it.setTransients()
            UncivGame.Current.gameInfo = it
        }
        return clonedGame to previousGameRef
    }

    @Test
    fun `DiplomacyAction does not retain a Civilization or previous GameInfo after clone`() {
        assertFalse(
            "DiplomacyAction must not hold a Civilization reference that pins past GameInfo instances",
            DiplomacyAction::class.java.declaredFields.any { Civilization::class.java.isAssignableFrom(it.type) }
        )

        val (clonedGame, previousGameRef) = createClonedGameWithDiplomacyAction()

        // Keep clonedGame live while forcing GC to verify the old GameInfo is collectible
        repeat(10) {
            if (previousGameRef.get() == null) return@repeat
            System.gc()
            Thread.sleep(20)
        }
        assertTrue(clonedGame.getCivilization("Rome").notifications.any { it.actions.any { a -> a is DiplomacyAction } })
        assertNull("Previous GameInfo should not be retained by cloned DiplomacyAction", previousGameRef.get())
    }

    @Test
    fun `DiplomacyAction preserves target civ ID and showTrade across JSON round-trip`() {
        val testGame = TestGame().apply { makeHexagonalMap(1) }
        val otherCiv = testGame.addCiv()
        val action = DiplomacyAction(otherCiv, showTrade = true)
        val notification = Notification("Trade", emptyArray(), listOf(action), NotificationCategory.Trade)

        val roundTripped = json().fromJson(Notification::class.java, json().toJson(notification))
        val deserialized = roundTripped.actions.single() as DiplomacyAction

        val civNameField = DiplomacyAction::class.java.getDeclaredField("otherCivName").apply { isAccessible = true }
        val showTradeField = DiplomacyAction::class.java.getDeclaredField("showTrade").apply { isAccessible = true }
        assertEquals(otherCiv.civID, civNameField.get(deserialized))
        assertEquals(true, showTradeField.get(deserialized))
    }
}
