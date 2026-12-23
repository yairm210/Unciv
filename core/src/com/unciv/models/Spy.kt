package com.unciv.models

import com.unciv.Constants
import com.unciv.logic.IsPartOfGameInfoSerialization
import com.unciv.logic.city.City
import com.unciv.logic.civilization.*
import com.unciv.logic.civilization.diplomacy.DiplomacyFlags
import com.unciv.logic.civilization.diplomacy.DiplomaticModifiers
import com.unciv.logic.civilization.managers.EspionageManager
import com.unciv.logic.map.HexCoord
import com.unciv.models.ruleset.unique.Unique
import com.unciv.models.ruleset.unique.UniqueType
import yairm210.purity.annotations.Readonly
import kotlin.math.ceil
import kotlin.random.Random


enum class SpyAction(val displayString: String, val hasCountdownTurns: Boolean, val showTurns: Boolean, internal val isSetUp: Boolean, private val isDoingWork: Boolean = false) {
    None("None", false, false, false),
    Moving("Moving", true, true, false, true),
    EstablishNetwork("Establishing Network", true, true, false, true),
    Surveillance("Observing City", false, false, true),
    StealingTech("Stealing Tech", false, true, true, true),
    RiggingElections("Rigging Elections", false, true, true) {
        override fun isDoingWork(spy: Spy) = !spy.civInfo.isAtWarWith(spy.getCity().civ)
    },
    Coup("Coup", false, false, true, true),
    CounterIntelligence("Counter-intelligence", false, false, true) {
        override fun isDoingWork(spy: Spy) = spy.turnsRemainingForAction > 0
    },
    Dead("Dead", true, true, false),
    ;
    internal open fun isDoingWork(spy: Spy) = isDoingWork
}


class Spy private constructor() : IsPartOfGameInfoSerialization {
    lateinit var name: String
        private set
    var rank: Int = 1
        private set

    // `location == null` means that the spy is in its hideout
    private var location: HexCoord? = null

    var action = SpyAction.None
        private set

    var turnsRemainingForAction = 0
        private set
    private var progressTowardsStealingTech = 0

    @Transient
    lateinit var civInfo: Civilization
        private set

    @Transient
    private lateinit var espionageManager: EspionageManager

    @Transient
    private var city: City? = null

    constructor(name: String, rank:Int) : this() {
        this.name = name
        this.rank = rank
    }

    fun clone(): Spy {
        val toReturn = Spy(name, rank)
        toReturn.location = location
        toReturn.action = action
        toReturn.turnsRemainingForAction = turnsRemainingForAction
        toReturn.progressTowardsStealingTech = progressTowardsStealingTech
        return toReturn
    }

    fun setTransients(civInfo: Civilization) {
        this.civInfo = civInfo
        this.espionageManager = civInfo.espionageManager
    }

    fun setAction(newAction: SpyAction, turns: Int = 0) {
        assert(!newAction.hasCountdownTurns || turns > 0) // hasTurns==false but turns > 0 is allowed (CounterIntelligence), hasTurns==true and turns==0 is not.
        action = newAction
        turnsRemainingForAction = turns
    }

