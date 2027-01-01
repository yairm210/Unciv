package com.unciv.logic.civilization

import com.unciv.Constants
import com.unciv.logic.IsPartOfGameInfoSerialization
import com.unciv.logic.battle.BattleUnitCapture
import com.unciv.logic.civilization.diplomacy.Demand
import com.unciv.logic.civilization.diplomacy.DiplomacyFlags
import com.unciv.logic.civilization.diplomacy.DiplomaticModifiers
import com.unciv.logic.civilization.diplomacy.WarType
import com.unciv.logic.civilization.NotificationCategory
import com.unciv.logic.civilization.NotificationIcon
import com.unciv.logic.map.HexCoord
import com.unciv.logic.map.mapunit.MapUnit
import com.unciv.models.ruleset.EventChoice
import com.unciv.models.ruleset.unique.GameContext
import com.unciv.models.ruleset.unique.UniqueType

enum class AlertType : IsPartOfGameInfoSerialization {
    Defeated {
        override fun getActions(popupAlert: PopupAlert, civ: Civilization) = mapOf("Farewell." to {})
        override val noActionRequired = true
    },
    WonderBuilt {
        override fun getActions(popupAlert: PopupAlert, civ: Civilization) = mapOf(Constants.close to {})
        override val noActionRequired = true
    },
    TechResearched {
        override fun getActions(popupAlert: PopupAlert, civ: Civilization) = mapOf(Constants.close to {})
        override val noActionRequired = true
    },
    WarDeclaration {
        override fun getActions(popupAlert: PopupAlert, civ: Civilization) = mapOf(
            "You'll pay for this!" to {},
            "Very well." to {}
        )
        override val noActionRequired = true
    },
    FirstContact {
        override fun getActions(popupAlert: PopupAlert, civ: Civilization): Map<String, () -> Unit> {
            val otherCiv = civ.gameInfo.getCivilization(popupAlert.value)
            return if (otherCiv.isCityState) mapOf("Excellent!" to {})
            else mapOf("A pleasure to meet you." to {})
        }
        override val noActionRequired = true
    },
    CityConquered {
        override fun getActions(popupAlert: PopupAlert, civ: Civilization): Map<String, () -> Unit> {
            val city = civ.gameInfo.getCities().first { it.id == popupAlert.value }
            val actions = mutableMapOf<String, () -> Unit>()
            if (civ.isOneCityChallenger()) {
                actions["Destroy"] = { city.destroyCity(overrideSafeties = true) }
            } else {
                val mayAnnex = !civ.hasUnique(UniqueType.MayNotAnnexCities)
                if (mayAnnex) {
                    actions["Annex"] = {
                        city.puppetCity(civ)
                        city.annexCity()
                    }
                }
                actions["Puppet"] = { city.puppetCity(civ) }
                if (city.canBeDestroyed(justCaptured = true)) {
                    actions["Raze"] = {
                        city.puppetCity(civ)
                        if (mayAnnex) city.annexCity()
                        city.isBeingRazed = true
                    }
                }
            }
            if (city.foundingCivObject != null && !civ.isAtWarWith(city.foundingCivObject!!)) {
                actions["Liberate (city returns to [${city.foundingCivObject!!.civName}])"] = {
                    city.liberateCity(civ)
                }
            }
            return actions.toMap()
        }
    },
    CityTraded {
        override fun getActions(popupAlert: PopupAlert, civ: Civilization): Map<String, () -> Unit> {
            val city = civ.gameInfo.getCities().first { it.id == popupAlert.value }
            val actions = mutableMapOf<String, () -> Unit>()
            if (city.foundingCivObject != null && !civ.isAtWarWith(city.foundingCivObject!!)) {
                actions["Liberate (city returns to [${city.foundingCivObject!!.civName}])"] = {
                    city.liberateCity(civ)
                }
            }
            actions["Keep it"] = {}
            return actions.toMap()
        }
    },
    BorderConflict {
        override fun getActions(popupAlert: PopupAlert, civ: Civilization) = mapOf(
            "Sorry." to {},
            "Never!" to {}
        )
        override val noActionRequired = true
    },
    TilesStolen {
        override fun getActions(popupAlert: PopupAlert, civ: Civilization) = mapOf(Constants.close to {})
        override val noActionRequired = true
    },

