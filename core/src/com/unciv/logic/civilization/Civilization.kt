package com.unciv.logic.civilization

import com.unciv.Constants
import com.unciv.UncivGame
import com.unciv.json.LastSeenImprovement
import com.unciv.logic.*
import com.unciv.logic.automation.unit.WorkerAutomation
import com.unciv.logic.city.City
import com.unciv.logic.city.managers.CityFounder
import com.unciv.logic.civilization.diplomacy.*
import com.unciv.logic.civilization.managers.*
import com.unciv.logic.civilization.transients.CivInfoStatsForNextTurn
import com.unciv.logic.civilization.transients.CivInfoTransientCache
import com.unciv.logic.map.HexCoord
import com.unciv.logic.map.mapunit.MapUnit
import com.unciv.logic.map.tile.Tile
import com.unciv.logic.trade.TradeRequest
import com.unciv.models.Counter
import com.unciv.models.metadata.GameParameters
import com.unciv.models.ruleset.Building
import com.unciv.models.ruleset.Building.BuildingType
import com.unciv.models.ruleset.Policy
import com.unciv.models.ruleset.nation.CityStateType
import com.unciv.models.ruleset.nation.Difficulty
import com.unciv.models.ruleset.nation.Nation
import com.unciv.models.ruleset.nation.Personality
import com.unciv.models.ruleset.tech.Era
import com.unciv.models.ruleset.tile.ResourceSupplyList
import com.unciv.models.ruleset.tile.TileImprovement
import com.unciv.models.ruleset.tile.TileResource
import com.unciv.models.ruleset.unique.*
import com.unciv.models.ruleset.unit.BaseUnit
import com.unciv.models.stats.GameResource
import com.unciv.models.stats.Stat
import com.unciv.models.stats.Stats
import com.unciv.models.stats.SubStat
import com.unciv.models.translations.tr
import com.unciv.ui.components.extensions.toPercent
import com.unciv.ui.screens.victoryscreen.RankingType
import org.jetbrains.annotations.VisibleForTesting
import yairm210.purity.annotations.Cache
import yairm210.purity.annotations.Readonly
import kotlin.contracts.ExperimentalContracts
import kotlin.contracts.contract
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt
import com.unciv.logic.automation.Timers.Companion.timeThis
import com.unciv.logic.civilization.managers.quests.QuestManager
import kotlin.sequences.filter
import kotlin.text.toFloat

enum class Proximity : IsPartOfGameInfoSerialization {
    None, // ie no cities
    Neighbors,
    Close,
    Far,
    Distant
}

class Civilization : IsPartOfGameInfoSerialization {

    @Transient
    private var workerAutomationCache: WorkerAutomation? = null
    /** Returns an instance of WorkerAutomation valid for the duration of the current turn
     * This instance carries cached data common for all Workers of this civ */
    fun getWorkerAutomation(): WorkerAutomation {
        val currentTurn = gameInfo.turns
        if (workerAutomationCache == null || workerAutomationCache!!.cachedForTurn != currentTurn)
            workerAutomationCache = WorkerAutomation(this, currentTurn)
        return workerAutomationCache!!
    }

    @Transient
    lateinit var gameInfo: GameInfo

    /** Context for [UniqueType.StartBias] during map gen / start placement.
     *  Passes [GameInfo] only — never this [Civilization], which may be only partially initialized.
     *  Conditionals that need tiles/cities/units are therefore unsupported here.
     */
    @Readonly
    fun getGameContextForStartBias() =
        if (this::gameInfo.isInitialized) GameContext(gameInfo = gameInfo)
        else GameContext.IgnoreConditionals

    @Transient
    lateinit var nation: Nation
        private set

    // Constant per nation, cached by setNationTransient()
    @Transient
    var isMajorCiv = false
        private set
    @Transient
    var isMinorCiv = false
        private set
    @Transient
    var isCityState = false
        private set
    @Transient
    var isBarbarian = false
        private set
    @Transient
    var isSpectator = false
        private set
    
    @Transient
    var state = GameContext.EmptyState

    @Transient
    val units = UnitManager(this)

    @Transient
    var diplomacyFunctions = DiplomacyFunctions(this)

    @Transient
    var viewableTiles = setOf<Tile>()

    /** For each tile some detector unit of ours can see, the unit filters ([UniqueType.CanSeeInvisibleUnits])
     *  it could detect there - independent of what (if anything) currently occupies the tile. */
    @Transient
    var viewableInvisibleUnitsTiles = mapOf<Tile, Set<String>>()

    /** This is for performance since every movement calculation depends on this, see MapUnit comment */
    @Transient
    var hasActiveEnemyMovementPenalty = false

    /** Same as above variable */
    @Transient
    var enemyMovementPenaltyUniques: Sequence<Unique>? = null

    @Transient
    var detailedCivResources = ResourceSupplyList()

    @Transient
    var summarizedCivResourceSupply = ResourceSupplyList()
    
    @Transient
    var civResourcesUniqueMap = UniqueMap()

    @Transient
    val cityStateFunctions = CityStateFunctions(this)

    @Transient
    var passThroughImpassableUnlocked = false   // Cached Boolean equal to passableImpassables.isNotEmpty()

    @Transient
    var neutralRoads = HashSet<HexCoord>()

    val modConstants get() = gameInfo.ruleset.modOptions.constants

    var playerType = PlayerType.AI

    /** Used in online multiplayer for human players */
    var playerId = ""
    /** Used in online multiplayer, if a player exceed this time to complete their turn, others can force them to resign*/
    var playerMinutesBeforeForceResign = 3 * 24 * 60
    /** Total number of minutes spent on their turn. Recorded at the end of each turn. */
    var totalTurnTimeSeconds = 0
    /** To calculate average turn time, we only count turns when controlled by a human. Additionally, offers backward compatibility. */
    var turnsPlayedAsHuman = 0
    var lastTurnProcessedWithVersion: Version? = null
    
    /** The Civ's gold reserves. Public get, private set - please use [addGold] method to modify. */
    var gold = 0
        private set

    /** The Civ's name
     *
     *  - must always be equal to Nation.name (except in the unit test code, where only local consistency is needed)
     *  - Displayed and translated as-is
     */
    var civName = ""
        private set
    /** The Civ's json key
     *
     *  - is currently defaulted to Nation.name (except in the unit test code, where only local consistency is needed)
     *  - used as uniquely identifying key, so no two players can have the same id
     */
    var civID = ""

    var tech = TechManager()
    var policies = PolicyManager()
    var civConstructions = CivConstructions()
    var questManager = QuestManager()
    var religionManager = ReligionManager()
    var goldenAges = GoldenAgeManager()
    var greatPeople = GreatPersonManager()
    var espionageManager = EspionageManager()
    var victoryManager = VictoryManager()
    var ruinsManager = RuinsManager()
    var diplomacy = HashMap<String, DiplomacyManager>()
    var proximity = HashMap<String, Proximity>()
    val popupAlerts = ArrayList<PopupAlert>()
    /**Serialization field for [allyCiv]. Is equivalent to ``allyCiv.civName``*/
    private var allyCivName: String? = null
    var naturalWonders = ArrayList<String>()

    var notifications = ArrayList<Notification>()
    var notificationCountAtStartTurn: Int? = null  // Used by NotificationsOverviewTable to highlight new entries

    var notificationsLog = ArrayList<NotificationsLog>()
    class NotificationsLog(val turn: Int = 0) : IsPartOfGameInfoSerialization {
        var notifications = ArrayList<Notification>()
    }

    /** for trades here, ourOffers is the current civ's offers, and theirOffers is what the requesting civ offers  */
    val tradeRequests = ArrayList<TradeRequest>()

    /** See DiplomacyManager.flagsCountdown for why this does not map Enums to ints */
    var flagsCountdown = HashMap<String, Int>()

    var resourceStockpiles = Counter<String>()

    /** Arraylist instead of HashMap as the same unique might appear multiple times
     * We don't use pairs, as these cannot be serialized due to having no no-arg constructor
     * We ALSO can't use a class inheriting from ArrayList<TemporaryUnique>() because ANNOYINGLY that doesn't pass deserialization
     * So we fake it with extension functions in Unique.kt
     *
     * This can also contain NON-temporary uniques but I can't be bothered to do the deprecation dance with this one
     */
    val temporaryUniques = ArrayList<TemporaryUnique>()