    fun endTurn() {
        if (action.hasCountdownTurns && --turnsRemainingForAction > 0) return
        when (action) {
            SpyAction.None -> return
            SpyAction.Moving -> {
                if (getCity().civ == civInfo)
                    // Your own cities are certainly familiar surroundings, so skip establishing a network
                    setAction(SpyAction.CounterIntelligence, 10)
                else
                    // Should depend on cultural familiarity level if that is ever implemented inter-civ
                    setAction(SpyAction.EstablishNetwork, 3)
            }
            SpyAction.EstablishNetwork -> {
                val city = getCity() // This should never throw an exception, as going to the hideout sets your action to None.
                if (city.civ.isCityState)
                    setAction(SpyAction.RiggingElections, (getCity().civ.flagsCountdown[CivFlags.TurnsTillCityStateElection.name] ?: 1) - 1)
                else if (city.civ == civInfo)
                    setAction(SpyAction.CounterIntelligence, 10)
                else
                    startStealingTech()
            }
            SpyAction.Surveillance -> {
                if (!getCity().civ.isMajorCiv) return
                if (canStealTech() != CanStealTech.Yes) return // nope
                setAction(SpyAction.StealingTech) // There are new techs to steal!
            }
            SpyAction.StealingTech -> {
                val canStealTechResult = canStealTech()
                if (canStealTechResult != CanStealTech.Yes){
                    setAction(SpyAction.Surveillance)
                    if (canStealTechResult == CanStealTech.NoTechsToSteal)
                        addNotification("Your spy [$name] cannot steal any more techs from [${getCity().civ}] as we've already researched all the technology they know!")
                    return
                }
                
                turnsRemainingForAction = incrementTechStealingProgress()
                if (turnsRemainingForAction == 0) stealTech()
            }
            SpyAction.RiggingElections -> {
                // No action done here
                // Handled in CityStateFunctions.nextTurnElections()
                // TODO: Once we remove support for the old flag system we can remove the null check
                // Our spies might update before the flag is created in the city-state
                turnsRemainingForAction = (getCity().civ.flagsCountdown[CivFlags.TurnsTillCityStateElection.name] ?: 0) - 1
            }
            SpyAction.Coup -> {
                initiateCoup()
            }
            SpyAction.Dead -> {
                val oldSpyName = name
                name = espionageManager.getSpyName()
                setAction(SpyAction.None)
                rank = espionageManager.getStartingSpyRank()
                addNotification("We have recruited a new spy name [$name] after [$oldSpyName] was killed.")
            }
            SpyAction.CounterIntelligence -> {
                // Counter intelligence spies don't do anything here
                // However the AI will want to keep track of how long a spy has been doing counter intelligence for
                // Once turnsRemainingForAction is <= 0 the spy won't be considered to be doing work any more
                --turnsRemainingForAction
                return
            }
        }
    }

    private fun startStealingTech() {
        progressTowardsStealingTech = 0
        setAction(SpyAction.StealingTech)
    }

    enum class CanStealTech {
        Yes,
        NoTechsToSteal,
        NoScienceInCity
    }
    
    @Readonly
    private fun canStealTech(): CanStealTech {
        val stealableTechs = espionageManager.getTechsToSteal(getCity().civ)
        if (stealableTechs.isEmpty()) return CanStealTech.NoTechsToSteal
        
        val cityScience = getCity().cityStats.currentCityStats.science
        if (cityScience <= 0f) return CanStealTech.NoScienceInCity
        
        return CanStealTech.Yes
    }
    
    /**
     * @return The number of turns left to steal the technology, note that this is a guess and may change.
     * A 0 means that we are ready to steal the technology. 
     */
    private fun incrementTechStealingProgress(): Int {
        assert(canStealTech() == CanStealTech.Yes)
        
        var progressThisTurn = getCity().cityStats.currentCityStats.science
        // 25% spy bonus for each level
        val rankTechStealModifier = rank * civInfo.gameInfo.ruleset.modOptions.constants.spyRankStealPercentBonus
        progressThisTurn *= (rankTechStealModifier + 75f) / 100f
        progressThisTurn *= getEfficiencyModifier().toFloat()
        progressTowardsStealingTech += progressThisTurn.toInt()
        
        val stealableTechs = espionageManager.getTechsToSteal(getCity().civ)
        var techStealCost = stealableTechs.maxOfOrNull { civInfo.gameInfo.ruleset.technologies[it]!!.cost }!!.toFloat()
        val techStealCostModifier = civInfo.gameInfo.ruleset.modOptions.constants.spyTechStealCostModifier //1.25f in Civ5 GlobalDefines.XML
        val techSpeedModifier = civInfo.gameInfo.speed.scienceCostModifier //Modify steal cost according to game speed
        techStealCost *= techStealCostModifier * techSpeedModifier
        
        val remainingCost = techStealCost - progressTowardsStealingTech

        if (remainingCost <= 0) return 0
        return ceil(remainingCost / progressThisTurn).toInt()
    }