    DemandToStopSettlingCitiesNear {
        override fun getActions(popupAlert: PopupAlert, civ: Civilization) = demandActions(this, popupAlert, civ)
    },
    CitySettledNearOtherCivDespiteOurPromise {
        override fun getActions(popupAlert: PopupAlert, civ: Civilization) = mapOf("Very well." to {})
        override val noActionRequired = true
    },

    DemandToStopSpreadingReligion {
        override fun getActions(popupAlert: PopupAlert, civ: Civilization) = demandActions(this, popupAlert, civ)
    },
    ReligionSpreadDespiteOurPromise {
        override fun getActions(popupAlert: PopupAlert, civ: Civilization) = mapOf("Very well." to {})
        override val noActionRequired = true
    },

    DemandToStopSpyingOnUs {
        override fun getActions(popupAlert: PopupAlert, civ: Civilization) = demandActions(this, popupAlert, civ)
    },
    SpyingOnUsDespiteOurPromise {
        override fun getActions(popupAlert: PopupAlert, civ: Civilization) = mapOf("Very well." to {})
        override val noActionRequired = true
    },

    DemandToNotAttackUs {
        override fun getActions(popupAlert: PopupAlert, civ: Civilization) = demandActions(this, popupAlert, civ)
    },
    AttackedUsDespitePromise {
        override fun getActions(popupAlert: PopupAlert, civ: Civilization) = mapOf("Very well." to {})
        override val noActionRequired = true
    },

    AcceptingDemand {
        override fun getActions(popupAlert: PopupAlert, civ: Civilization) = mapOf("Very well." to {})
        override val noActionRequired = true
    },
    RejectingDemand {
        override fun getActions(popupAlert: PopupAlert, civ: Civilization) = mapOf(
            "You'll pay for this!" to {},
            "Very well." to {}
        )
        override val noActionRequired = true
    },