    // if we only use lists, and change the list each time the cities are changed,
    // we won't get concurrent modification exceptions.
    // This is basically a way to ensure our lists are immutable.
    // Note this relies on Gdx Json falling beck to ArrayList when deserializing json arrays for a field collection type it doesn't recognize.
    // This will NOT be an ArrayList in memory right after GameStarter - but save and reload or pass a next turn, and it will be.
    var cities = listOf<City>()
    var citiesCreated = 0

    /**
     * Constructions (e.g. buildings) that will be disabled when a new city is founded
     * They are moved to the "Disabled" section in the build menu, and will not be built during automation.
     */
    var disabledCityConstructions = HashSet<String>()
        private set

    // Limit camera within explored region
    var exploredRegion = ExploredRegion()

    @Readonly fun hasExplored(tile: Tile) = tile.isExplored(this)

    val lastSeenImprovement = LastSeenImprovement()

    // To correctly determine "game over" condition as clarified in #4707
    var hasEverOwnedOriginalCapital: Boolean = false

    val passableImpassables = HashSet<String>() // For Carthage-like uniques

    // For Aggressor, Warmonger status
    internal var numMinorCivsAttacked = 0

    var totalCultureForContests = 0
    var totalFaithForContests = 0

    /**
     * The title for the Civilization's leader.
     *
     * When empty, will display the nation's display name, otherwise will parse it with [leaderName][Nation.leaderName]. For example: `"King [leaderName]"`
     */
    var leaderTitle = ""

    /**
     * Container class to represent a historical attack recently performed by this civilization.
     *
     * @property attackingUnit Name key of [BaseUnit] type that performed the attack, or null (E.G. for city bombardments).
     * @property source Position of the tile from which the attack was made.
     * @property target Position of the tile targeted by the attack.
     * @see [MapUnit.UnitMovementMemory], [attacksSinceTurnStart]
     */
    class HistoricalAttackMemory() : IsPartOfGameInfoSerialization {
        constructor(attackingUnit: String?, source: HexCoord, target: HexCoord): this() {
            this.attackingUnit = attackingUnit
            this.source = source
            this.target = target
        }
        var attackingUnit: String? = null
        lateinit var source: HexCoord
        lateinit var target: HexCoord
        @Readonly fun clone() = HistoricalAttackMemory(attackingUnit, source, target)
    }
    /** Deep clone an ArrayList of [HistoricalAttackMemory]s. */
    @Readonly private fun ArrayList<HistoricalAttackMemory>.copy() = ArrayList(this.map { it.clone() })
    /**
     * List of attacks that this civilization has performed since the start of its most recent turn. Does not include attacks already tracked in [MapUnit.attacksSinceTurnStart] of living units. Used in movement arrow overlay.
     * @see [MapUnit.attacksSinceTurnStart]
     */
    var attacksSinceTurnStart = ArrayList<HistoricalAttackMemory>()

    var hasMovedAutomatedUnits = false

    @Transient
    var hasLongCountDisplayUnique = false

    var statsHistory = CivRankingHistory()

    constructor()

    constructor(civName: String) {
        this.civName = civName
        this.civID = civName
    }

    constructor(nation: Nation) {
        setNation(nation)
        this.civName = nation.name
        this.civID = nation.name
    }

    constructor(civName: String, civID: String) {
        this.civName = civName
        this.civID = civID
    }

    constructor(nation: Nation, civID: String) {
        setNation(nation)
        this.civName = nation.name
        this.civID = civID
    }

    fun clone(): Civilization {
        val toReturn = Civilization()
        toReturn.gold = gold
        toReturn.playerType = playerType
        toReturn.playerId = playerId
        toReturn.playerMinutesBeforeForceResign = playerMinutesBeforeForceResign
        toReturn.totalTurnTimeSeconds = totalTurnTimeSeconds
        toReturn.turnsPlayedAsHuman = turnsPlayedAsHuman
        toReturn.lastTurnProcessedWithVersion = lastTurnProcessedWithVersion
        toReturn.civName = civName
        toReturn.civID = civID
        toReturn.tech = tech.clone()
        toReturn.policies = policies.clone()
        toReturn.civConstructions = civConstructions.clone().also { it.setTransients(toReturn) }
        toReturn.religionManager = religionManager.clone()
        toReturn.questManager = questManager.clone()
        toReturn.goldenAges = goldenAges.clone()
        toReturn.greatPeople = greatPeople.clone()
        toReturn.ruinsManager = ruinsManager.clone()
        toReturn.espionageManager = espionageManager.clone()
        toReturn.victoryManager = victoryManager.clone()
        toReturn.allyCivName = allyCivName
        for (diplomacyManager in diplomacy.values.map { it.clone() })
            toReturn.diplomacy[diplomacyManager.otherCivName] = diplomacyManager
        toReturn.proximity.putAll(proximity)
        toReturn.cities = cities.map { it.clone() }
        toReturn.neutralRoads = neutralRoads
        toReturn.disabledCityConstructions.addAll(disabledCityConstructions)
        toReturn.exploredRegion = exploredRegion.clone()
        toReturn.lastSeenImprovement.putAll(lastSeenImprovement)
        toReturn.leaderTitle = leaderTitle
        toReturn.notifications.addAll(notifications)
        toReturn.notificationsLog.addAll(notificationsLog)
        toReturn.notificationCountAtStartTurn = notificationCountAtStartTurn
        toReturn.citiesCreated = citiesCreated
        toReturn.popupAlerts.addAll(popupAlerts)
        toReturn.tradeRequests.addAll(tradeRequests)
        toReturn.naturalWonders.addAll(naturalWonders)
        toReturn.cityStatePersonality = cityStatePersonality
        toReturn.cityStateResource = cityStateResource
        toReturn.cityStateUniqueUnit = cityStateUniqueUnit
        toReturn.flagsCountdown.putAll(flagsCountdown)
        temporaryUniques.mapTo(toReturn.temporaryUniques) { it.clone() }
        toReturn.hasEverOwnedOriginalCapital = hasEverOwnedOriginalCapital
        toReturn.passableImpassables.addAll(passableImpassables)
        toReturn.numMinorCivsAttacked = numMinorCivsAttacked
        toReturn.totalCultureForContests = totalCultureForContests
        toReturn.totalFaithForContests = totalFaithForContests
        toReturn.attacksSinceTurnStart = attacksSinceTurnStart.copy()
        toReturn.hasMovedAutomatedUnits = hasMovedAutomatedUnits
        toReturn.statsHistory = statsHistory.clone()
        toReturn.resourceStockpiles = resourceStockpiles.clone()
        return toReturn
    }



    //region pure functions
    @Readonly
    fun getDifficulty(): Difficulty {
        if (isHuman()) return gameInfo.getDifficulty()
        if (gameInfo.ruleset.difficulties.containsKey(gameInfo.getDifficulty().aiDifficultyLevel)) {
            return gameInfo.ruleset.difficulties[gameInfo.getDifficulty().aiDifficultyLevel]!!
        }
        val chieftainDifficulty = gameInfo.ruleset.difficulties["Chieftain"]
        if (chieftainDifficulty != null) return chieftainDifficulty
        return gameInfo.ruleset.difficulties.values.first()
    }

    /** Makes this civilization meet [civInfo] and returns the DiplomacyManager */
    fun getDiplomacyManagerOrMeet(civInfo: Civilization): DiplomacyManager {
        if (!knows(civInfo)) diplomacyFunctions.makeCivilizationsMeet(civInfo)
        return getDiplomacyManager(civInfo.civID)!!
    }
    @Readonly fun getDiplomacyManager(civInfo: Civilization): DiplomacyManager? = getDiplomacyManager(civInfo.civID)
    @Readonly fun getDiplomacyManager(civID: String): DiplomacyManager? = diplomacy[civID]