    /**
     * Resolves a completed tech steal using Civ V's `CvPlayerEspionage::ProcessSpy` roll:
     * a random 0..299 roll, plus `(counterspyEffectiveRank - 1) * spyRankSkillPercentBonus` if a counterspy
     * is stationed in the city, scaled by `(100 + catchPercent) / 100`.
     *
     * - With a counterspy: `< 100` detected (unidentified), `< 200` identified, `>= 200` killed (no tech stolen).
     * - Without a counterspy: `< 100` undetected, `< 200` detected (unidentified), `>= 200` identified (never killed).
     */
    private fun stealTech() {
        val city = getCity()
        val otherCiv = city.civ
        val randomSeed = randomSeed()

        val stolenTech = espionageManager.getTechsToSteal(getCity().civ)
            .randomOrNull(Random(randomSeed)) // Could be improved to for example steal the most expensive tech or the tech that has the least progress as of yet

        val defendingSpy = city.civ.espionageManager.getSpyAssignedToCity(city)
        var catchPercent = 0
        city.forEachMatchingUnique(UniqueType.CounterIntelligenceEffectiveness, city.state, includeCivUniques = true) { unique ->
            if (city.matchesInFilter(unique.params[1]))
                catchPercent += unique.params[0].toInt()
        }
        civInfo.forEachMatchingUnique(UniqueType.EnemyCounterEffectiveness) { unique ->
            if (city.matchesInFilter(unique.params[1], civInfo))
                catchPercent += unique.params[0].toInt()
        }

        val rankBonus = civInfo.gameInfo.ruleset.modOptions.constants.spyRankSkillPercentBonus
        var roll = Random(randomSeed).nextInt(300)
        if (defendingSpy != null)
            roll += (defendingSpy.getEffectiveRank() - 1) * rankBonus
        roll = roll * (100 + catchPercent) / 100

        val killed = defendingSpy != null && roll >= 200
        val identified = if (defendingSpy != null) roll >= 100 else roll >= 200
        val detected = defendingSpy != null || roll >= 100

        val detectionString = when {
            killed -> "A spy from [${civInfo.civName}] was found and killed by [${defendingSpy.name}] trying to steal Technology in [$city]!"
            stolenTech == null -> null // Nothing to steal
            !detected -> null
            !identified -> "An unidentified spy stole the Technology [$stolenTech] from [$city]!"
            else -> "A spy from [${civInfo.civName}] stole the Technology [$stolenTech] from [$city]!"
        }
        if (detectionString != null)
            // Not using Spy.addNotification, shouldn't open the espionage screen
            otherCiv.addNotification(detectionString, city.location, NotificationCategory.Espionage, NotificationIcon.Spy)

        if (!killed && stolenTech != null) {
            civInfo.tech.addTechnology(stolenTech)
            addNotification("Your spy [$name] stole the Technology [$stolenTech] from [$city]!")
            levelUpSpy()
        }

        if (killed) {
            addNotification("Your spy [$name] was killed trying to steal Technology in [$city]!")
            defendingSpy.levelUpSpy()
            killSpy()
        } else startStealingTech()  // reset progress

        // Identified or killed: the victim knows who spied on them
        if (identified) demandToNotBeSpiedOn(otherCiv)
    }
    
    private fun demandToNotBeSpiedOn(otherCiv: Civilization) {
        val otherCivDiplomacyManager = otherCiv.getDiplomacyManager(civInfo)!!
        otherCivDiplomacyManager.addModifier(DiplomaticModifiers.SpiedOnUs, -15f)
        otherCivDiplomacyManager.setFlag(DiplomacyFlags.DiscoveredSpiesInOurCities, 30, true)
    }