    GoldenAge {
        override fun getActions(popupAlert: PopupAlert, civ: Civilization) = mapOf(Constants.close to {})
        override val noActionRequired = true
    },
    DeclarationOfFriendship {
        override fun getActions(popupAlert: PopupAlert, civ: Civilization): Map<String, () -> Unit> {
            val otherCiv = civ.gameInfo.getCivilization(popupAlert.value)
            val diploManager = civ.getDiplomacyManager(otherCiv)!!
            return mapOf(
                "Declare Friendship ([${civ.gameInfo.speed.dealDuration}] turns)" to {
                    diploManager.signDeclarationOfFriendship()
                    otherCiv.addNotification("We have signed a Declaration of Friendship with [${civ.civName}]!",
                        NotificationCategory.Diplomacy, NotificationIcon.Diplomacy, civ.civName)
                },
                "We are not interested." to {
                    diploManager.otherCivDiplomacy().setFlag(DiplomacyFlags.DeclinedDeclarationOfFriendship, 20)
                    otherCiv.addNotification("[${civ.civName}] has denied our Declaration of Friendship!",
                        NotificationCategory.Diplomacy, NotificationIcon.Diplomacy, civ.civName)
                }
            )
        }
    },
    StartIntro {
        override fun getActions(popupAlert: PopupAlert, civ: Civilization) = mapOf("Let's begin!" to {})
        override val noActionRequired = true
    },
    DiplomaticMarriage {
        override fun getActions(popupAlert: PopupAlert, civ: Civilization): Map<String, () -> Unit> {
            val city = civ.gameInfo.getCities().first { it.id == popupAlert.value }
            val actions = mutableMapOf<String, () -> Unit>()
            if (civ.isOneCityChallenger()) {
                actions["Destroy"] = { city.destroyCity(overrideSafeties = true) }
            } else {
                val mayAnnex = !civ.hasUnique(UniqueType.MayNotAnnexCities)
                if (mayAnnex) {
                    actions["Annex"] = { city.annexCity() }
                }
                actions["Puppet"] = {
                    city.isPuppet = true
                    city.cityStats.update()
                }
            }
            return actions.toMap()
        }
    },
    BulliedProtectedMinor {
        override fun getActions(popupAlert: PopupAlert, civ: Civilization) = bulliedOrAttackedActions(popupAlert, civ, WarType.ProtectedCityStateWar)
    },
    AttackedProtectedMinor {
        override fun getActions(popupAlert: PopupAlert, civ: Civilization) = bulliedOrAttackedActions(popupAlert, civ, WarType.ProtectedCityStateWar)
    },
    AttackedAllyMinor {
        override fun getActions(popupAlert: PopupAlert, civ: Civilization) = bulliedOrAttackedActions(popupAlert, civ, WarType.AlliedCityStateWar)
    },
    RecapturedCivilian {
        override fun getActions(popupAlert: PopupAlert, civ: Civilization): Map<String, () -> Unit> {
            val position = HexCoord.fromString(popupAlert.value)
            val tile = civ.gameInfo.tileMap[position]
            val capturedUnit = tile.civilianUnit ?: return emptyMap()
            val originalOwner = capturedUnit.originalOwningCiv ?: return emptyMap()
            return mapOf(
                Constants.yes to {
                    val unitName = capturedUnit.baseUnit.name
                    capturedUnit.destroy()
                    val closestCity = originalOwner.cities.minByOrNull { it.getCenterTile().aerialDistanceTo(tile) }

                    if (closestCity != null) {
                        originalOwner.units.placeUnitNearTile(closestCity.location.toHexCoord(), unitName)
                    }

                    if (originalOwner.isCityState) {
                        originalOwner.getDiplomacyManagerOrMeet(civ).addInfluence(45f)
                    } else if (originalOwner.isMajorCiv) {
                        originalOwner.getDiplomacyManagerOrMeet(civ)
                            .setModifier(DiplomaticModifiers.ReturnedCapturedUnits, 20f)
                    }
                    val notificationSequence = sequence {
                        yield(LocationAction(tile.position))
                        if (closestCity != null)
                            yield(LocationAction(closestCity.location))
                        yield(DiplomacyAction(civ))
                        yield(CivilopediaAction("Tutorial/Barbarians"))
                    }
                    originalOwner.addNotification("Your captured [${unitName}] has been returned by [${civ.civName}]",
                        notificationSequence, NotificationCategory.Diplomacy, NotificationIcon.Trade, unitName, civ.civName)
                },
                Constants.no to {
                    BattleUnitCapture.captureOrConvertToWorker(capturedUnit, civ)
                }
            )
        }
    },
    GameHasBeenWon {
        override fun getActions(popupAlert: PopupAlert, civ: Civilization) = mapOf(
            "Victory status" to {},
            Constants.close to {}
        )
    },
    Event {
        /** One action per [EventChoice] still available, keyed by [EventChoice.text].
         *  TriggerEvent only queues this alert when at least one choice is available, but that can change before it is shown -
         *  with none left the alert offers no action and can be dismissed via [com.unciv.view.CivView.dismissAlert]. */
        override fun getActions(popupAlert: PopupAlert, civ: Civilization): Map<String, () -> Unit> {
            val unit = getEventUnit(popupAlert, civ)
            val choices = getEventChoices(popupAlert, civ) ?: return emptyMap()
            return choices.associate { choice -> choice.text to { choice.triggerChoice(civ, unit) } }
        }
    },