    @Readonly fun getProximity(civInfo: Civilization) = getProximity(civInfo.civID)
    @Suppress("MemberVisibilityCanBePrivate")  // same visibility for overloads
    @Readonly fun getProximity(civID: String) = proximity[civID] ?: Proximity.None

    /** Returns only undefeated civs, aka the ones we care about
     *
     *  Note: Currently the implementation of `updateAllyCivForCityState` will cause the diplomacy map of
     *  city-states to contain the barbarians. Therefore, [getKnownCivs] will **not** list the barbarians
     *  for major civs, but **will** do so for city-states after some gameplay.
     *  
     *  forEachKnownCiv is faster, for cases that require high perf
     */
    @Readonly
    fun getKnownCivs() = diplomacy.values.asSequence().map { it.otherCiv }
        .filter { !it.isDefeated() && !it.isSpectator }


    @Readonly
    /** forEachKnownCiv is faster, for cases that require high perf */
    fun getKnownCivsWithSpectators() = diplomacy.values.asSequence().map { it.otherCiv }
        .filter { !it.isDefeated() }
    
    @Readonly
    fun forEachKnownCiv(withSpectators:Boolean=false, op: (civ: Civilization) -> Unit) {
        diplomacy.values.forEach { 
            if (!it.otherCiv.isDefeated() && (withSpectators || !it.otherCiv.isSpectator))
                op(it.otherCiv)
        }
    }

    @Readonly fun knows(otherCivName: String) = diplomacy.containsKey(otherCivName)
    @Readonly fun knows(otherCiv: Civilization) = knows(otherCiv.civID)
    @Readonly
    fun getCapital(firstCityIfNoCapital: Boolean = true) = cities.firstOrNull { it.isCapital() } ?:
        if (firstCityIfNoCapital) cities.firstOrNull() else null

    @Readonly fun isHuman() = playerType == PlayerType.Human
    @Readonly fun isAI() = playerType == PlayerType.AI
    @Readonly
    fun isAIOrAutoPlaying(): Boolean {
        if (playerType == PlayerType.AI) return true
        if (gameInfo.isSimulation()) return true
        val worldScreen = UncivGame.Current.worldScreen ?: return false
        return worldScreen.selectedGameView.civView.getCiv() == this && worldScreen.autoPlay.isAutoPlaying()
    }

    @Readonly fun isOneCityChallenger() = playerType == PlayerType.Human && gameInfo.gameParameters.oneCityChallenge
    /** Always false for AI since currentPlayerCiv is only set for human players */
    @Readonly fun isCurrentPlayer() = gameInfo.currentPlayerCiv == this
    @Readonly fun isAlive(): Boolean = !isDefeated()

    /** A human player who lost in singleplayer keeps playing as a de-facto spectator, and should get the same map visibility.
     *  [GameInfo.turns] > 0 guards against the setup phase, where every civ is briefly "defeated" (zero units) before starting units are placed. */
    @Readonly fun hasSpectatorVision() = isSpectator
        || (isDefeated() && isCurrentPlayer() && !gameInfo.gameParameters.isOnlineMultiplayer && gameInfo.turns > 0)

    @delegate:Transient
    val cityStateType: CityStateType by lazy { gameInfo.ruleset.cityStateTypes[nation.cityStateType!!]!! }
    var cityStatePersonality: CityStatePersonality = CityStatePersonality.Neutral
    var cityStateResource: String? = null
    var cityStateUniqueUnit: String? = null // Unique unit for militaristic city state. Might still be null if there are no appropriate units
    
    @Readonly fun hasMetCivTerritory(otherCiv: Civilization): Boolean =
            otherCiv.getCivTerritory().any { gameInfo.tileMap[it].isExplored(this) }
    @Readonly fun getCompletedPolicyBranchesCount(): Int = policies.adoptedPolicies.count { Policy.isBranchCompleteByName(it) }
    @Readonly private fun getCivTerritory() = cities.asSequence().flatMap { it.tiles.asSequence() }

    @Readonly
    fun getPreferredVictoryTypes(): List<String> {
        // A victory this civilization cannot achieve is not worth working towards
        val victoryTypes = victoryManager.getAvailableVictories().map { it.name }
        if (victoryTypes.size == 1)
            return listOf(victoryTypes.first()) // That is the most relevant one
        val victoryType: List<String> = listOf(nation.preferredVictoryType, getPersonality().preferredVictoryType)
            .filter { it in victoryTypes }
        return victoryType.ifEmpty { listOf(Constants.neutralVictoryType) }

    }

    @Readonly
    fun getPersonality(): Personality {
        return if (isAIOrAutoPlaying()) gameInfo.ruleset.personalities[nation.personality] ?: Personality.neutralPersonality
        else Personality.neutralPersonality
    }

    @Transient
    val stats = CivInfoStatsForNextTurn(this)

    @Transient
    val cache = CivInfoTransientCache(this)

    fun updateStatsForNextTurn(): Unit = timeThis<Unit>("Civilization.updateStatsForNextTurn") {
        val previousHappiness = stats.happiness
        stats.happiness = stats.getHappinessBreakdown().values.sum().roundToInt()
        if (stats.happiness != previousHappiness && gameInfo.ruleset.allHappinessLevelsThatAffectUniques.any {
            stats.happiness < it != previousHappiness < it // If move from being below them to not, or vice versa
            })
            for (city in cities) city.cityStats.update(updateCivStats = false)
        val statMapForNextTurn = stats.getStatMapForNextTurn()

        val newStats = Stats()
        for (stats in statMapForNextTurn.values) newStats.add(stats)
        stats.statsForNextTurn = newStats
    }

    @Readonly
    fun getHappiness() = stats.happiness
    
    @OptIn(ExperimentalContracts::class)
    @Readonly
    fun canSeeResource(resource: TileResource?): Boolean {
        contract { returns(true) implies(resource != null) }
        if (resource == null) return false
        return tech.isRevealed(resource)
    }

    /** Note that for stockpiled resources, this gives by how much it grows per turn, not current amount */
    @Readonly
    fun getCivResourceSupply(): ResourceSupplyList = summarizedCivResourceSupply

    /** Preserves some origins for resources so we can separate them for trades
     * Stockpiled uniques cannot be traded currently
     */
    @Readonly
    fun getPerTurnResourcesWithOriginsForTrade(): ResourceSupplyList {
        val newResourceSupplyList = ResourceSupplyList(keepZeroAmounts = true)

        for (resourceSupply in detailedCivResources) {
            if (resourceSupply.resource.isStockpiled) continue
            if (resourceSupply.resource.hasUnique(UniqueType.CannotBeTraded, state)) continue
            // If we got it from another trade or from a CS, preserve the origin
            if (resourceSupply.isCityStateOrTradeOrigin()) {
                newResourceSupplyList.add(resourceSupply.copy())
                newResourceSupplyList.add(resourceSupply.resource, Constants.tradable, 0) // Still add an empty "tradable" entry so it shows up in the list
            }
            else
                newResourceSupplyList.add(resourceSupply.resource, Constants.tradable, resourceSupply.amount)
        }
        return newResourceSupplyList
    }

    @Readonly
    fun getStockpiledResourcesForTrade(): ResourceSupplyList {
        val newResourceSupplyList = ResourceSupplyList(keepZeroAmounts = false)

        for (resourceSupply in detailedCivResources) {
            val resource = resourceSupply.resource
            if (!resource.isStockpiled) continue
            if (resource.hasUnique(UniqueType.CannotBeTraded, state)) continue
            if (!resource.hasUnique(UniqueType.AiWillSellAt, state) && !resource.hasUnique(UniqueType.AiWillBuyAt, state)) continue
            
            newResourceSupplyList.add(resource, Constants.tradable, resourceSupply.amount)
        }
        return newResourceSupplyList
    }

    @Readonly fun isCapitalConnectedToCity(city: City): Boolean = cache.citiesConnectedToCapitalToMediums.keys.contains(city)