    companion object {
        /** Civ V GlobalDefines ESPIONAGE_COUP_OTHER_PLAYERS_INFLUENCE_DROP */
        const val COUP_OTHERS_INFLUENCE_DROP = 20f
        /** Civ V CvPlayerEspionage::AttemptCoup: a failed plotter's influence becomes -10 */
        const val COUP_FAILURE_INFLUENCE = -10f

        /**
         * Applies Civ V `CvPlayerEspionage::AttemptCoup` influence changes on a successful coup:
         * the plotter and former ally swap influence, then every other major civ (including the former ally)
         * with positive influence loses [COUP_OTHERS_INFLUENCE_DROP], floored at 0.
         */
        fun applyCoupSuccessInfluence(cityState: Civilization, plotter: Civilization) {
            val allyCiv = cityState.allyCiv
            val ourInfluence = cityState.getDiplomacyManager(plotter)!!.getInfluence()
            val previousInfluence = if (allyCiv != null) cityState.getDiplomacyManager(allyCiv)!!.getInfluence() else 80f
            cityState.getDiplomacyManager(plotter)!!.setInfluence(previousInfluence)
            if (allyCiv != null) {
                cityState.getDiplomacyManagerOrMeet(allyCiv).setInfluence(ourInfluence)
            }
            for (civ in cityState.getKnownCivs().toList()) {
                if (civ == plotter || !civ.isMajorCiv) continue
                cityState.getDiplomacyManager(civ)?.reduceInfluence(COUP_OTHERS_INFLUENCE_DROP)
            }
            cityState.cityStateFunctions.updateAllyCivForCityState()
        }
    }

    @Readonly fun canDoCoup(): Boolean = getCityOrNull() != null && getCity().civ.isCityState && isSetUp()
            && getCity().civ.allyCiv != null && getCity().civ.allyCiv != civInfo

    /**
     * Initiates a coup if this spy's civ is not the ally of the city-state and the city-state has an ally.
     * The coup runs at the end of the civ's turn to prevent save-scumming in multiplayer.
     * On success, the plotter and former ally swap influence and all other major civs with positive influence lose 20 (floored at 0).
     * On failure, the plotter's influence is set to -10 and the spy is killed.
     */
    private fun initiateCoup() {
        if (!canDoCoup()) {
            // Maybe we are the new ally of the city-state
            // However we know that we are still in the city and it hasn't been conquered
            setAction(SpyAction.RiggingElections, 10)
            return
        }
        val cityState = getCity().civ
        val allyCiv = cityState.allyCiv

        val successChance = getCoupChanceOfSuccess(true)
        val randomValue = Random(randomSeed()).nextFloat()
        if (randomValue <= successChance) {
            // Success
            applyCoupSuccessInfluence(cityState, civInfo)

            civInfo.addNotification("Your spy [$name] successfully staged a coup in [${cityState.civName}]!", getCity().location,
                    NotificationCategory.Espionage, NotificationIcon.Spy, cityState.civName)
            if (allyCiv != null) {
                allyCiv.addNotification("A spy from [${civInfo.civName}] successfully staged a coup in our former ally [${cityState.civName}]!", getCity().location,
                        NotificationCategory.Espionage, civInfo.civName,  NotificationIcon.Spy, cityState.civName)
                allyCiv.getDiplomacyManagerOrMeet(civInfo).addModifier(DiplomaticModifiers.SpiedOnUs, -15f)
            }
            for (civ in cityState.getKnownCivsWithSpectators()) {
                if (civ == allyCiv || civ == civInfo) continue
                civ.addNotification("A spy from [${civInfo.civName}] successfully staged a coup in [${cityState.civName}]!", getCity().location,
                        NotificationCategory.Espionage, civInfo.civName,  NotificationIcon.Spy, cityState.civName)
            }
            setAction(SpyAction.RiggingElections, 10)

        } else {
            // Failure
            val spy = allyCiv?.espionageManager?.getSpyAssignedToCity(getCity())
            cityState.getDiplomacyManager(civInfo)!!.setInfluence(COUP_FAILURE_INFLUENCE)
            allyCiv?.addNotification("A spy from [${civInfo.civName}] failed to stage a coup in our ally [${cityState.civName}] and was killed!", getCity().location,
                    NotificationCategory.Espionage, civInfo.civName,  NotificationIcon.Spy, cityState.civName)
            allyCiv?.getDiplomacyManagerOrMeet(civInfo)?.addModifier(DiplomaticModifiers.SpiedOnUs, -10f)

            civInfo.addNotification("Our spy [$name] failed to stage a coup in [${cityState.civName}] and was killed!", getCity().location,
                    NotificationCategory.Espionage, civInfo.civName,  NotificationIcon.Spy, cityState.civName)

            killSpy()
            spy?.levelUpSpy() // Technically not in Civ V, but it's like the same thing as with counter-intelligence
        }
    }