    Denounced {
        override fun getActions(popupAlert: PopupAlert, civ: Civilization): Map<String, () -> Unit> {
            val denouncer = civ.gameInfo.getCivilization(popupAlert.value)
            val diploManager = civ.getDiplomacyManager(denouncer)!!
            val actions = mutableMapOf<String, () -> Unit>()
            if (diploManager.canDeclareWar()) {
                actions["THIS MEANS WAR! (Declare war)"] = { diploManager.declareWar() }
            }
            actions["Very well."] = {}
            return actions.toMap()
        }
    };

    /** Returns the available responses to this alert as a map of button text to action callback. */
    abstract fun getActions(popupAlert: PopupAlert, civ: Civilization): Map<String, () -> Unit>

    /** `true` when all actions are pure dismissals (no state change), so clicking outside the popup can close it. */
    open val noActionRequired: Boolean get() = false

    companion object {
        private fun getEventUnit(popupAlert: PopupAlert, civ: Civilization): MapUnit? =
            parseEventValue(popupAlert.value).second?.let { civ.units.getUnitById(it) }

        /** The [EventChoice]s of an [Event] alert that are available to [civ] right now, `null` if the event is unknown or unavailable. */
        private fun getEventChoices(popupAlert: PopupAlert, civ: Civilization): Collection<EventChoice>? =
            civ.gameInfo.ruleset.events[parseEventValue(popupAlert.value).first]
                ?.getMatchingChoices(GameContext(civ, unit = getEventUnit(popupAlert, civ)))

        /** Splits the [Event] alert value "eventName" + (Constants.stringSplitCharacter + "unitId=1234")? into name and unit id.
         *  We explicitly specify that this is a unitId, to enable us to add other context info in the future - for example city id */
        fun parseEventValue(value: String): Pair<String, Int?> {
            val parts = value.split(Constants.stringSplitCharacter)
            val unitId = parts.drop(1).firstOrNull { it.startsWith("unitId=") }?.substringAfter("unitId=")?.toInt()
            return parts[0] to unitId
        }

        private fun demandActions(alertType: AlertType, popupAlert: PopupAlert, civ: Civilization): Map<String, () -> Unit> {
            val demand = Demand.entries.first { it.demandAlert == alertType }
            val otherCiv = civ.gameInfo.getCivilization(popupAlert.value)
            val diploManager = civ.getDiplomacyManager(otherCiv)!!
            return mapOf(
                demand.acceptDemandText to { diploManager.agreeToDemand(demand) },
                demand.refuseDemandText to {
                    diploManager.refuseDemand(demand)
                    if (demand == Demand.DoNotAttackUs) diploManager.declareWar()
                }
            )
        }

        private fun bulliedOrAttackedActions(popupAlert: PopupAlert, civ: Civilization, warType: WarType): Map<String, () -> Unit> {
            val involvedCivs = popupAlert.value.split('@')
            val bullyOrAttacker = civ.gameInfo.getCivilization(involvedCivs[0])
            val cityState = civ.gameInfo.getCivilization(involvedCivs[1])
            val diploManager = civ.getDiplomacyManager(bullyOrAttacker)!!
            val actions = mutableMapOf<String, () -> Unit>()
            if (!civ.isAtWarWith(bullyOrAttacker)) {
                actions["THIS MEANS WAR!"] = {
                    diploManager.declareWarForCityState(cityState, warType)
                }
            }
            actions["You'll pay for this!"] = { diploManager.sideWithCityState() }
            actions["Very well."] = {
                civ.addNotification("You have broken your Pledge to Protect [${cityState.civName}]!",
                    cityState.cityStateFunctions.getNotificationActions(), NotificationCategory.Diplomacy, cityState.civName)
                cityState.cityStateFunctions.removeProtectorCiv(civ, forced = true)
            }
            return actions.toMap()
        }
    }
}

class PopupAlert : IsPartOfGameInfoSerialization {
    lateinit var type: AlertType
    lateinit var value: String

    constructor(type: AlertType, value: String) {
        this.type = type
        this.value = value
    }

    constructor() // for json serialization
}
