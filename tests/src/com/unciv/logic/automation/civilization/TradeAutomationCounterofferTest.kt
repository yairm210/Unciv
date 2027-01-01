package com.unciv.logic.automation.civilization

import com.unciv.logic.trade.Trade
import com.unciv.logic.trade.TradeEvaluation
import com.unciv.logic.trade.TradeOffer
import com.unciv.logic.trade.TradeOfferType
import com.unciv.logic.trade.TradeRequest
import com.unciv.testing.BaseTestRunner
import com.unciv.testing.TestGame
import org.junit.Assert
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(BaseTestRunner::class)
class TradeAutomationCounterofferTest {

    private fun setupTradeScenario(dealDuration: Int, otherGold: Int, otherGpt: Int): TestGame {
        val testGame = TestGame()
        testGame.makeHexagonalMap(3)
        testGame.gameInfo.speed.dealDuration = dealDuration

        val seller = testGame.addCiv("Provides [2] [Silver]")
        val buyer = testGame.addCiv()
        testGame.addCity(seller, testGame.getTile(-2, 0))
        testGame.addCity(buyer, testGame.getTile(2, 0))
        seller.diplomacyFunctions.makeCivilizationsMeet(buyer)

        buyer.addGold(otherGold - buyer.gold)
        seller.updateStatsForNextTurn()
        buyer.updateStatsForNextTurn()
        buyer.stats.statsForNextTurn.gold = otherGpt.toFloat()

        val trade = Trade()
        trade.ourOffers.add(TradeOffer("Silver", TradeOfferType.Luxury_Resource, 1, testGame.gameInfo.speed))
        seller.tradeRequests.add(TradeRequest(buyer.civID, trade))
        return testGame
    }

    @Test
    fun `counteroffer handles non-multiple-of-5 deal duration without overcharging or exceeding treasury`() {
        val testGame = setupTradeScenario(dealDuration = 22, otherGold = 244, otherGpt = 10)
        val seller = testGame.gameInfo.civilizations[0]
        val buyer = testGame.gameInfo.civilizations[1]

        TradeAutomation.respondToTradeRequests(seller, tradeAndChangeState = true)

        Assert.assertEquals(1, buyer.tradeRequests.size)
        val counterTrade = buyer.tradeRequests.single().trade
        val evaluation = TradeEvaluation()
        Assert.assertTrue("Counteroffer should be valid for buyer", evaluation.isTradeValid(counterTrade, buyer, seller))
        Assert.assertTrue("Counteroffer should be acceptable to seller", evaluation.isTradeAcceptable(counterTrade.reverse(), seller, buyer))

        val goldAsk = counterTrade.ourOffers.firstOrNull { it.type == TradeOfferType.Gold }
        Assert.assertNotNull(goldAsk)
        Assert.assertTrue("Gold ask (${goldAsk!!.amount}) must not exceed buyer treasury (244)", goldAsk.amount <= 244)

        val gptAsk = counterTrade.ourOffers.firstOrNull { it.type == TradeOfferType.Gold_Per_Turn }
        Assert.assertNotNull(gptAsk)
        Assert.assertEquals(1, gptAsk!!.amount)
        Assert.assertEquals(232, goldAsk.amount)
    }

    @Test
    fun `counteroffer does not divide by zero when deal duration is 1`() {
        // With 10 GPT (worth 10 * 1 * 4 / 5 = 8) and 245 Gold against ~249 luxury cost,
        // deltaInOurFavor (~4) is smaller than 8 so GPT survives en-bloc removal and enters
        // the gold-trimming loop where 1 GPT has value 1 * 1 * 4 / 5 = 0.
        val testGame = setupTradeScenario(dealDuration = 1, otherGold = 245, otherGpt = 10)
        val seller = testGame.gameInfo.civilizations[0]
        val buyer = testGame.gameInfo.civilizations[1]

        TradeAutomation.respondToTradeRequests(seller, tradeAndChangeState = true)

        Assert.assertEquals(1, buyer.tradeRequests.size)
        val counterTrade = buyer.tradeRequests.single().trade
        val evaluation = TradeEvaluation()
        Assert.assertTrue(evaluation.isTradeValid(counterTrade, buyer, seller))
        Assert.assertTrue(evaluation.isTradeAcceptable(counterTrade.reverse(), seller, buyer))
    }
}
