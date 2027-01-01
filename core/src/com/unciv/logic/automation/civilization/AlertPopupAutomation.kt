package com.unciv.logic.automation.civilization

import com.unciv.logic.automation.Automation
import com.unciv.logic.automation.ThreatLevel
import com.unciv.logic.civilization.AlertType
import com.unciv.logic.civilization.diplomacy.Demand
import com.unciv.logic.civilization.diplomacy.RelationshipLevel
import com.unciv.view.CivView
import com.unciv.view.ForeignCivView
import com.unciv.view.PopupAlertView

/** AI automation for popup alerts — decides which action to take for each alert type. */
object AlertPopupAutomation {

    /** Responds to all pending popup alerts for [civView], activating or dismissing each one. */
    fun respondToPopupAlerts(civView: CivView) {
        for (alertView in civView.getPopupAlerts().toList()) {
            respondToAlert(civView, alertView)
        }
    }

    private fun respondToAlert(civView: CivView, alertView: PopupAlertView) {
        when (alertView.type) {
            // Actionable alerts — AI picks an action
            AlertType.CityConquered -> respondToCityConquered(civView, alertView)
            AlertType.CityTraded -> respondToCityTraded(civView, alertView)
            AlertType.DiplomaticMarriage -> respondToDiplomaticMarriage(civView, alertView)
            AlertType.DeclarationOfFriendship -> respondToDeclarationOfFriendship(civView, alertView)
            AlertType.Denounced -> respondToDenounced(civView, alertView)
            AlertType.BulliedProtectedMinor -> respondToBulliedOrAttackedMinor(civView, alertView)
            AlertType.AttackedProtectedMinor -> respondToBulliedOrAttackedMinor(civView, alertView)
            AlertType.AttackedAllyMinor -> respondToBulliedOrAttackedMinor(civView, alertView)
            AlertType.RecapturedCivilian -> respondToRecapturedCivilian(civView, alertView)
            AlertType.GameHasBeenWon -> respondToGameHasBeenWon(civView, alertView)
            AlertType.DemandToStopSettlingCitiesNear -> respondToDemand(civView, alertView, Demand.DoNotSettleNearUs)
            AlertType.DemandToStopSpreadingReligion -> respondToDemand(civView, alertView, Demand.DoNotSpreadReligion)
            AlertType.DemandToStopSpyingOnUs -> respondToDemand(civView, alertView, Demand.DontSpyOnUs)
            AlertType.DemandToNotAttackUs -> respondToDemand(civView, alertView, Demand.DoNotAttackUs)

            // noActionRequired alerts — just dismiss
            AlertType.Defeated,
            AlertType.WonderBuilt,
            AlertType.TechResearched,
            AlertType.WarDeclaration,
            AlertType.FirstContact,
            AlertType.BorderConflict,
            AlertType.TilesStolen,
            AlertType.CitySettledNearOtherCivDespiteOurPromise,
            AlertType.ReligionSpreadDespiteOurPromise,
            AlertType.SpyingOnUsDespiteOurPromise,
            AlertType.AttackedUsDespitePromise,
            AlertType.AcceptingDemand,
            AlertType.RejectingDemand,
            AlertType.GoldenAge,
            AlertType.StartIntro -> civView.dismissAlert(alertView.name)

            // Human-only (AI resolves events directly in TriggerEvent): take the first available choice
            // TODO: Perhaps TriggerEvent should add events to the queue also for AI, and make the choice here
            AlertType.Event ->
                alertView.actionNames.firstOrNull()
                    ?.let { civView.activateAlertAction(alertView.name, it) }
                    ?: civView.dismissAlert(alertView.name)
        }
    }

    private fun respondToDemand(civView: CivView, alertView: PopupAlertView, demand: Demand) {
        val demandingCivView = civView.gameView.getForeignCivView(alertView.value) ?: return
        if (demandingCivView.isDefeated()) return
        val diploView = demandingCivView.getDiplomacyManagerWith(civView)!!
        val shouldAccept = Automation.threatAssessment(civView, demandingCivView) >= ThreatLevel.High
            || diploView.isRelationshipLevelGE(RelationshipLevel.Ally)
        val actionName = if (shouldAccept) demand.acceptDemandText else demand.refuseDemandText
        civView.activateAlertAction(alertView.name, actionName)
    }

    private fun respondToDeclarationOfFriendship(civView: CivView, alertView: PopupAlertView) {
        val requestingCivView = civView.gameView.getForeignCivView(alertView.value) ?: return
        if (requestingCivView.isDefeated()) return
        val requestingCiv = requestingCivView.getCiv()
        val shouldAccept = civView.getCiv().diplomacyFunctions.canSignDeclarationOfFriendshipWith(requestingCiv)
            && DiplomacyAutomation.wantsToSignDeclarationOfFrienship(civView, requestingCiv)
        val actionName = if (shouldAccept) alertView.actionNames.first() else alertView.actionNames.last()
        civView.activateAlertAction(alertView.name, actionName)
    }

    private fun respondToCityConquered(civView: CivView, alertView: PopupAlertView) {
        // CityConquered only fires for human players — AI annexes/puppets directly in Battle.kt
        civView.dismissAlert(alertView.name)
    }

    private fun respondToCityTraded(civView: CivView, alertView: PopupAlertView) {
        // AI always keeps traded cities — "Keep it" is the passive action
        civView.activateAlertAction(alertView.name, alertView.actionNames.last())
    }

    private fun respondToDiplomaticMarriage(civView: CivView, alertView: PopupAlertView) {
        // AI puppets or annexes — prefer annex if allowed, else puppet
        val annexAction = alertView.actionNames.firstOrNull { it == "Annex" }
        civView.activateAlertAction(alertView.name, annexAction ?: alertView.actionNames.first())
    }

    private fun respondToDenounced(civView: CivView, alertView: PopupAlertView) {
        // AI doesn't declare war on denunciation — just acknowledge
        civView.activateAlertAction(alertView.name, "Very well.")
    }

    private fun respondToBulliedOrAttackedMinor(civView: CivView, alertView: PopupAlertView) {
        // AI sides with the city state without going to war — does not break protection pledge
        civView.activateAlertAction(alertView.name, "You'll pay for this!")
    }

    private fun respondToRecapturedCivilian(civView: CivView, alertView: PopupAlertView) {
        // AI keeps the captured civilian
        civView.activateAlertAction(alertView.name, "No")
    }

    private fun respondToGameHasBeenWon(civView: CivView, alertView: PopupAlertView) {
        // AI just closes the popup
        civView.activateAlertAction(alertView.name, alertView.actionNames.last())
    }
}