    /**
     * Returns a dictionary of ALL resource names, and the amount that the civ has of each
     * Stockpiled resources return the stockpiled amount
     */
    @Readonly
    fun getCivResourcesByName(): HashMap<String, Int> {
        val hashMap = HashMap<String, Int>(gameInfo.ruleset.tileResources.size)
        for (resource in gameInfo.ruleset.tileResources.keys) hashMap[resource] = 0
        for (entry in getCivResourceSupply())
            if (!entry.resource.isStockpiled)
                hashMap[entry.resource.name] = entry.amount
        for ((key, value) in resourceStockpiles)
            hashMap[key] = value
        return hashMap
    }

    /** Gets the number of resources available to this city
     * Does not include city-wide resources
     * Returns 0 for undefined resources */
    @Readonly
    fun getResourceAmount(resourceName: String): Int {
        val stockpileValue= resourceStockpiles[resourceName]
        if (stockpileValue != 0) return stockpileValue
        return getCivResourceSupply().firstOrNull { !it.resource.isStockpiled && it.resource.name == resourceName }?.amount ?: 0
    }

    /** Gets the number of resources available to this city
     * Does not include city-wide resources
     * Returns 0 for undefined resources */
    @Readonly
    fun getResourceAmount(resource: TileResource): Int {
        if (resource.isStockpiled) return resourceStockpiles[resource.name]
        return getCivResourceSupply().firstOrNull { it.resource == resource }?.amount ?: 0
    }

    /**
     * Returns the resource production modifier as a multiplier.
     *
     * For example: 1.0f means no change, 2.0f results in double production.
     *
     * @param resource The resource for which to calculate the modifier.
     * @return The production modifier as a multiplier.
     */
    @Readonly
    fun getResourceModifier(resource: TileResource): Float {
        var finalModifier = 1f

        forEachMatchingUnique(UniqueType.PercentResourceProduction) { unique ->
            if (resource.matchesFilter(unique.params[1]))
                finalModifier += unique.params[0].toFloat() / 100f
        }

        return finalModifier
    }

    @Readonly fun hasResource(resourceName: String): Boolean = getResourceAmount(resourceName) > 0
    @Readonly fun hasResource(resource: TileResource): Boolean = getResourceAmount(resource) > 0

    @Readonly
    fun hasUnique(uniqueType: UniqueType, gameContext: GameContext = state): Boolean {
        if (nation.uniqueMap.hasMatchingMultipliedUnique(uniqueType, gameContext)) return true
        if (policies.policyUniques.hasMatchingMultipliedUnique(uniqueType, gameContext)) return true
        if (tech.techUniques.hasMatchingMultipliedUnique(uniqueType, gameContext)) return true
        if (getEra().uniqueMap.hasMatchingMultipliedUnique(uniqueType, gameContext)) return true
        if (civResourcesUniqueMap.hasMatchingMultipliedUnique(uniqueType, gameContext)) return true
        if (gameInfo.getGlobalUniques().uniqueMap.hasMatchingMultipliedUnique(uniqueType, gameContext)) return true
        for (i in 0..<temporaryUniques.size) {
            val unique = temporaryUniques[i].uniqueObject
            if (unique.type == uniqueType
                && unique.conditionalsApply(gameContext)
                && unique.getUniqueMultiplier(gameContext) > 0
            ) return true
        }
        if (religionManager.religion?.founderBeliefUniqueMap?.hasMatchingMultipliedUnique(uniqueType, gameContext) == true) {
            return true
        }
        if (!isCityState) {
            for (uniqueMap in cache.cityStateBonusUniqueMaps) {
                if (uniqueMap.hasMatchingMultipliedUnique(uniqueType, gameContext)) return true
            }
        }
        for (i in 0..<cities.size) {
            if (cities[i].cityConstructions.builtBuildingUniqueMap.hasMatchingMultipliedUnique(
                    uniqueType, gameContext, City.nonLocalUniqueFilter)) return true
        }
        return false
    }

    // Does not return local uniques, only global ones.
    @Readonly
    @Deprecated(message = "forEachMatchingUnique is faster. If not viable, then this can still be used",
        replaceWith = ReplaceWith("forEachMatchingUnique"))
    fun getMatchingUniques(
        uniqueType: UniqueType,
        gameContext: GameContext = state
    ): Sequence<Unique> = sequence {
        yieldAll(nation.getMatchingUniques(uniqueType, gameContext))
        yieldAll(cities.asSequence()
            .flatMap { city -> city.getMatchingUniquesWithNonLocalEffects(uniqueType, gameContext) }
        )
        yieldAll(policies.policyUniques.getMatchingUniques(uniqueType, gameContext))
        yieldAll(tech.techUniques.getMatchingUniques(uniqueType, gameContext))
        yieldAll(temporaryUniques.getMatchingTagUniques(uniqueType, gameContext))
        yieldAll(getEra().getMatchingUniques(uniqueType, gameContext))
        yieldAll(cityStateFunctions.getUniquesProvidedByCityStates(uniqueType, gameContext))
        if (religionManager.religion != null)
            yieldAll(religionManager.religion!!.founderBeliefUniqueMap.getMatchingUniques(uniqueType, gameContext))

        yieldAll(civResourcesUniqueMap.getMatchingUniques(uniqueType, gameContext))
        yieldAll(gameInfo.getGlobalUniques().getMatchingUniques(uniqueType, gameContext))
        yieldAll(gameInfo.internationalProjects.values.filter { it.isConstructed() }.flatMap { it.projectUniqueMap.getMatchingUniques(uniqueType, gameContext) })
    }

    @Readonly
    fun forEachMatchingUnique(uniqueType: UniqueType, gameContext: GameContext = state, op: (unique: Unique)->Unit) {
        nation.forEachMatchingUnique(uniqueType, gameContext, op)
        for (i in 0..<cities.size)
            cities[i].forEachMatchingUniqueWithNonLocalEffects(uniqueType, gameContext, op)
        policies.policyUniques.forEachMatchingUnique(uniqueType, gameContext, op)
        tech.techUniques.forEachMatchingUnique(uniqueType, gameContext, op)
        temporaryUniques.forEachMatchingUnique(uniqueType, gameContext, op)
        getEra().forEachMatchingUnique(uniqueType, gameContext, op)
        cityStateFunctions.forEachUniqueProvidedByCityStates(uniqueType, gameContext, op)
        religionManager.religion?.founderBeliefUniqueMap?.forEachMatchingUnique(uniqueType, gameContext, op)
        civResourcesUniqueMap.forEachMatchingUnique(uniqueType, gameContext, op)
        gameInfo.getGlobalUniques().forEachMatchingUnique(uniqueType, gameContext, op)
        gameInfo.internationalProjects.values.filter { it.isConstructed() }.forEach { it.projectUniqueMap.forEachMatchingUnique(uniqueType, gameContext, op) }
    }

    @Readonly
    fun getTriggeredUniques(
        trigger: UniqueType,
        gameContext: GameContext = state,
        triggerFilter: (Unique) -> Boolean = { true }
    ) : Sequence<Unique> = sequence {
        // Gathering all uniques into a list first since triggers can add e.g. buildings 
        // which contain triggers, causing concurrent modification errors.
        // Cannot use getTriggeredUniques from uniqueMaps since we don't want to check conditionals yet
        yieldAll(nation.uniqueMap.getAllUniques())
        yieldAll(cities.asSequence().flatMap { city -> city.cityConstructions.builtBuildingUniqueMap.getAllUniques() })
        if (religionManager.religion != null)
            yieldAll(religionManager.religion!!.founderBeliefUniqueMap.getAllUniques())
        yieldAll(policies.policyUniques.getAllUniques())
        yieldAll(tech.techUniques.getAllUniques())
        yieldAll(getEra().uniqueMap.getAllUniques())
        yieldAll(cache.cityStateBonusUniqueMaps.asSequence().flatMap { it.getAllUniques() })
        yieldAll(gameInfo.getGlobalUniques().uniqueMap.getAllUniques())
        yieldAll(gameInfo.internationalProjects.values.filter { it.isConstructed() }.flatMap { it.projectUniqueMap.getAllUniques() })
    }.toList().asSequence() // Then convert back to a Sequence to check conditionals when triggering rather than before triggering
        .filter { it.getModifiers(trigger).any(triggerFilter) && it.conditionalsApply(gameContext) }
        .flatMap { it.getMultiplied(gameContext) }

