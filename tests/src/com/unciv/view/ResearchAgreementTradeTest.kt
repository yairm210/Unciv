package com.unciv.view

import com.unciv.Constants
import com.unciv.logic.civilization.diplomacy.DiplomacyFlags
import com.unciv.logic.civilization.diplomacy.DiplomaticModifiers
import com.unciv.logic.trade.TradeEvaluation
import com.unciv.logic.trade.TradeOfferType
import com.unciv.models.ruleset.unique.UniqueType
import com.unciv.testing.BaseTestRunner
import com.unciv.testing.TestGame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(BaseTestRunner::class)
class ResearchAgreementTradeTest {
    private val game = TestGame()
    private val player = game.addCiv(UniqueType.EnablesResearchAgreements.text)
    private val partner = game.addCiv(UniqueType.EnablesResearchAgreements.text)
    private val view = GameView(game.gameInfo, player)
    private val cost = player.diplomacyFunctions.getResearchAgreementCost(partner)

    @Before
    fun meet() {
        player.diplomacyFunctions.makeCivilizationsMeet(partner)
    }

    private fun trade() = view.civView.getTradeView(view.getForeignCivView(partner))

    private fun befriend() {
        for (dm in listOf(player.getDiplomacyManager(partner)!!, partner.getDiplomacyManager(player)!!)) {
            dm.setModifier(DiplomaticModifiers.SharedEmbassies, 1f)
            dm.setFlag(DiplomacyFlags.DeclarationOfFriendship, 30)
        }
    }

    @Test
    fun `missing technology names the civilization and the ruleset unlock`() {
        val locked = game.addCiv()
        player.diplomacyFunctions.makeCivilizationsMeet(locked)
        val trade = view.civView.getTradeView(view.getForeignCivView(locked))
        assertEquals("[${locked.civName}] needs [Education]", trade.getResearchAgreementRejection())
        assertTrue(trade.ourAvailableOffers().none { it.name == Constants.researchAgreement })
    }

    @Test
    fun `diplomatic requirements and an active agreement block a new offer`() {
        assertEquals("Mutual embassies required", trade().getResearchAgreementRejection())
        player.getDiplomacyManager(partner)!!.setModifier(DiplomaticModifiers.SharedEmbassies, 1f)
        assertEquals("Declaration of Friendship required", trade().getResearchAgreementRejection())
        befriend()
        partner.getDiplomacyManager(player)!!.setFlag(DiplomacyFlags.ResearchAgreement, 5)
        assertEquals("Research Agreement already active", trade().getResearchAgreementRejection())
        assertTrue(trade().ourAvailableOffers().none { it.name == Constants.researchAgreement })
    }

    @Test
    fun `one side can cover both shares down to the last gold`() {
        befriend()
        partner.addGold(2 * cost - 1)
        assertEquals("[1] more Gold needed in total", trade().getResearchAgreementRejection())
        partner.addGold(1)
        val trade = trade()
        assertNull(trade.getResearchAgreementRejection())
        val offer = trade.ourAvailableOffers().single { it.name == Constants.researchAgreement }
        trade.ourStagedOffers().add(offer.copy())
        partner.addGold(-1)
        assertNull(trade.getResearchAgreementRejection())
    }

    @Test
    fun `completed research is distinct from a missing unlock`() {
        player.tech.allTechsAreResearched = true
        assertEquals("[${player.civName}] has no technologies left to research", trade().getResearchAgreementRejection())
    }

    private fun TradeView.stageAgreement() {
        val agreement = ourAvailableOffers().single { it.name == Constants.researchAgreement }
        ourStagedOffers().add(agreement.copy())
        theirStagedOffers().add(agreement.copy())
    }

    private fun TradeView.offerGold(amount: Int, fromPlayer: Boolean) {
        val available = if (fromPlayer) ourAvailableOffers() else theirAvailableOffers()
        val staged = if (fromPlayer) ourStagedOffers() else theirStagedOffers()
        staged.add(available.single { it.type == TradeOfferType.Gold }.copy(amount = amount))
    }

    private fun assertValidProposal(trade: TradeView) {
        assertTrue(trade.tryProposeStagedTrade())
        val request = partner.tradeRequests.single()
        assertTrue(TradeEvaluation().isTradeValid(request.trade, partner, player))
        assertTrue(trade.tryRetractOffer())
    }

    @Test
    fun `explicit gold must leave both parties able to pay in either order`() {
        befriend()
        player.addGold(cost)
        partner.addGold(cost)
        for (fromPlayer in listOf(true, false)) {
            val goldFirst = trade()
            goldFirst.offerGold(10, fromPlayer)
            assertEquals("Adjust the Gold offer to cover the Research Agreement", goldFirst.getResearchAgreementRejection())
            assertValidProposal(goldFirst)

            val agreementFirst = trade()
            agreementFirst.stageAgreement()
            agreementFirst.offerGold(10, fromPlayer)
            assertFalse(agreementFirst.tryProposeStagedTrade())
            assertTrue(partner.tradeRequests.isEmpty())
            val staged = if (fromPlayer) agreementFirst.ourStagedOffers() else agreementFirst.theirStagedOffers()
            assertEquals(10, staged.single { it.type == TradeOfferType.Gold }.amount)
            agreementFirst.offerGold(10, !fromPlayer)
            assertValidProposal(agreementFirst)
        }
    }

    @Test
    fun `automatic funding creates a valid proposal in either direction`() {
        befriend()
        for (ourGold in listOf(0, cost, 2 * cost)) {
            player.addGold(ourGold - player.gold)
            partner.addGold(2 * cost - ourGold - partner.gold)
            val trade = trade()
            trade.stageAgreement()
            assertValidProposal(trade)
            val transfers = (trade.ourStagedOffers() + trade.theirStagedOffers()).filter { it.type == TradeOfferType.Gold }
            if (ourGold == cost) assertTrue(transfers.isEmpty())
            else assertEquals(cost, transfers.single().amount)
        }
    }

    @Test
    fun `a change in funds after staging cannot queue an invalid request`() {
        befriend()
        player.addGold(cost)
        partner.addGold(cost)
        val trade = trade()
        trade.stageAgreement()
        player.addGold(-1)
        assertFalse(trade.tryProposeStagedTrade())
        assertTrue(partner.tradeRequests.isEmpty())
        player.addGold(1)
        assertValidProposal(trade)
    }

    @Test
    fun `zero cost explains why the treaty is not tradable`() {
        befriend()
        val era = player.getEra()
        val originalCost = era.researchAgreementCost
        try {
            era.researchAgreementCost = 0
            assertEquals("Research Agreements require a positive cost", trade().getResearchAgreementRejection())
        } finally {
            era.researchAgreementCost = originalCost
        }
    }
}