    /**
     * Calculates the success chance of a coup in this city state.
     */
    @Readonly
    fun getCoupChanceOfSuccess(includeunknownFactors: Boolean): Float {
        val cityState = getCity().civ
        var successPercentage = 50f

        // Influence difference should always be a positive value
        var influenceDifference: Float = if (cityState.allyCiv != null)
            cityState.getDiplomacyManager(cityState.allyCiv!!)!!.getInfluence()
        else 60f
        influenceDifference -= cityState.getDiplomacyManager(civInfo)!!.getInfluence()
        successPercentage -= influenceDifference / 2f

        // If we are viewing the success chance we don't want to reveal that there is a defending spy
        val defendingSpy = if (includeunknownFactors) 
            cityState.allyCiv?.espionageManager?.getSpyAssignedToCity(getCity()) 
        else null

        val spyRanks = getSkillModifierPercent() - (defendingSpy?.getSkillModifierPercent() ?: 0)
        successPercentage += spyRanks / 2f // Each rank counts for 15%

        successPercentage = successPercentage.coerceIn(0f, 85f)
        return successPercentage / 100f
    }

    fun moveTo(city: City?) {
        if (city == null) { // Moving to spy hideout
            location = null
            this.city = null
            setAction(SpyAction.None)
            return
        }
        location = city.location
        this.city = city
        setAction(SpyAction.Moving, 1)
    }

    @Readonly
    private fun canDismissAgreementToNotSendSpies(city: City): Boolean {
        val otherCivDiplomacyManager = city.civ.getDiplomacyManager(civInfo) ?: return false
        val otherCiv = otherCivDiplomacyManager.civInfo
        
        val techSize = civInfo.gameInfo.ruleset.technologies.values.size.toFloat()
        val ourResearchTechSize = civInfo.tech.techsResearched.size.toFloat()
        val otherCivResearchTechSize =  otherCiv.tech.techsResearched.size.toFloat()
        
        val ourTechResearchLevel = (ourResearchTechSize/techSize)*100f
        val otherCivTechResearchLevel = (otherCivResearchTechSize/techSize)*100f
        return otherCivDiplomacyManager.hasFlag(DiplomacyFlags.AgreedToNotSendSpies) &&
                /*
                * if there is equal or more than 10% difference in tech, 
                * compare to the other civ in tech we the Ai will bypass the agreement
                * */
                otherCivTechResearchLevel <= ourTechResearchLevel + 10f
    }

    @Readonly
    fun canMoveTo(city: City): Boolean {
        if (canDismissAgreementToNotSendSpies(city)) return false
        if (getCityOrNull() == city) return true
        if (!city.getCenterTile().isExplored(civInfo)) return false
        return espionageManager.getSpyAssignedToCity(city) == null
    }

    @Readonly fun isSetUp() = action.isSetUp

    @Readonly fun isIdle() = action == SpyAction.None

    @Readonly fun isDoingWork() = action.isDoingWork(this)

    /** Returns the City this Spy is in, or `null` if it is in the hideout. */
    @Readonly @Suppress("purity") // it seems this also *updates*, hooray.
    fun getCityOrNull(): City? {
        if (location == null) return null
        if (city == null) city = civInfo.gameInfo.tileMap[location!!].getCity()
        return city
    }

    /** Non-null version of [getCityOrNull] for the frequent case it is known the spy cannot be in the hideout.
     *  @throws NullPointerException if the spy is in the hideout */
    @Readonly fun getCity(): City = getCityOrNull()!!

    @Readonly fun getLocationName() = getCityOrNull()?.name ?: Constants.spyHideout