    @Readonly
    @Deprecated(message = "forEachTriggeredUnique is faster. If not viable, then this can still be used",
        replaceWith = ReplaceWith("forEachTriggeredUnique"))
    fun getTriggeredUniques(
        trigger: UniqueType,
        gameContext: GameContext = state,
        triggerFilter: (Unique) -> Boolean = { true },
        ignoreCities: Boolean = false
    ) : Sequence<Unique> = sequence {
        // Gathering all uniques into a list first since triggers can add e.g. buildings 
        // which contain triggers, causing concurrent modification errors.
        // Cannont use getTriggeredUniques from uniqueMaps since we don't want to check conditionals yet
        yieldAll(nation.uniqueMap.getAllUniques())
        if(!ignoreCities) yieldAll(cities.asSequence()
            .flatMap { city -> city.cityConstructions.builtBuildingUniqueMap.getAllUniques() }
        )
        if (religionManager.religion != null)
            yieldAll(religionManager.religion!!.founderBeliefUniqueMap.getAllUniques())
        yieldAll(policies.policyUniques.getAllUniques())
        yieldAll(tech.techUniques.getAllUniques())
        yieldAll(getEra().uniqueMap.getAllUniques())
        yieldAll(cache.cityStateBonusUniqueMaps.asSequence().flatMap { it.getAllUniques() })
        yieldAll(gameInfo.getGlobalUniques().uniqueMap.getAllUniques())
    }.toList().asSequence() // Then convert back to a Sequence to check conditionals when triggering rather than before triggering
        .filter { it.getModifiers(trigger).any(triggerFilter) && it.conditionalsApply(gameContext) }
        .flatMap { it.getMultiplied(gameContext) }

    @Readonly
    fun forEachTriggeredUnique(
        trigger: UniqueType,
        gameContext: GameContext = state,
        triggerFilter: (Unique) -> Boolean,
        op: (Unique)->Unit,
    ) = forEachTriggeredUnique(trigger, gameContext, triggerFilter, false, op)
    @Readonly
    fun forEachTriggeredUnique(
        trigger: UniqueType,
        gameContext: GameContext = state,
        triggerFilter: (Unique) -> Boolean = { true },
        ignoreCities: Boolean,
        op: (Unique)->Unit,
    ) {
        // Gathering all uniques into a list first since triggers can add e.g. buildings
        // which contain triggers, causing concurrent modification errors.
        // Trigger conditions like [trigger] are modifiers on other uniques, not uniques of
        // their own type, so we must scan all uniques (as getTriggeredUniques does) rather
        // than look [trigger] up as if it were a unique's own type.
        val uniqueFilter = { unique: Unique -> unique.getModifiers(trigger).any(triggerFilter) && unique.conditionalsApply(gameContext) }
        val uniqueList = ArrayList<Unique>(100)
        val listOp: (Unique)->Unit = { unique: Unique -> uniqueList.add(unique) }
        nation.uniqueMap.forEachUnique(uniqueFilter, listOp)
        if (!ignoreCities) {
            cities.forEach {city ->
                city.cityConstructions.builtBuildingUniqueMap.forEachUnique(uniqueFilter, listOp)
            }
        }
        religionManager.religion?.founderBeliefUniqueMap?.forEachUnique(uniqueFilter, listOp)
        policies.policyUniques.forEachUnique(uniqueFilter, listOp)
        tech.techUniques.forEachUnique(uniqueFilter, listOp)
        getEra().uniqueMap.forEachUnique(uniqueFilter, listOp)
        cache.cityStateBonusUniqueMaps.forEach { it.forEachUnique(uniqueFilter, listOp) }
        gameInfo.getGlobalUniques().uniqueMap.forEachUnique(uniqueFilter, listOp)
        gameInfo.internationalProjects.values.filter { it.isConstructed() }.forEach { it.projectUniqueMap.forEachUnique(uniqueFilter, listOp) }
        // now its safe to do the op, which might mutate the lists
        uniqueList.forEach { it.forEachMultiplied(gameContext, op) }
    }
    /** Implements [UniqueParameterType.CivFilter][com.unciv.models.ruleset.unique.UniqueParameterType.CivFilter] */
    @Readonly
    fun matchesFilter(filter: String, state: GameContext? = this.state, multiFilter: Boolean = true): Boolean =
        if (multiFilter) MultiFilter.multiFilter(filter, { matchesSingleFilter(it, state) })
        else matchesSingleFilter(filter, state)

    @Readonly
    fun matchesSingleFilter(filter: String, state: GameContext? = this.state): Boolean {
        return when (filter) {
            Constants.humanPlayer -> isHuman()
            Constants.aiPlayer -> isAI()
            "Open Borders" -> state?.civInfo?.diplomacy?.get(civID)?.hasOpenBorders ?: false
            "Friendly" -> state?.civInfo?.let { it.civID == civID || (it.diplomacy[civID]?.isRelationshipLevelGE(RelationshipLevel.Friend) == true) } ?: false
            "Hostile" -> state?.civInfo?.let { isAtWarWith(it) } ?: false
            "Known" -> state?.civInfo?.let { it == this || knows(it) } ?: false
            else -> nation.matchesFilter(filter, state, false)
        }
    }

    @Readonly
    fun shouldOpenTechPicker(): Boolean {
        if (!tech.canResearchTech()) return false
        if (tech.freeTechs != 0) return true
        return tech.currentTechnology() == null && cities.isNotEmpty()
    }

    @Readonly
    fun getEquivalentBuilding(buildingName: String): Building {
        val building = gameInfo.ruleset.buildings[buildingName]
            ?: throw Exception("No building by the name of $buildingName exists!")
        return getEquivalentBuilding(building)
    }

    @Readonly
    fun getEquivalentBuilding(baseBuilding: Building): Building {
        if (baseBuilding.replaces != null
                && baseBuilding.replaces in gameInfo.ruleset.buildings)
            return getEquivalentBuilding(baseBuilding.replaces!!)

        for (building in cache.uniqueBuildings)
            if (building.replaces == baseBuilding.name)
                return building
        return baseBuilding
    }

    @Readonly
    fun getEquivalentTileImprovement(tileImprovementName: String): TileImprovement {
        val tileImprovement = gameInfo.ruleset.tileImprovements[tileImprovementName]
            ?: throw UncivShowableException("Improvement $tileImprovementName doesn't seem to exist!")
        return getEquivalentTileImprovement(tileImprovement)
    }

    @Readonly
    fun getEquivalentTileImprovement(tileImprovement: TileImprovement): TileImprovement {
        if (tileImprovement.replaces != null)
            return getEquivalentTileImprovement(tileImprovement.replaces!!)

        for (improvement in cache.uniqueImprovements)
            if (improvement.replaces == tileImprovement.name)
                return improvement
        return tileImprovement
    }

    @Readonly
    fun getEquivalentUnit(baseUnitName: String): BaseUnit {
        val baseUnit = gameInfo.ruleset.units[baseUnitName]
            ?: throw UncivShowableException("Unit $baseUnitName doesn't seem to exist!")
        return getEquivalentUnit(baseUnit)
    }

    @Readonly
    fun getEquivalentUnit(baseUnit: BaseUnit): BaseUnit {
        if (baseUnit.replaces != null && baseUnit.replaces in gameInfo.ruleset.units)
            return getEquivalentUnit(baseUnit.replaces!!) // Equivalent of unique unit is the equivalent of the replaced unit

        for (unit in cache.uniqueUnits)
            if (unit.replaces == baseUnit.name)
                return unit
        return baseUnit
    }

    @Readonly
    fun capitalCityIndicator(city: City? = null): Building? {
        val gameContext = if (city?.civ == this) city.state
        else if (city == null) state
        else GameContext(this, city)
        val indicatorBuildings = gameInfo.ruleset.buildings.values.asSequence()
            .filter { it.hasUnique(UniqueType.IndicatesCapital, gameContext) }

        val civSpecificBuilding = indicatorBuildings.firstOrNull { it.uniqueTo != null && matchesFilter(it.uniqueTo!!, gameContext) }
        return civSpecificBuilding ?: indicatorBuildings.firstOrNull()
    }

