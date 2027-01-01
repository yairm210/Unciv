package com.unciv.view

import com.unciv.Constants
import com.unciv.logic.civilization.Civilization
import com.unciv.logic.civilization.diplomacy.DiplomacyFunctions.ResearchAgreementBlocker
import com.unciv.logic.trade.Trade
import com.unciv.logic.trade.TradeEvaluation
import com.unciv.logic.trade.TradeLogic
import com.unciv.logic.trade.TradeOfferType
import com.unciv.logic.trade.TradeOffersList
import com.unciv.logic.trade.TradeRequest
import com.unciv.models.ruleset.unique.UniqueType
import yairm210.purity.annotations.Readonly

/** View of a trade negotiation between [civ] (always the viewer's own civ) and [otherCiv].
 *  Always built fresh, same as [TradeLogic] itself - staged offers live in this instance only. */
class TradeView(private val civ: Civilization, private val otherCiv: Civilization, gameView: GameView) : OwnedView<Civilization>(civ, civ, gameView = gameView) {
    @Readonly internal override fun owner(): Civilization = civ

    private val tradeLogic = TradeLogic(civ, otherCiv)

    // Data retrieval - lists are the live mutable instances, callers may add/remove offers directly
    @Readonly fun ourAvailableOffers(): TradeOffersList = tradeLogic.ourAvailableOffers
    @Readonly fun theirAvailableOffers(): TradeOffersList = tradeLogic.theirAvailableOffers
    @Readonly fun ourStagedOffers(): TradeOffersList = tradeLogic.currentTrade.ourOffers
    @Readonly fun theirStagedOffers(): TradeOffersList = tradeLogic.currentTrade.theirOffers
    @Readonly fun hasPendingOfferFromUs(): Boolean =
        otherCiv.tradeRequests.any { it.requestingCiv == civ.civID }

    private val hasAgreementSource by lazy {
        civ.gameInfo.ruleset.allUniques().any { it.type == UniqueType.EnablesResearchAgreements }
    }

    @Readonly
    private fun hasStagedAgreement() = ourStagedOffers().any {
        it.type == TradeOfferType.Treaty && it.name == Constants.researchAgreement
    }

    /** Only for the available items. A staged treaty must remain removable even if funds change. */
    @Readonly
    fun getResearchAgreementRejection(): String? {
        if (!civ.isMajorCiv || !otherCiv.isMajorCiv) return null
        if (hasStagedAgreement()) return null
        // Don't invent a disabled treaty in rulesets without a way to unlock it.
        if (!civ.hasUnique(UniqueType.EnablesResearchAgreements)
            && !otherCiv.hasUnique(UniqueType.EnablesResearchAgreements) && !hasAgreementSource) return null
        return agreementRejection()
    }

    @Readonly
    fun getStagedAgreementRejection(): String? = if (hasStagedAgreement()) agreementRejection() else null

    @Readonly
    private fun agreementRejection(): String? {
        val diplomacy = civ.diplomacyFunctions
        return when (diplomacy.getResearchAgreementBlocker(otherCiv)) {
            ResearchAgreementBlocker.OurRequirements -> missingResearchRequirement(civ)
            ResearchAgreementBlocker.TheirRequirements -> missingResearchRequirement(otherCiv)
            ResearchAgreementBlocker.Embassies -> "Mutual embassies required"
            ResearchAgreementBlocker.Friendship -> "Declaration of Friendship required"
            ResearchAgreementBlocker.AlreadySigned -> "Research Agreement already active"
            null -> fundingRejection(diplomacy.getResearchAgreementCost(otherCiv))
        }
    }

    @Readonly
    private fun fundingRejection(cost: Int): String? {
        if (cost <= 0) return "Research Agreements require a positive cost"
        val missing = 2L * cost - civ.gold - otherCiv.gold
        if (missing > 0) return "[$missing] more Gold needed in total"

        val fromUs = ourStagedOffers().filter { it.type == TradeOfferType.Gold }.sumOf { it.amount.toLong() }
        val fromThem = theirStagedOffers().filter { it.type == TradeOfferType.Gold }.sumOf { it.amount.toLong() }
        // Only add an automatic transfer if the player hasn't specified one.
        if (fromUs == 0L && fromThem == 0L) return null
        if (civ.gold - fromUs + fromThem < cost || otherCiv.gold - fromThem + fromUs < cost)
            return "Adjust the Gold offer to cover the Research Agreement"
        return null
    }

    @Readonly
    private fun missingResearchRequirement(side: Civilization): String {
        if (side.tech.allTechsAreResearched())
            return "[${side.civName}] has no technologies left to research"
        val unlock = side.gameInfo.ruleset.technologies.values.singleOrNull {
            it.hasUnique(UniqueType.EnablesResearchAgreements)
        }
        if (unlock != null && !side.tech.isResearched(unlock.name))
            return "[${side.civName}] needs [${unlock.name}]"
        return "[${side.civName}] has not unlocked Research Agreements"
    }

    // Actions - staging
    fun setStagedTrade(trade: Trade): Boolean {
        tradeLogic.currentTrade.set(trade)
        return true
    }

    /** Restores a trade we already sent to [otherCiv] (if any) into staging, so it can be re-displayed or retracted. */
    fun tryLoadOurPendingOffer(): Boolean {
        val existing = otherCiv.tradeRequests.firstOrNull { it.requestingCiv == civ.civID } ?: return false
        tradeLogic.currentTrade.set(existing.trade.reverse())
        return true
    }

    /** Check the final offer before changing the staged trade or queuing a request. */
    private fun prepareResearchAgreement(): Boolean {
        if (agreementRejection() != null) return false
        val trade = tradeLogic.currentTrade.clone()
        val cost = civ.diplomacyFunctions.getResearchAgreementCost(otherCiv)
        if (trade.ourOffers.none { it.type == TradeOfferType.Gold } && trade.theirOffers.none { it.type == TradeOfferType.Gold }) {
            if (civ.gold < cost)
                trade.theirOffers.add(theirAvailableOffers().first { it.type == TradeOfferType.Gold }.copy(amount = cost - civ.gold))
            else if (otherCiv.gold < cost)
                trade.ourOffers.add(ourAvailableOffers().first { it.type == TradeOfferType.Gold }.copy(amount = cost - otherCiv.gold))
        }
        if (!TradeEvaluation().isTradeValid(trade, civ, otherCiv)) return false
        tradeLogic.currentTrade.set(trade)
        return true
    }

    // Actions - proposing
    fun tryProposeStagedTrade(): Boolean {
        if (tradeLogic.currentTrade.ourOffers.isEmpty() && tradeLogic.currentTrade.theirOffers.isEmpty()) return false
        if (hasStagedAgreement() && !prepareResearchAgreement()) return false
        otherCiv.tradeRequests.add(TradeRequest(civ.civID, tradeLogic.currentTrade.reverse()))
        civ.cache.updateCivResources()
        return true
    }

    fun tryRetractOffer(): Boolean {
        if (!hasPendingOfferFromUs()) return false
        otherCiv.tradeRequests.removeAll { it.requestingCiv == civ.civID }
        civ.cache.updateCivResources()
        return true
    }
}