    fun levelUpSpy(amount: Int = 1) {
        if (rank >= civInfo.gameInfo.ruleset.modOptions.constants.maxSpyRank) return
        val ranksToLevelUp = amount.coerceAtMost(civInfo.gameInfo.ruleset.modOptions.constants.maxSpyRank - rank)

        if (ranksToLevelUp == 1) addNotification("Your spy [$name] has leveled up!")
        else addNotification("Your spy [$name] has leveled up [$ranksToLevelUp] times!")
        rank += ranksToLevelUp
    }

    /**
     * Rank used for skill checks, including temporary bonuses from buildings for the current spy action.
     * Never exceeds [com.unciv.models.ModConstants.maxSpyRank]. Does not change the persisted [rank].
     */
    @Readonly
    fun getEffectiveRank(): Int {
        val maxRank = civInfo.gameInfo.ruleset.modOptions.constants.maxSpyRank
        var effective = rank
        val city = getCityOrNull() ?: return effective.coerceIn(1, maxRank)
        city.forEachMatchingUnique(UniqueType.CounterIntelligenceSpyRankBonus, city.state, includeCivUniques = true) { unique ->
            if (city.matchesFilter(unique.params[0], viewingCiv = civInfo) &&
                unique.params[2].equals(action.displayString, ignoreCase = true))
                effective += unique.params[1].toInt()
        }
        return effective.coerceIn(1, maxRank)
    }

    /** Modifier of the skill bonus of the spy by percent */
    @Readonly fun getSkillModifierPercent() =
        getEffectiveRank() * civInfo.gameInfo.ruleset.modOptions.constants.spyRankSkillPercentBonus

    /**
     * Gets a friendly and enemy efficiency uniques for the spy at the location
     * @return a value centered around 1.0 for the work efficiency of the spy, won't be negative
     */
    @Readonly
    fun getEfficiencyModifier(): Double {
        val friendlyUniques: Sequence<Unique>
        val enemyUniques: Sequence<Unique>
        val city = getCityOrNull()
        when {
            city == null -> {
                // Spy is in hideout - effectiveness won't matter
                friendlyUniques = civInfo.getMatchingUniques(UniqueType.SpyEffectiveness)
                enemyUniques = emptySequence()
            }
            city.civ == civInfo -> {
                // Spy is in our own city
                friendlyUniques = city.getMatchingUniques(UniqueType.SpyEffectiveness, city.state, includeCivUniques = true)
                enemyUniques = emptySequence()
            }
            else -> {
                // Spy is active in a foreign city
                friendlyUniques = civInfo.getMatchingUniques(UniqueType.SpyEffectiveness)
                enemyUniques = city.getMatchingUniques(UniqueType.EnemySpyEffectiveness, city.state, includeCivUniques = true)
            }
        }
        var totalEfficiency = 1.0
        totalEfficiency *= (100.0 + friendlyUniques
            .filter { city == null || city.matchesInFilter(it.params[1], civInfo) }
            .sumOf { it.params[0].toInt() }) / 100
        totalEfficiency *= (100.0 + enemyUniques
            .filter { city != null && city.matchesInFilter(it.params[1]) }
            .sumOf { it.params[0].toInt() }) / 100
        return totalEfficiency.coerceAtLeast(0.0)
    }

    private fun killSpy() {
        // We don't actually remove this spy object, we set them as dead and let them revive
        moveTo(null)
        setAction(SpyAction.Dead, 5)
        rank = 1
    }

    @Readonly fun isAlive(): Boolean = action != SpyAction.Dead

    /** Shorthand for [Civilization.addNotification] specialized for espionage - action, category and icon are always the same */
    fun addNotification(text: String) =
        civInfo.addNotification(text, EspionageAction.withLocation(location?.toHexCoord()), NotificationCategory.Espionage, NotificationIcon.Spy)

    /** Anti-save-scum: Deterministic random from city and turn
     *  @throws NullPointerException for spies in the hideout */
    @Readonly private fun randomSeed() = (getCity().run { location.x * location.y } + 123f * civInfo.gameInfo.turns).toInt() + name.hashCode()
}