    override fun toString(): String = civID // for debug

    /**
     *  Determine loss conditions.
     *
     *  If the civ has never controlled an original capital, it stays 'alive' as long as it has units (irrespective of non-original-capitals owned)
     *  Otherwise, it stays 'alive' as long as it has cities (irrespective of settlers owned)
     */
    @Readonly
    fun isDefeated() = when {
        isBarbarian || isSpectator -> false     // Barbarians and voyeurs can't lose
        hasEverOwnedOriginalCapital -> cities.isEmpty()
        else -> units.getCivUnitsSize() == 0
    }

    @Readonly fun getEra(): Era = tech.era
    @Readonly fun getEraNumber(): Int = getEra().eraNumber
    @Readonly fun isAtWarWith(otherCiv: Civilization) = diplomacyFunctions.isAtWarWith(otherCiv)
    @Readonly fun isAtWar() = diplomacy.values.any { it.diplomaticStatus == DiplomaticStatus.War && !it.otherCiv.isDefeated() }
    @Readonly fun getCivsAtWarWith() = diplomacy.values.filter { it.diplomaticStatus == DiplomaticStatus.War && !it.otherCiv.isDefeated() }.map { it.otherCiv }


    /**
     * Returns a civilization caption suitable for greetings including player type info:
     * Like "Milan" if the nation is a city state, "Caesar of Rome" otherwise, with an added
     * " (AI)", " (Human - Hotseat)", or " (Human - Multiplayer)" if the game is multiplayer.
     */
    @Readonly
    fun getLeaderDisplayName(): String {
        val severalHumans = gameInfo.civilizations.count { it.playerType == PlayerType.Human } > 1
        val online = gameInfo.gameParameters.isOnlineMultiplayer
        return nation.getLeaderDisplayName(leaderTitle).tr(hideIcons = true) +
            when {
                !online && !severalHumans -> ""  // offline single player will know everybody else is AI
                playerType == PlayerType.AI -> " (${"AI".tr()})"
                online -> " (${"Human".tr()} - ${"Multiplayer".tr()})"
                else -> " (${"Human".tr()} - ${"Hotseat".tr()})"
            }
    }

    @Readonly
    fun getStatForRanking(category: RankingType): Int {
        return if (isDefeated()) 0
        else when (category) {
                RankingType.Score -> calculateTotalScore().toInt()
                RankingType.Population -> cities.sumOf { it.population.population }
                RankingType.Growth -> stats.statsForNextTurn.food.roundToInt()
                RankingType.Production -> stats.statsForNextTurn.production.roundToInt()
                RankingType.Gold -> gold
                RankingType.Territory -> cities.sumOf { it.tiles.size }
                RankingType.Force -> getMilitaryMight()
                RankingType.Happiness -> getHappiness()
                RankingType.Technologies -> tech.researchedTechnologies.size
                RankingType.Culture -> policies.adoptedPolicies.count { !Policy.isBranchCompleteByName(it) }
            
                // Non vanilla ranking types
                RankingType.TilesExplored -> gameInfo.tileMap.values.count { it.isExplored(this) }
        }
    }

    @Transient @Cache
    private var cachedMilitaryMight = -1
    
    @Readonly
    private fun getMilitaryMight(): Int {
        if (cachedMilitaryMight < 0)
            cachedMilitaryMight = calculateMilitaryMight()
        return  cachedMilitaryMight
    }
    
    fun resetMilitaryMightCache() { cachedMilitaryMight = -1 }

    @Readonly
    private fun calculateMilitaryMight(): Int {
        var sum = 1 // minimum value, so we never end up with 0
        for (unit in units.getCivUnits()) {
            sum += if (unit.baseUnit.isWaterUnit)
                unit.getForceEvaluation() / 2   // Really don't value water units highly
            else
                unit.getForceEvaluation()
        }
        val goldBonus = sqrt(max(0f, gold.toFloat())).toPercent()  // 2f if gold == 10000
        sum = (sum * min(goldBonus, 2f)).toInt()    // 2f is max bonus
        return sum
    }

    @Readonly fun isMinorCivAggressor() = numMinorCivsAttacked >= 2
    @Readonly fun isMinorCivWarmonger() = numMinorCivsAttacked >= 4

    @Readonly
    fun isLongCountActive(): Boolean {
        val unique = getMatchingUniques(UniqueType.MayanGainGreatPerson).firstOrNull()
            ?: return false
        return tech.isResearched(unique.params[1])
    }
    @Readonly fun isLongCountDisplay() = hasLongCountDisplayUnique && isLongCountActive()

    @Readonly
    fun calculateScoreBreakdown(): HashMap<String, Double> {
        val scoreBreakdown = hashMapOf<String, Double>()
        // 1276 is the number of tiles in a medium sized map. The original uses 4160 for this,
        // but they have bigger maps
        var mapSizeModifier = 1276 / gameInfo.tileMap.mapParameters.numberOfTiles().toDouble()
        if (mapSizeModifier > 1)
            mapSizeModifier = (mapSizeModifier - 1) / 3 + 1

        val modConstants= gameInfo.ruleset.modOptions.constants
        scoreBreakdown["Cities"] = cities.size * 10 * mapSizeModifier
        scoreBreakdown["Population"] = cities.sumOf { it.population.population } * modConstants.scoreFromPopulation * mapSizeModifier
        scoreBreakdown["Tiles"] = cities.sumOf { city -> city.getTiles().count { !it.isWater } } * 1 * mapSizeModifier
        scoreBreakdown["Wonders"] = modConstants.scoreFromWonders * cities
            .sumOf { city ->
                city.cityConstructions.getBuiltBuildings().count { it.type == BuildingType.Wonder }
            }.toDouble()
        scoreBreakdown["Technologies"] = tech.techsResearched.size * 4.0
        scoreBreakdown["Future Tech"] = tech.repeatingTechsResearched * 10.0

        return scoreBreakdown
    }

    @Readonly fun calculateTotalScore() = calculateScoreBreakdown().values.sum()

    //endregion

    //region state-changing functions

    @VisibleForTesting
    fun setNameForUnitTests(name: String) {
        civName = name
    }

    /** This is separate because the REGULAR setTransients updates the viewable ties,
     *  and updateVisibleTiles tries to meet civs...
     *  And if the civs don't yet know who they are then they don't know if they're barbarians =\
     *  */
    fun setNationTransient() {
        setNation(gameInfo.ruleset.nations[civName]
                ?: throw MissingNationException("Nation $civName is not found!", gameInfo.ruleset.mods))
    }

    fun setNation(nation: Nation) {
        this.nation = nation
        isMajorCiv = nation.isMajorCiv
        isCityState = nation.isCityState
        isBarbarian = nation.isBarbarian
        isSpectator = nation.isSpectator
        isMinorCiv = isCityState || isBarbarian
    }

    fun setTransients():Unit = timeThis("Civilization.setTransients") {
        goldenAges.civInfo = this
        greatPeople.civInfo = this
        civConstructions.setTransients(civInfo = this)
        policies.setTransients(this)
        questManager.setTransients(this)
        religionManager.setTransients(this) // needs to be before tech, since tech setTransients looks at all uniques
        tech.setTransients(this)
        ruinsManager.setTransients(this)
        espionageManager.setTransients(this)
        victoryManager.civInfo = this

        for (diplomacyManager in diplomacy.values) {
            diplomacyManager.civInfo = this
            diplomacyManager.updateHasOpenBorders()
        }

        for (city in cities) {
            city.setTransients(this) // must be before the city's setTransients because it depends on the tilemap, that comes from the currentPlayerCivInfo
        }

        // Now that all tile transients have been updated, clean "worked" tiles that are not under the Civ's control
        for (city in cities)
            for (tile in city.getWorkedTiles().toList())
                if (tile.getOwner() != this)
                    city.stopWorkingTile(tile)

        passThroughImpassableUnlocked = passableImpassables.isNotEmpty()

        hasLongCountDisplayUnique = hasUnique(UniqueType.MayanCalendarDisplay)

        cache.setTransients()
    }


