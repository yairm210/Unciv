package com.unciv.logic

import com.unciv.Constants
import com.unciv.json.json
import com.unciv.logic.civilization.CivFlags
import com.unciv.logic.civilization.diplomacy.DiplomacyTurnManager.nextTurn
import com.unciv.logic.civilization.managers.TurnManager
import com.unciv.logic.trade.TradeLogic
import com.unciv.logic.trade.TradeOffer
import com.unciv.logic.trade.TradeOfferType
import com.unciv.testing.BaseTestRunner
import com.unciv.testing.TestGame
import org.junit.Assert
import org.junit.Test
import org.junit.runner.RunWith
import java.lang.reflect.Field
import java.lang.reflect.Modifier

@RunWith(BaseTestRunner::class)
class GameInfoCloneTests {

    /** Written by the save routine, not by game play - [GameInfo.clone] need not carry them. */
    private val notCloned = setOf("version", "checksum")

    /** Structured state with a `clone()` of its own (or shared by design): compared by serialized form only, not mutated here. */
    private val structured = setOf("civilizations", "barbarians", "religions", "internationalProjects", "tileMap", "gameParameters")

    private fun serializedFields(): List<Field> = GameInfo::class.java.declaredFields
        .filter { !Modifier.isStatic(it.modifiers) && !Modifier.isTransient(it.modifiers) && !it.isSynthetic }
        .onEach { it.isAccessible = true }

    /** A value that differs from the field's default, so a clone that forgets to copy it is detectable. */
    private fun distinctValue(field: Field, current: Any?): Any? = when {
        field.type == Int::class.javaPrimitiveType -> 4242
        field.type == Long::class.javaPrimitiveType -> 123_456_789_012L
        field.type == Boolean::class.javaPrimitiveType -> !(current as Boolean)
        field.type == String::class.java -> "changed ${field.name}"
        field.type == VictoryData::class.java -> VictoryData("someCiv", "someVictory", 7)
        field.type == HashMap::class.java && field.name == "diplomaticVictoryVotesCast" -> hashMapOf<String, String?>("a" to "b", "c" to null)
        field.type == ArrayList::class.java && field.name == "unitNamesTaken" -> arrayListOf("Some Name")
        else -> throw AssertionError(
            "GameInfo has a new serialized field '${field.name}' of type ${field.type.simpleName}: " +
                "make GameInfo.clone() copy it, then teach this test a distinct value for it (or list it as structured/notCloned)")
    }

    @Test
    fun cloneKeepsEverySerializedField() {
        val original = TestGame().gameInfo
        val fields = serializedFields()
        for (field in fields) {
            if (field.name in structured || field.name in notCloned) continue
            field.set(original, distinctValue(field, field.get(original)))
        }

        val clone = original.clone()

        val lost = fields.filter { it.name !in notCloned }
            .filter { json().toJson(it.get(original)) != json().toJson(it.get(clone)) }
            .map { it.name }
        Assert.assertEquals("GameInfo.clone() did not carry over", emptyList<String>(), lost)
    }

    @Test
    fun clearingTheVotesAlsoResetsTheProcessedFlag() {
        val game = TestGame()
        val civ = game.addCiv()
        val gameInfo = game.gameInfo
        gameInfo.diplomaticVictoryVotesCast[civ.civID] = null
        gameInfo.diplomaticVictoryVotesProcessed = true
        civ.addFlag(CivFlags.ShouldResetDiplomaticVotes.name, 1)

        TurnManager(civ).startTurn()

        Assert.assertTrue("votes should be cleared", gameInfo.diplomaticVictoryVotesCast.isEmpty())
        Assert.assertFalse("the next round's results must be processed again", gameInfo.diplomaticVictoryVotesProcessed)
    }

    @Test
    fun tradeTurnsPassedOnACloneLeaveTheOriginalAlone() {
        val game = TestGame().apply { makeHexagonalMap(1) }
        val a = game.addCiv(game.ruleset.nations["Rome"]!!, isPlayer = true)
        val b = game.addCiv(game.ruleset.nations["Egypt"]!!)
        a.diplomacyFunctions.makeCivilizationsMeet(b)
        val tradeLogic = TradeLogic(a, b)
        tradeLogic.currentTrade.ourOffers.add(TradeOffer(Constants.openBorders, TradeOfferType.Treaty, speed = game.gameInfo.speed))
        tradeLogic.currentTrade.theirOffers.add(TradeOffer("Gold per turn", TradeOfferType.Gold_Per_Turn, 3, game.gameInfo.speed))
        tradeLogic.acceptTrade()
        val original = game.gameInfo
        fun durations(gameInfo: GameInfo) = gameInfo.getCivilization(a.civID).getDiplomacyManager(b.civID)!!
            .trades.flatMap { it.ourOffers + it.theirOffers }.map { it.duration }
        val durationsBefore = durations(original)

        val clone = original.clone()
        clone.setTransients()
        clone.getCivilization(a.civID).getDiplomacyManager(b.civID)!!.nextTurn()

        Assert.assertEquals("the clone's trade should be a turn shorter", durationsBefore.map { it - 1 }, durations(clone))
        Assert.assertEquals("the original's trade should be unchanged", durationsBefore, durations(original))
    }
}