    fun addFlag(flag: String, count: Int) = flagsCountdown.set(flag, count)
    fun removeFlag(flag: String) = flagsCountdown.remove(flag)
    @Readonly fun hasFlag(flag: String) = flagsCountdown.contains(flag)

    @Readonly fun getTurnsBetweenDiplomaticVotes() = (15 * gameInfo.speed.modifier).toInt() // Dunno the exact calculation, hidden in Lua files
    @Readonly fun getTurnsTillNextDiplomaticVote() = flagsCountdown[CivFlags.TurnsTillNextDiplomaticVote.name]

    @Readonly fun getRecentBullyingCountdown() = flagsCountdown[CivFlags.RecentlyBullied.name]
    @Readonly fun getTurnsTillCallForBarbHelp() = flagsCountdown[CivFlags.TurnsTillCallForBarbHelp.name]

    @Readonly
    fun mayVoteForDiplomaticVictory() =
        // Does not need checks for Barbarians or dead civs because the callers already ensure that
        // (NextTurnAutomation.tryVoteForDiplomaticVictory and NextTurnAction.WorldCongressVote)
        !isSpectator
        && getTurnsTillNextDiplomaticVote() == 0
        && civID !in gameInfo.diplomaticVictoryVotesCast.keys
        // Only vote if there is someone to vote for, may happen in one-more-turn mode
        && gameInfo.civilizations.any { it.isMajorCiv && !it.isDefeated() && it != this }

    fun diplomaticVoteForCiv(chosenCivID: String?) {
        gameInfo.diplomaticVictoryVotesCast[civID] = chosenCivID
    }

    @Readonly
    fun shouldShowDiplomaticVotingResults() =
         flagsCountdown[CivFlags.ShowDiplomaticVotingResults.name] == 0
         && gameInfo.civilizations.any { it.isMajorCiv && !it.isDefeated() && it != this }


    /** Modify gold by a given amount making sure it does neither overflow nor underflow.
     * @param delta the amount to add (can be negative)
     */
    fun addGold(delta: Int) {
        // not using Long.coerceIn - this stays in 32 bits
        gold = when {
            delta > 0 && gold > Int.MAX_VALUE - delta -> Int.MAX_VALUE
            delta < 0 && gold < Int.MIN_VALUE - delta -> Int.MIN_VALUE
            else -> gold + delta
        }
    }

    @Readonly
    fun hasStatToBuy(stat: Stat, price: Int): Boolean {
        return when {
            gameInfo.gameParameters.godMode -> true
            price == 0 -> true
            else -> getStatReserve(stat) >= price
        }
    }

    fun addStats(stats: Stats) {
        for ((stat, amount) in stats) addStat(stat, amount.toInt())
    }

    fun addStat(stat: Stat, amount: Int) {
        when (stat) {
            Stat.Culture -> { policies.addCulture(amount)
                              if(amount > 0) totalCultureForContests += amount }
            Stat.Science -> tech.addScience(amount)
            Stat.Gold -> addGold(amount)
            Stat.Faith -> { religionManager.storedFaith += amount
                            if(amount > 0) totalFaithForContests += amount }
            else -> {}
            // Food and Production wouldn't make sense to be added nationwide
            // Happiness cannot be added as it is recalculated again, use a unique instead
        }
    }

    fun addGameResource(stat: GameResource, amount: Int) {
        if (stat is TileResource && stat.isStockpiled) gainStockpiledResource(stat, amount)
        when (stat) {
            Stat.Culture -> { policies.addCulture(amount)
                if (amount > 0) totalCultureForContests += amount }
            Stat.Science -> tech.addScience(amount)
            Stat.Gold -> addGold(amount)
            Stat.Faith -> { religionManager.storedFaith += amount
                if (amount > 0) totalFaithForContests += amount }
            SubStat.GoldenAgePoints -> goldenAges.addHappiness(amount)
            else -> {}
            // Food and Production wouldn't make sense to be added nationwide
            // Happiness cannot be added as it is recalculated again, use a unique instead
        }
    }
    
    @Readonly
    fun getGameResource(gameResource:GameResource): Int {
        return when (gameResource) {
            is TileResource -> getResourceAmount(gameResource)
            is Stat -> getStatReserve(gameResource)
            SubStat.GoldenAgePoints -> goldenAges.storedHappiness
            else -> throw Exception("Unrecognized gameResource ${gameResource.name}")
        }
    }

    fun gainStockpiledResource(resource: TileResource, amount: Int) {
        if (resource.isCityWide) return
        resourceStockpiles.add(resource.name, amount)
    }

    @Readonly
    fun getStatReserve(stat: Stat): Int {
        return when (stat) {
            Stat.Culture -> policies.storedCulture
            Stat.Science -> {
                if (tech.currentTechnology() == null) 0
                else tech.researchOfTech(tech.currentTechnology()!!.name)
            }
            Stat.Gold -> gold
            Stat.Faith -> religionManager.storedFaith
            Stat.Happiness -> stats.happiness
            else -> 0
        }
    }

    // region addNotification
    /** Add a [Notification] to this [civ's][Civilization] [notifications] (No-action version).
     *  - Ignored for AI civ's
     *  - There's overloads accepting zero, one, a Sequence or Iterable of [NotificationAction]s between [text] and [category]
     *  - Another overload accepts a [HexCoord] as shorthand for a [LocationAction] - for several use [LocationAction(positions)][LocationAction.Companion]
     *  @param notificationIcons Zero or more icons to decorate the notification with - see [NotificationIcon]
     */
    fun addNotification(text: String, category: NotificationCategory, vararg notificationIcons: String) =
        addNotification(text, null, category, *notificationIcons)

    /** Add a [Notification] to this [civ's][Civilization] [notifications] (Single-location version).
     *  - Ignored for AI civ's
     *  - There's overloads accepting zero, one, a Sequence or Iterable of [NotificationAction]s between [text] and [category]
     *  - Another overload accepts a [HexCoord] as shorthand for a [LocationAction] - for several use [LocationAction(positions)][LocationAction.Companion]
     *  @param notificationIcons Zero or more icons to decorate the notification with - see [NotificationIcon]
     */
    fun addNotification(text: String, location: HexCoord, category: NotificationCategory, vararg notificationIcons: String) =
        addNotification(text, LocationAction(location), category, *notificationIcons)
    
    /** Add a [Notification] to this [civ's][Civilization] [notifications] (Single-action version).
     *  - Ignored for AI civ's
     *  - There's overloads accepting zero, one, a Sequence or Iterable of [NotificationAction]s between [text] and [category]
     *  - Another overload accepts a [HexCoord] as shorthand for a [LocationAction] - for several use [LocationAction(positions)][LocationAction.Companion]
     *  @param notificationIcons Zero or more icons to decorate the notification with - see [NotificationIcon]
     */
    fun addNotification(text: String, action: NotificationAction, category: NotificationCategory, vararg notificationIcons: String) =
        addNotification(text, listOf(action), category, *notificationIcons)

    /** Add a [Notification] to this [civ's][Civilization] [notifications] (Sequence version).
     *  - Ignored for AI civ's
     *  - There's overloads accepting zero, one, a Sequence or Iterable of [NotificationAction]s between [text] and [category]
     *  - Another overload accepts a [HexCoord] as shorthand for a [LocationAction] - for several use [LocationAction(positions)][LocationAction.Companion]
     *  @param notificationIcons Zero or more icons to decorate the notification with - see [NotificationIcon]
     */
    fun addNotification(text: String, actions: Sequence<NotificationAction>, category:NotificationCategory, vararg notificationIcons: String) =
        addNotification(text, actions.asIterable(), category, *notificationIcons)

    /** Add a [Notification] to this [civ's][Civilization] [notifications] (Iterable version).
     *  - Ignored for AI civ's
     *  - There's overloads accepting zero, one, a Sequence or Iterable of [NotificationAction]s between [text] and [category]
     *  - Another overload accepts a [HexCoord] as shorthand for a [LocationAction] - for several use [LocationAction(positions)][LocationAction.Companion]
     *  @param notificationIcons Zero or more icons to decorate the notification with - see [NotificationIcon]
     */
    fun addNotification(text: String, actions: Iterable<NotificationAction>?, category: NotificationCategory, vararg notificationIcons: String) {
        if (playerType == PlayerType.AI) return // no point in lengthening the saved game info if no one will read it
        notifications.add(Notification(text, notificationIcons, actions, category))
    }
    // endregion

    fun addCity(location: HexCoord, unit: MapUnit? = null): City {
        val newCity = CityFounder().foundCity(this, location, unit)
        newCity.cityConstructions.chooseNextConstruction()
        return newCity
    }

    /** Destroy what's left of a Civilization
     *
     * - function expects cities.isEmpty()
     * - remaining units are destroyed and diplomacy cleaned up
     * @param notificationLocation if given *and* the civ receiving the notification can see the tile or knows there was a city there, then the notification can show this location on click
     */
    // At the moment, the "last unit down" callers do not pass a location, the city ones do - because the former isn't interesting
    fun destroy(notificationLocation: HexCoord? = null) {
        revealMapWhenDefeated()
        val destructionText = if (isMajorCiv) "The civilization of [$civName] has been destroyed!"
            else "The City-State of [$civName] has been destroyed!"
        for (civ in gameInfo.civilizations) {
            if (civ.isDefeated()) continue // addNotification will ignore barbarians and other AI
            val location = notificationLocation?.takeIf {
                val tile = gameInfo.tileMap[notificationLocation]
                tile.isVisible(civ) || tile.isExplored(civ) && tile.getShownImprovement(civ) == Constants.cityCenter
            }
            civ.addNotification(destructionText, LocationAction(location), NotificationCategory.General, civName, NotificationIcon.Death)
        }
        units.getCivUnits().forEach { it.destroy() }
        tradeRequests.clear() // if we don't do this then there could be resources taken by "pending" trades forever
        for (diplomacyManager in diplomacy.values) {
            diplomacyManager.trades.clear()
            diplomacyManager.otherCivDiplomacy().trades.clear()
            for (tradeRequest in diplomacyManager.otherCiv.tradeRequests.filter { it.requestingCiv == civID })
                diplomacyManager.otherCiv.tradeRequests.remove(tradeRequest) // it  would be really weird to get a trade request from a dead civ
        }
        if (gameInfo.isEspionageEnabled())
            espionageManager.removeAllSpies()
    }

    /** Reveals the entire map to a human player defeated in a singleplayer game, so they can watch the game play out. */
    fun revealMapWhenDefeated() {
        if (gameInfo.gameParameters.isOnlineMultiplayer || !isCurrentPlayer()) return
        for (tile in gameInfo.tileMap.values) tile.setExplored(this, true)
    }

    fun updateProximity(otherCiv: Civilization, preCalculated: Proximity? = null): Proximity = cache.updateProximity(otherCiv, preCalculated)

    /**
     * Removes current capital then moves capital to argument city if not null
     */
    fun moveCapitalTo(city: City?, oldCapital: City?) {
        // Add new capital first so the civ doesn't get stuck in a state where it has cities but no capital
        val newCapitalIndicator = if (city == null) null else capitalCityIndicator(city)
        if (newCapitalIndicator != null) {
            // move new capital
            city!!.cityConstructions.addBuilding(newCapitalIndicator)
            city.isBeingRazed = false // stop razing the new capital if it was being razed

            // move the buildings with MovedToNewCapital unique
            if (oldCapital != null) {
                // Get the Set of the buildings to move
                val buildingsToMove = oldCapital.cityConstructions.getBuiltBuildings().filter {
                    it.hasUnique(UniqueType.MovesToNewCapital)
                }.toSet()

                for (building in buildingsToMove) oldCapital.cityConstructions.removeBuilding(building)

                // Add the buildings to new capital
                for (building in buildingsToMove) city.cityConstructions.addBuilding(building)
            }
        }

        val oldCapitalIndicator = if (oldCapital == null) null else capitalCityIndicator(oldCapital)
        if (oldCapitalIndicator != null) oldCapital!!.cityConstructions.removeBuilding(oldCapitalIndicator)
    }

    /** @param oldCapital `null` when destroying, otherwise old capital */
    fun moveCapitalToNextLargest(oldCapital: City?) {
        val availableCities = cities.filterNot { it.isCapital() }
        if (availableCities.none()) {
            moveCapitalTo(null, oldCapital)
            return
        }

        var newCapital = availableCities.filterNot { it.isPuppet }.maxByOrNull { it.population.population }

        if (newCapital == null) { // No non-puppets, take largest puppet and annex
            newCapital = availableCities.maxByOrNull { it.population.population }!!
            newCapital.annexCity()
        }

        // Slight "Easter egg": see #11486: In the rare case a City-state loses their last city but it's not their original capital, the notification names the Nation which confuses players.
        // Rename the newly conquered city when the conquering Nation's first-city name is equal to the nation name (meaning Babylon too) and the civ has lost that...
        val currentCapital = getCapital()
        if (isCityState && currentCapital != null && currentCapital.isOriginalCapital && civName == currentCapital.name)
            newCapital.name = "New [${civName}]\n(formerly known as [${newCapital.name}])"

        moveCapitalTo(newCapital, oldCapital)
    }

    /**
     * Current ally (assuming this is a city-state)
     * 
     * Setting this also sets its backing serialization field ``allyCivName``
     * */
    @get:Readonly
    @Transient
    var allyCiv: Civilization? = null
        get() {
            if (field == null && allyCivName != null)
                field = gameInfo.getCivilization(allyCivName!!)
            return field
        }
        set(value) {
            allyCivName = value?.civID
            field = value
        }

    /** Determine if this civ (typically as human player) is allowed to know how many major civs there are
     *
     *  Can only be `true` if [GameParameters.randomNumberOfPlayers] is `true`, but in that case
     *  we try to see if the player _could_ be certain with a modicum of cleverness...
     */
    @Readonly
    fun shouldHideCivCount(): Boolean {
        if (!gameInfo.gameParameters.randomNumberOfPlayers) return false
        val knownCivs = 1 + getKnownCivs().count { it.isMajorCiv }
        if (knownCivs >= gameInfo.gameParameters.maxNumberOfPlayers) return false
        if (hasUnique(UniqueType.OneTimeRevealEntireMap)) return false
        // Other ideas? viewableTiles.size == gameInfo.tileMap.tileList.size seems not quite useful...
        return true
    }

    fun asPreview() = CivilizationInfoPreview(this)

    @Readonly
    fun getLastSeenImprovement(position: HexCoord): String? {
        if (isAI() || isSpectator) return null
        return lastSeenImprovement[position]
    }
    
    fun setLastSeenImprovement(position: HexCoord, improvement: String?) {
        if (isAI() || isSpectator) return
        if (improvement == null)
            lastSeenImprovement.remove(position)
        else
            lastSeenImprovement[position] = improvement
    }
}

/**
 * Reduced variant of CivilizationInfo used for load preview.
 */
class CivilizationInfoPreview() {
    var civName = ""
    var civID = ""
    var playerType = PlayerType.AI
    var playerId = ""
    var playerMinutesBeforeForceResign = 60*24*3
    var totalTurnTimeSeconds = 0
    var turnsPlayedAsHuman = 0
    var isAlive: Boolean? = null
    
    @Readonly fun isPlayerCivilization() = playerType == PlayerType.Human

    /**
     * Converts a CivilizationInfo object (can be uninitialized) into a CivilizationInfoPreview object.
     */
    constructor(civilization: Civilization) : this() {
        civName = civilization.civName
        civID = civilization.civID
        playerType = civilization.playerType
        playerId = civilization.playerId
        playerMinutesBeforeForceResign = civilization.playerMinutesBeforeForceResign
        totalTurnTimeSeconds = civilization.totalTurnTimeSeconds
        turnsPlayedAsHuman = civilization.turnsPlayedAsHuman
        isAlive = civilization.isAlive()
    }
}

enum class CivFlags {
    CityStateGreatPersonGift,
    TurnsTillCityStateElection,
    TurnsTillNextDiplomaticVote,
    ShowDiplomaticVotingResults,
    ShouldResetDiplomaticVotes,
    RecentlyBullied,
    TurnsTillCallForBarbHelp,
    RevoltSpawning,
}
