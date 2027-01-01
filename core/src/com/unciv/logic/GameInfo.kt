package com.unciv.logic

import com.badlogic.gdx.Gdx
import com.unciv.Constants
import com.unciv.GUI
import com.unciv.UncivGame
import com.unciv.json.json
import com.unciv.logic.BackwardCompatibility.convertFortify
import com.unciv.logic.BackwardCompatibility.ensureUnitIds
import com.unciv.logic.BackwardCompatibility.migrateGreatGeneralPools
import com.unciv.logic.BackwardCompatibility.migrateToTileHistory
import com.unciv.logic.BackwardCompatibility.reconcileGreatPersonPoints
import com.unciv.logic.BackwardCompatibility.removeMissingModReferences
import com.unciv.logic.GameInfoPreview.Companion.randomGameId
import com.unciv.logic.automation.Timers.Companion.timeThis
import com.unciv.logic.automation.civilization.BarbarianManager
import com.unciv.logic.city.City
import com.unciv.logic.civilization.*
import com.unciv.logic.civilization.managers.TechManager
import com.unciv.logic.civilization.managers.TurnManager
import com.unciv.logic.civilization.managers.VictoryManager
import com.unciv.logic.github.Github.repoNameToFolderName
import com.unciv.logic.map.MapShape
import com.unciv.logic.map.TileMap
import com.unciv.logic.map.tile.Tile
import com.unciv.models.Religion
import com.unciv.models.metadata.GameParameters
import com.unciv.models.ruleset.GlobalUniques
import com.unciv.models.ruleset.Ruleset
import com.unciv.models.ruleset.RulesetCache
import com.unciv.models.ruleset.Speed
import com.unciv.models.ruleset.nation.Difficulty
import com.unciv.models.ruleset.tile.TileResource
import com.unciv.models.ruleset.unique.IHasUniques
import com.unciv.models.ruleset.unique.UniqueType
import com.unciv.models.translations.tr
import com.unciv.ui.audio.MusicMood
import com.unciv.ui.audio.MusicTrackChooserFlags
import com.unciv.logic.files.FileConversions
import com.unciv.models.InternationalProject
import com.unciv.models.ruleset.Building
import com.unciv.ui.screens.worldscreen.status.NextTurnProgress
import com.unciv.utils.DebugUtils
import com.unciv.utils.debug
import com.unciv.utils.pseudoRandomUuid
import yairm210.purity.annotations.Cache
import yairm210.purity.annotations.Readonly
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.*
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.time.Clock
import kotlin.time.Instant


/**
 * A class that implements this interface is part of [GameInfo] serialization, i.e. save files.
 *
 * ### Clarification: *only* for classes that are serialized and deserialized - *not* pure Ruleset files.
 *
 * #### Compatibility:
 * When you change the structure of any class with this interface in a way which makes it impossible
 * to load the new saves from an older game version, increment [CompatibilityVersion.CURRENT_COMPATIBILITY_NUMBER]!
 * And don't forget to add backwards compatibility for the previous format.
 *
 * #### Rules:
 * - Enum classes are always serialized like primitives, any additional fields are ignored. Therefore marking them makes no technical sense, but the unit test tolerates it.
 * - If the class also implements Json.Serializable, then the rules below do not apply, that implementation is entirely responsible.
 * - Exclude all fields that do not need to be saved with [`@Transient`][Transient].
 * - Take care with `by lazy` fields - those must **never** be serialized. Use `@delegate:Transient` to exclude them.
 * - Properties without backing field (val foo get() = without referencing `field` or `val bar by ::foo`) are always fine - they're never serialized.
 * - Types of serialized fields must be primitives, enums, other classes marked `IsPartOfGameInfoSerialization`, or collections of those.
 * - All types involved in a field's type should be **non-abstract**: No interfaces. The `List`, see below.
 * - Keys in Maps must be String. Sets are fine even though they are a Map internally.
 * - Do not serialize any `Sequence` - should be obvious!
 *
 * #### Explanation for the non-abstract rule
 * Reminder: In all subclasses, do use only actual Collection types, not abstractions like
 * `= mutableSetOf<Something>()`. That would make the reflection type of the field an interface, which
 * hides the actual implementation from Gdx Json, so it will not try to call a no-args constructor but
 * will instead deserialize a List in the jsonData.isArray() -> isAssignableFrom(Collection) branch of readValue:
 * https://github.com/libgdx/libgdx/blob/75612dae1eeddc9611ed62366858ff1d0ac7898b/gdx/src/com/badlogic/gdx/utils/Json.java#L1111
 * .. which will crash later (when readFields actually assigns it) - unless the interface actually was `List`.
 */
interface IsPartOfGameInfoSerialization


data class VictoryData(
    val winningCiv: String,
    val victoryType: String,
    val victoryTurn: Int
) : IsPartOfGameInfoSerialization {
    @Suppress("unused")  // used by json serialization
    constructor() : this("", "", 0)
    constructor(winningCiv: Civilization, victoryType: String, victoryTurn: Int) : this(winningCiv.civID, victoryType, victoryTurn) {
        this.winningCivObject = winningCiv
    }
    @Transient
    lateinit var winningCivObject: Civilization
}

/** The virtual world the users play in */
class GameInfo : IsPartOfGameInfoSerialization, HasGameInfoSerializationVersion {
    //region Fields - Serialized

    /** Version that saved the game, set in [UncivFiles.gameInfoToString][com.unciv.logic.files.UncivFiles.gameInfoToString]. */
    override var version = CompatibilityVersion.FIRST_WITHOUT

    var civilizations = ArrayList<Civilization>()
    var barbarians = BarbarianManager()
    var religions: HashMap<String, Religion> = hashMapOf()
    var internationalProjects: HashMap<String, InternationalProject> = hashMapOf()
    var difficulty = "Chieftain" // difficulty is game-wide, think what would happen if 2 human players could play on different difficulties?
    var tileMap: TileMap = TileMap()
    var gameParameters = GameParameters()
    var turns = 0
    var oneMoreTurnMode = false
    var currentPlayer = ""
    var currentTurnStartTime = Clock.System.now().toEpochMilliseconds()
    var gameId = randomGameId()
    var checksum = ""
    private var lastUnitId = 0

    var victoryData: VictoryData? = null

    /** Maps a civ to the civ they voted for - `null` on the value side means they abstained */
    var diplomaticVictoryVotesCast = HashMap<String, String?>()
    /** `true` once the results of the current vote have been processed by [processDiplomaticVictory].
     *  Reset together with [diplomaticVictoryVotesCast] when the votes are cleared for the next round
     *  (see `TurnManager.handleDiplomaticVictoryFlags`). Must be carried over by [clone]. */
    var diplomaticVictoryVotesProcessed = false

    /** The turn the replay history started recording.
     *
     *  *   `-1` means the game was serialized with an older version without replay
     *  *   `0`  would be the normal value in any newer game
     *      (remember gameParameters.startingEra is not implemented through turns starting > 0)
     *  *   `>0` would be set by compatibility migration, handled in [BackwardCompatibility.migrateToTileHistory]
     *
     *  @see [com.unciv.logic.map.tile.TileHistory]
     */
    var historyStartTurn = -1

    /**
     * Keep track of a custom location this game was saved to _or_ loaded from, using it as the default custom location for any further save/load attempts.
     */
    @Volatile
    var customSaveLocation: String? = null

    /** List of unit names that have been taken in this game from UnitNameGroups.json. */
    var unitNamesTaken = ArrayList<String>()

    //endregion
    //region Fields - Transient

    @Transient
    private lateinit var difficultyObject: Difficulty // Since this is static game-wide, and was taking a large part of nextTurn

    /** [IHasUniques.isUnavailableBySettings] is a pure function of game-start constants (game parameters,
     *  starting era, mod options) - it cannot change during a game - yet it is re-evaluated per building/unit
     *  on every construction-candidacy check ([getRejectionReasons]). Memoize it per rule object.
     *  ConcurrentHashMap because rejection reasons are queried from both the game thread and the render thread. */
    @Transient @Cache
    private val settingsUnavailability = ConcurrentHashMap<IHasUniques, Boolean>()

    @Readonly
    fun isUnavailableBySettingsCached(obj: IHasUniques): Boolean =
        settingsUnavailability.computeIfAbsent(obj) { it.isUnavailableBySettings(this) }

    @Readonly
    fun getInternationalProject(name: String?): InternationalProject? =
        internationalProjects[name]

    fun getOrCreateInternationalProject(name: String): InternationalProject {
        val project = internationalProjects.getOrPut(name) { InternationalProject(name) }
        project.setTransients(this)
        return project
    }

    fun initializeInternationalProjects() {
        for (building in ruleset.buildings.values) {
            if (building.type == Building.BuildingType.InternationalProject)
                getOrCreateInternationalProject(building.name)
        }
    }

    @Transient
    lateinit var speed: Speed

    @Transient
    private lateinit var combinedGlobalUniques: GlobalUniques

    @Transient
    lateinit var currentPlayerCiv: Civilization // this is called thousands of times, no reason to search for it with a find{} every time

    /** This is used in multiplayer games, where I may have a saved game state on my phone
     * that is inconsistent with the saved game on the cloud */
    @Transient
    var isUpToDate = false

    @Transient
    lateinit var ruleset: Ruleset

    /** Simulate until any player wins,
     *  or turns exceeds indicated number
     *  Does not update World View until finished.
     *  Should be set manually on each new game start.
     */
    @Transient
    var simulateMaxTurns: Int = 1000
    @Transient
    var simulateUntilWin = false

    @Transient
    var spaceResources = HashSet<String>()

    //endregion
    //region Pure functions

    fun clone(): GameInfo {
        val toReturn = GameInfo()
        toReturn.tileMap = tileMap.clone()
        toReturn.civilizations = civilizations.asSequence()
            .map { it.clone() }
            .toCollection(ArrayList(civilizations.size))
        toReturn.barbarians = barbarians.clone()
        toReturn.religions.putAll(religions.asSequence().map { it.key to it.value.clone() })
        toReturn.internationalProjects.putAll(internationalProjects.asSequence().map { it.key to it.value.clone() })
        toReturn.currentPlayer = currentPlayer
        toReturn.currentTurnStartTime = currentTurnStartTime
        toReturn.turns = turns
        toReturn.difficulty = difficulty
        toReturn.gameParameters = gameParameters
        toReturn.gameId = gameId
        toReturn.diplomaticVictoryVotesCast.putAll(diplomaticVictoryVotesCast)
        toReturn.diplomaticVictoryVotesProcessed = diplomaticVictoryVotesProcessed
        toReturn.oneMoreTurnMode = oneMoreTurnMode
        toReturn.customSaveLocation = customSaveLocation
        toReturn.victoryData = victoryData?.copy()
        toReturn.historyStartTurn = historyStartTurn
        toReturn.lastUnitId = lastUnitId
        toReturn.unitNamesTaken.addAll(unitNamesTaken)

        return toReturn
    }

    @Synchronized // Important - duplicate unit ID's have been observed during debugging.
    fun getNextUnitId(): Int {
        return ++lastUnitId
    }

    /** ***Only*** for [BackwardCompatibility.ensureUnitIds] */
    fun ensureLastUnitId() {
        if (lastUnitId != 0) return
        lastUnitId = tileMap.values.asSequence()
            .flatMap { it.getUnits() }.maxOfOrNull { it.id }?.coerceAtLeast(0) ?: 0
    }

    fun getPlayerToViewAs(): Civilization {
        if (!gameParameters.isOnlineMultiplayer) return getCurrentPlayerCivilization() // non-online, play as human player
        val userId = UncivGame.Current.settings.multiplayer.getUserId()

        // Iterating on all civs, starting from the the current player, gives us the one that will have the next turn
        // This allows multiple civs from the same UserID
        if (civilizations.any { it.playerId == userId }) {
            var civIndex = civilizations.map { it.civID }.indexOf(currentPlayer)
            while (true) {
                val civToCheck = civilizations[civIndex % civilizations.size]
                if (civToCheck.playerId == userId) return civToCheck
                civIndex++
            }
        } else {
            // you aren't anyone. How did you even get this game? Can you spectate?
            return getSpectator(userId)
        }
    }

    @Transient
    var civMap: Map<String, Civilization> = mapOf()
        private set
        get() {
            if (field.isEmpty()) updateCivMap()
            return field
        }
    
    fun clearCivilizations() {
        civilizations.clear()
        civMap = mapOf()
    }
    
    fun updateCivMap() {
        civMap = civilizations.associateBy { it.civID }
    }

    /** Get a civ by name
     *  @throws NoSuchElementException if no civ of that name is in the game (alive or dead)! */
    @Readonly
    fun getCivilization(civID: String) = civMap[civID]
        ?: civilizations.first { it.civID == civID } // This is for spectators who are added in later, artificially

    /** Get a civ by name
     *  @return ``null`` if no civ of that name is in the game (alive or dead)! */
    @Readonly
    fun getCivilizationOrNull(civID: String) = civMap[civID]
        ?: civilizations.firstOrNull { it.civID == civID }

    fun getCurrentPlayerCivilization() = currentPlayerCiv
    fun getCivilizationsAsPreviews() = civilizations.map { it.asPreview() }.toMutableList()
    /** Get barbarian civ
     *  @throws NoSuchElementException in no-barbarians games! */
    @Readonly fun getBarbarianCivilization() = getCivilization(Constants.barbarians)
    @Readonly fun getDifficulty() = difficultyObject
    /** Access a cached `GlobalUniques` that combines the [ruleset]'s [globalUniques][Ruleset.globalUniques]
     *  with the Uniques of the chosen [speed] and [difficulty][getDifficulty] */
    @Readonly fun getGlobalUniques() = combinedGlobalUniques

    /** @return Sequence of all cities in game, both major civilizations and city states */
    @Readonly fun getCities() = civilizations.asSequence().flatMap { it.cities }
    @Readonly fun getAliveCityStates() = civilizations.filter { it.isAlive() && it.isCityState }
    @Readonly fun getAliveMajorCivs() = civilizations.filter { it.isAlive() && it.isMajorCiv }

    /** Gets civilizations in their commonly used order - City-states last,
     *  otherwise alphabetically by culture and translation. [civToSortFirst] can be used to force
     *  a specific Civilization to be listed first.
     *
     *  Barbarians and Spectators always excluded, other filter criteria are [includeCityStates],
     *  [includeDefeated] and optionally an [additionalFilter].
     */
    fun getCivsSorted(
        includeCityStates: Boolean = true,
        includeDefeated: Boolean = false,
        civToSortFirst: Civilization? = null,
        additionalFilter: ((Civilization) -> Boolean)? = null
    ): Sequence<Civilization> {
        val collator = GUI.getSettings().getCollatorFromLocale()
        return civilizations.asSequence()
            .filterNot {
                it.isBarbarian ||
                it.isSpectator ||
                !includeDefeated && it.isDefeated() ||
                !includeCityStates && it.isCityState ||
                additionalFilter?.invoke(it) == false
            }
            .sortedWith(
                compareBy<Civilization> { it != civToSortFirst }
                    .thenByDescending { it.isMajorCiv }
                    .thenBy(collator) { it.civName.tr(hideIcons = true) }
            )
    }

    /** Returns the first spectator for a [playerId] or creates one if none found */
    fun getSpectator(playerId: String): Civilization {
        val gameSpectatorCiv = civilizations.firstOrNull {
            it.isSpectator && it.playerId == playerId
        }
        return gameSpectatorCiv ?: createTemporarySpectatorCiv(playerId)

    }

    private fun createTemporarySpectatorCiv(playerId: String) = Civilization(Constants.spectator).also {
        it.playerType = PlayerType.Human
        it.playerId = playerId
        it.playerMinutesBeforeForceResign = gameParameters.minutesUntilForceResign
        civilizations.add(it)
        civMap = (civMap as LinkedHashMap).apply { set(it.civID, it) }
        it.gameInfo = this
        it.setNationTransient()
        it.cache.updateState()
        it.cache.updateViewableTiles()
        it.setTransients()
    }

    @Readonly
    fun isReligionEnabled(): Boolean {
        if (ruleset.eras[gameParameters.startingEra]!!.hasUnique(UniqueType.DisablesReligion)) return false
        if (ruleset.modOptions.hasUnique(UniqueType.DisableReligion)) return false
        return true
    }

    @Readonly fun isEspionageEnabled(): Boolean = gameParameters.espionageEnabled

    @Readonly
    private fun getEquivalentTurn(): Int {
        val totalTurns = speed.numTotalTurns()
        val startPercent = ruleset.eras[gameParameters.startingEra]!!.startPercent
        return turns + (totalTurns * startPercent / 100)
    }

    @Readonly fun getYear(turnOffset: Int = 0) = speed.turnToYear(getEquivalentTurn() + turnOffset).toInt()

    fun calculateChecksum(): String {
        val oldChecksum = checksum
        checksum = "" // Checksum calculation cannot include old checksum, obvs
        val bytes = MessageDigest
            .getInstance("SHA-1")
            .digest(json().toJson(this).toByteArray(Charsets.UTF_8))
        checksum = oldChecksum
        return FileConversions.encode(bytes)
    }

    //endregion
    //region State changing functions

    // Do we automatically simulate until N turn?
    @Readonly
    fun isSimulation(): Boolean = turns < DebugUtils.SIMULATE_UNTIL_TURN
            || turns < simulateMaxTurns && simulateUntilWin

    // Records the ranking stats of all major civs
    private fun recordRankingStats() {
        for (civ in civilizations) {
            if (!civ.isMajorCiv || !civ.isAlive()) continue
            // Force uses a transient cache that is not invalidated on combat losses during other civs' turns
            civ.resetMilitaryMightCache()
            civ.statsHistory.recordRankingStats(civ)
        }
    }

    /**
     *  Advance a turn, running automation for AI players, stopping for human players
     *  @param progressBar Optional reference to UI widget either provided by [WorldScreen.nextTurn][com.unciv.ui.screens.worldscreen.WorldScreen.nextTurn] or `null` when simulating
     *  @param shouldGainTime on a multiplayer game, if true, makes the player whose turn is ended recover time to play before risking getting forced to resign, 'false' by default 
     */
    fun nextTurn(progressBar: NextTurnProgress? = null, shouldGainTime: Boolean = false): Unit = timeThis("GameInfo.nextTurn") {
        var player = currentPlayerCiv
        var playerIndex = civilizations.indexOf(player)

        if (player.isHuman() && player.isAlive()) {
            val elapsed = Clock.System.now() - Instant.fromEpochMilliseconds(currentTurnStartTime)
            player.totalTurnTimeSeconds += elapsed.inWholeSeconds.toInt()
            player.turnsPlayedAsHuman++
        }

        if (gameParameters.isOnlineMultiplayer) updateMinutesBeforeForceResign(player, shouldGainTime)
        // We rotate Players in cycle: 1,2...N,1,2...
        fun setNextPlayer() {
            playerIndex = (playerIndex + 1) % civilizations.size
            if (playerIndex == 0) {
                recordRankingStats()
                turns++
                if (DebugUtils.SIMULATE_UNTIL_TURN != 0)
                    debug("Starting simulation of turn %s", turns)
            }
            player = civilizations[playerIndex]
        }


        // Ending current player's turn
        //  (Check is important or else switchTurn
        //  would skip a turn if an AI civ calls nextTurn
        //  this happens when resigning a multiplayer game)
        if (player.isHuman()) {
            TurnManager(player).endTurn(progressBar)
            setNextPlayer()
        }


        val isOnline = gameParameters.isOnlineMultiplayer

        // Skip the player if we are playing hotseat
        // If all hotseat players are defeated then skip all but the first one
        @Readonly
        fun shouldAutoProcessHotseatPlayer(): Boolean =
            !isOnline &&
            player.isDefeated() && (civilizations.any { it.isHuman() && it.isAlive() }
                || civilizations.first { it.isHuman() } != player)

        // Skip all spectators and defeated players
        // If all players are defeated then let the first player control next turn
        @Readonly
        fun shouldAutoProcessOnlinePlayer(): Boolean =
            isOnline && (player.isSpectator || player.isDefeated() &&
                (civilizations.any { it.isHuman() && it.isAlive() }
                    || civilizations.first { it.isHuman() } != player))

        // We process player automatically if:
        while (isSimulation() ||                    // simulation is active
                player.isAI() ||                    // or player is AI
            shouldAutoProcessHotseatPlayer() ||     // or a player is defeated in hotseat
            shouldAutoProcessOnlinePlayer())        // or player is online spectator
        {

            // Starting preparations
            TurnManager(player).startTurn(progressBar)

            // Automation done here
            TurnManager(player).automateTurn()

            val worldScreen = UncivGame.Current.worldScreen
            // Do we need to break if player won?
            if (simulateUntilWin && (player.victoryManager.hasWon() || simulateMaxTurns in 1..turns
                    || getAliveMajorCivs().isEmpty())) {
                simulateUntilWin = false
                simulateMaxTurns = 0
                worldScreen?.autoPlay?.stopAutoPlay()
                break
            }

            // Do we need to stop AutoPlay?
            if (worldScreen != null && worldScreen.autoPlay.isAutoPlaying() && player.victoryManager.hasWon() && !oneMoreTurnMode)
                worldScreen.autoPlay.stopAutoPlay()

            // Clean up
            TurnManager(player).endTurn(progressBar)

            // To the next player
            setNextPlayer()
        }

        if (turns == DebugUtils.SIMULATE_UNTIL_TURN)
            DebugUtils.SIMULATE_UNTIL_TURN = 0

        // We found a human player, so we are making them current
        currentTurnStartTime = System.currentTimeMillis()
        currentPlayer = player.civID
        currentPlayerCiv = player

        // Starting their turn
        TurnManager(player).startTurn(progressBar)

        // No popups for spectators
        if (currentPlayerCiv.isSpectator)
            currentPlayerCiv.popupAlerts.clear()

        // Play some nice music TODO: measuring actual play time might be nicer
        if (turns % 10 == 0 && Gdx.app != null)
            UncivGame.Current.musicController.chooseTrack(
                currentPlayerCiv.civName,
                MusicMood.peaceOrWar(currentPlayerCiv.isAtWar()), MusicTrackChooserFlags.setNextTurn
            )

        // Start our turn immediately before the player can make decisions - affects
        // whether our units can commit automated actions and then be attacked immediately etc.
        notifyOfCloseEnemyUnits(player)

        // This would belong at the end of TurnManager.startTurn, but needs to come after notifyOfCloseEnemyUnits
        player.notificationCountAtStartTurn = player.notifications.size
    }

    private fun updateMinutesBeforeForceResign(player: Civilization, shouldGainTime: Boolean) {
        // Update remaining time before the player who's turn is ending can be forced to resign
        val turnStart = Instant.fromEpochMilliseconds(currentTurnStartTime)
        val timeUsed = (Clock.System.now() - turnStart).inWholeMinutes.toInt()
        val timeRegained = if (shouldGainTime) gameParameters.minutesRecoveredPerTurn else 0
        val rawNewTime = player.playerMinutesBeforeForceResign - timeUsed + timeRegained
        val maxNewTime = gameParameters.minutesUntilForceResign
        player.playerMinutesBeforeForceResign = rawNewTime.coerceIn(0, maxNewTime)
    }

    private fun notifyOfCloseEnemyUnits(thisPlayer: Civilization) {
        val enemyUnitsCloseToTerritory = thisPlayer.viewableTiles
            .filter {
                it.militaryUnit != null && it.militaryUnit!!.civ != thisPlayer
                        && thisPlayer.isAtWarWith(it.militaryUnit!!.civ)
                        && (it.getOwner() == thisPlayer || it.neighbors.any { neighbor -> neighbor.getOwner() == thisPlayer }
                        && it.militaryUnit!!.isVisibleTo(thisPlayer))
            }

        // enemy units IN our territory
        addEnemyUnitNotification(
            thisPlayer,
            enemyUnitsCloseToTerritory.filter { it.getOwner() == thisPlayer },
            "in"
        )
        // enemy units NEAR our territory
        addEnemyUnitNotification(
            thisPlayer,
            enemyUnitsCloseToTerritory.filter { it.getOwner() != thisPlayer },
            "near"
        )

        addBombardNotification(
            thisPlayer,
            thisPlayer.cities.filter { city ->
                city.canBombard() &&
                    enemyUnitsCloseToTerritory.any { tile -> tile.aerialDistanceTo(city.getCenterTile()) <= city.getBombardRange() }
            }
        )
    }

    fun processDiplomaticVictory() {
        if (diplomaticVictoryVotesProcessed) return
        for (civInfo in civilizations) {
            if (civInfo.victoryManager.hasEnoughVotesForDiplomaticVictory()) {
                civInfo.victoryManager.hasEverWonDiplomaticVote = true
            }
        }
        diplomaticVictoryVotesProcessed = true
    }

    /** @return `true` if someone has won - checks existing [victoryData] and each civ's [VictoryManager.getVictoryTypeAchieved] */
    fun checkForVictory(): Boolean {
        if (victoryData != null) return true
        for (civ in civilizations) {
            TurnManager(civ).updateWinningCiv()
            if (victoryData != null) return true
        }
        return false
    }

    private fun addEnemyUnitNotification(thisPlayer: Civilization, tiles: List<Tile>, inOrNear: String) {
        // don't flood the player with similar messages. instead cycle through units by clicking the message multiple times.
        if (tiles.size < 3) {
            for (tile in tiles) {
                val unitName = tile.militaryUnit!!.name
                thisPlayer.addNotification("An enemy [$unitName] was spotted $inOrNear our territory", tile.position, NotificationCategory.War, NotificationIcon.War, unitName)
            }
        } else {
            val positions = tiles.asSequence().map { it.position }
            thisPlayer.addNotification("[${tiles.size}] enemy units were spotted $inOrNear our territory", LocationAction(positions.map { it }), NotificationCategory.War, NotificationIcon.War)
        }
    }

    private fun addBombardNotification(thisPlayer: Civilization, cities: List<City>) {
        if (cities.size < 3) {
            for (city in cities)
                thisPlayer.addNotification("Your city [${city.name}] can bombard the enemy!", MapUnitAction(city.location), NotificationCategory.War, NotificationIcon.City, NotificationIcon.Crosshair)
        } else {
            val notificationActions = cities.asSequence().map { MapUnitAction(it.location) }
            thisPlayer.addNotification("[${cities.size}] of your cities can bombard the enemy!", notificationActions,  NotificationCategory.War, NotificationIcon.City, NotificationIcon.Crosshair)
        }
    }

    /** Generate and show a notification pointing out resources.
     *  Used by [addTechnology][TechManager.addTechnology] and [ResourcesOverviewTab][com.unciv.ui.screens.overviewscreen.ResourcesOverviewTab]
     * @param maxDistance from next City, 0 removes distance limitation.
     * @param filter optional tile filter predicate, e.g. to exclude foreign territory.
     * @return `false` if no resources were found and no notification was added.
     * @see getExploredResourcesNotification
     */
    fun notifyExploredResources(
        civInfo: Civilization,
        resourceName: String,
        maxDistance: Int = Int.MAX_VALUE,
        filter: (Tile) -> Boolean = { true }
    ): Boolean {
        val notification = getExploredResourcesNotification(civInfo, resourceName, maxDistance, filter)
            ?: return false
        civInfo.notifications.add(notification)
        return true
    }
    /** Generate and show a notification pointing out resources.
     *  Used by [addTechnology][TechManager.addTechnology] and [ResourcesOverviewTab][com.unciv.ui.screens.overviewscreen.ResourcesOverviewTab]
     * @param maxDistance from next City, 0 removes distance limitation.
     * @param filter optional tile filter predicate, e.g. to exclude foreign territory.
     * @return `false` if no resources were found and no notification was added.
     * @see getExploredResourcesNotification
     */
    fun notifyExploredResources(
        civInfo: Civilization,
        resource: TileResource,
        maxDistance: Int = Int.MAX_VALUE,
        filter: (Tile) -> Boolean = { true }
    ): Boolean {
        val notification = getExploredResourcesNotification(civInfo, resource, maxDistance, filter)
            ?: return false
        civInfo.notifications.add(notification)
        return true
    }

    /** Generate a notification pointing out resources. Only researched Resources are considered.
     * @param maxDistance from next City, default removes distance limitation.
     * @param filter optional tile filter predicate, e.g. to exclude foreign territory.
     * @return `null` if no resources were found, otherwise a Notification instance.
     * @see notifyExploredResources
     */
    fun getExploredResourcesNotification(
        civ: Civilization,
        resourceName: String,
        maxDistance: Int = Int.MAX_VALUE,
        filter: (Tile) -> Boolean = { true }
    ): Notification? {
        val resource = ruleset.tileResources[resourceName]
        return getExploredResourcesNotification(civ, resource, maxDistance, filter)
    }

    /** Generate a notification pointing out resources. Only researched Resources are considered.
     * @param maxDistance from next City, default removes distance limitation.
     * @param filter optional tile filter predicate, e.g. to exclude foreign territory.
     * @return `null` if no resources were found, otherwise a Notification instance.
     * @see notifyExploredResources
     */
    fun getExploredResourcesNotification(
        civ: Civilization,
        resource: TileResource?,
        maxDistance: Int = Int.MAX_VALUE,
        filter: (Tile) -> Boolean = { true }
    ): Notification? {
        if (!civ.canSeeResource(resource)) return null

        data class CityTileAndDistance(val city: City, val tile: Tile, val distance: Int)

        // Include your city-state allies' cities with your own for the purpose of showing the closest city
        val relevantCities: Sequence<City> = civ.cities.asSequence() +
            civ.getKnownCivs()
                .filter { it.isCityState && it.allyCiv == civ }
                .flatMap { it.cities }

        // All sources of the resource on the map, using a city-state's capital center tile for the CityStateOnlyResource types
        val exploredRevealTiles: Sequence<Tile> =
                if (resource.hasUnique(UniqueType.CityStateOnlyResource)) {
                    // Look for matching mercantile CS centers
                    getAliveCityStates()
                        .asSequence()
                        .filter { it.cityStateResource == resource.name }
                        .map { it.getCapital()!!.getCenterTile() }
                } else {
                    tileMap.values
                        .asSequence()
                        .filter { it.tileResource == resource }
                }

        // Apply all filters to the above collection and sort them by distance to closest city
        val exploredRevealInfo = exploredRevealTiles
            .filter { civ.hasExplored(it) }
            .flatMap { tile ->
                relevantCities
                    .map { city ->
                        // build a full cross join all revealed tiles * civ's cities (should rarely surpass a few hundred)
                        // cache distance for each pair as sort will call it ~ 2n log n times
                        // should still be cheaper than looking up 'the' closest city per reveal tile before sorting
                        CityTileAndDistance(city, tile, tile.aerialDistanceTo(city.getCenterTile()))
                    }
            }
            .filter { it.distance <= maxDistance && filter(it.tile) }
            // We still want to report tiles on our own territory before those of our cs-allies
            .sortedWith(compareBy<CityTileAndDistance> { it.city.civ != civ }.thenBy { it.distance })
            .distinctBy { it.tile }

        val chosenCity = exploredRevealInfo.firstOrNull()?.city
            ?: return null
        val positions = exploredRevealInfo
            // re-sort to a more pleasant display order
            .sortedWith(compareBy { it.tile.aerialDistanceTo(chosenCity.getCenterTile()) })
            .map { it.tile.position }

        val positionsCount = positions.count()
        val text = if (positionsCount == 1)
            "[${resource.name}] revealed near [${chosenCity.name}]"
        else
            "[$positionsCount] sources of [${resource.name}] revealed, e.g. near [${chosenCity.name}]"

        return Notification(text, arrayOf("ResourceIcons/${resource.name}"),
            LocationAction(positions.map { it }).asIterable(), NotificationCategory.General)
    }

    // All cross-game data which needs to be altered (e.g. when removing or changing a name of a building/tech)
    // will be done here, and not in Civilization.setTransients or City
    fun setTransients()  {
        tileMap.gameInfo = this

        // [TEMPORARY] Convert old saves to newer ones by moving base rulesets from the mod list to the base ruleset field
        convertOldSavesToNewSaves()

        // Cater for the mad modder using trailing '-' in their repo name - convert the mods list so
        // it requires our new, Windows-safe local name (no trailing blanks)
        for ((oldName, newName) in gameParameters.mods.map { it to it.repoNameToFolderName(onlyOuterBlanks = true) }) {
            if (newName == oldName) continue
            gameParameters.mods.remove(oldName)
            gameParameters.mods.add(newName)
        }

        // Try to fix mods that are displayed in save with - but when downloaded it's replaced with a space
        if (gameParameters.baseRuleset !in RulesetCache && gameParameters.baseRuleset.replace("-", " ") in RulesetCache) {
            gameParameters.baseRuleset = gameParameters.baseRuleset.replace("-", " ")
        }

        for (mod in gameParameters.mods) {
            if (mod !in RulesetCache && mod.replace("-", " ") in RulesetCache) {
                gameParameters.mods.remove(mod)
                gameParameters.mods.add(mod.replace("-", " "))
            }
        }
        
        ruleset = RulesetCache.getComplexRuleset(gameParameters)
        
        // any mod the saved game lists that is currently not installed causes null pointer
        // exceptions in this routine unless it contained no new objects or was very simple.
        // Player's fault, so better complain early:
        val missingMods = (listOf(gameParameters.baseRuleset) + gameParameters.mods)
            .filterNot { it in ruleset.mods }
        if (missingMods.isNotEmpty())
            throw MissingModsException(missingMods)

        removeMissingModReferences()
        victoryData?.also { it.winningCivObject = getCivilization(it.winningCiv) }

        for (baseUnit in ruleset.units.values)
            baseUnit.setRuleset(ruleset)

        for (building in ruleset.buildings.values)
            building.ruleset = ruleset

        // This needs to go before tileMap.setTransients, as units need to access
        // the nation of their civilization when setting transients
        for (civInfo in civilizations) civInfo.gameInfo = this
        for (civInfo in civilizations) {
            civInfo.setNationTransient()
            civInfo.cache.updateState()
        }
        // must be done before updating tileMap, since unit uniques depend on civ uniques depend on allied city-state uniques depend on diplomacy
        for (civInfo in civilizations) {
            for (diplomacyManager in civInfo.diplomacy.values) {
                diplomacyManager.civInfo = civInfo
                diplomacyManager.updateHasOpenBorders()
            }
        }

        // combinedGlobalUniques needs to be set before tileMap.setTransients!
        setGlobalTransients()
        initializeInternationalProjects()

        tileMap.setTransients(ruleset)

        // Temporary - All games saved in 4.12.15 turned into 'hexagonal non world wrapped'
        // Here we attempt to fix that

        // How do we recognize a rectangle? By having many tiles at the lowest edge
        val tilesWithLowestRow = tileMap.tileList.groupBy { it.getRow() }.minBy { it.key }.value
        if (tilesWithLowestRow.size > 2) tileMap.mapParameters.shape = MapShape.rectangular

        if (currentPlayer == "") {
            currentPlayerCiv =
                if (gameParameters.isOnlineMultiplayer) civilizations.first { it.isHuman() && !it.isSpectator } // For MP, spectator doesn't get a 'turn'
                else civilizations.first { it.isHuman() } // for non-MP games, you can be a spectator of an AI-only match, and you *do* get a turn, sort of
            currentPlayer = currentPlayerCiv.civID
        } else currentPlayerCiv = getCivilization(currentPlayer)

        for (religion in religions.values) religion.setTransients(this)

        for (civInfo in civilizations) civInfo.setTransients()
        tileMap.setNeutralTransients() // has to happen after civInfo.setTransients() sets owningCity

        convertFortify()

        updateCivilizationState()

        spaceResources.clear()
        spaceResources.addAll(ruleset.buildings.values.filter { it.hasUnique(UniqueType.SpaceshipPart) }
            .flatMap { it.getResourceRequirementsPerTurn().keys })
        // Spaceship parts are UNITS in the base ruleset (SS Booster etc., each requiring Aluminum).
        spaceResources.addAll(ruleset.units.values.filter { it.hasUnique(UniqueType.SpaceshipPart) }
            .flatMap { it.getResourceRequirementsPerTurn().keys })
        spaceResources.addAll(ruleset.victories.values.flatMap { it.requiredSpaceshipParts })

        barbarians.setTransients(this)

        migrateToTileHistory()
        migrateGreatGeneralPools()
        reconcileGreatPersonPoints()
        ensureUnitIds()
    }

    fun setGlobalTransients() {
        fun Difficulty.estimateDifficulty() = buildingCostModifier + policyCostModifier + researchCostModifier + unhappinessModifier -
            aiBuildingCostModifier - aiUnitCostModifier - aiUnhappinessModifier
        difficultyObject = ruleset.difficulties[difficulty]
            ?: ruleset.difficulties.values.maxByOrNull { it.estimateDifficulty() }
            ?: throw UncivShowableException("Invalid game: Specifies a ruleset with no entries for [Difficulty]")
        speed = ruleset.speeds[gameParameters.speed]
            ?: when {
                ruleset.speeds.isEmpty() ->
                    throw UncivShowableException("Invalid game: Specifies a ruleset with no entries for [Speed]")
                gameParameters.isOnlineMultiplayer -> {
                    // Save-file speed is untrusted; keep the shown name bounded.
                    val reportedSpeed = gameParameters.speed.take(64)
                    throw UncivShowableException(
                        "Game speed [$reportedSpeed] is missing from your local ruleset. Please check your ruleset or mod version before retrying."
                    )
                }
                // Single-player: fall back to the middle-of-the-pack speed, the one whose general modifier is closest to 1
                else ->
                    ruleset.speeds.values.minBy { abs(it.modifier - 1f) }
            }

        combinedGlobalUniques = GlobalUniques.combine(ruleset.globalUniques, speed, difficultyObject)
    }

    private fun updateCivilizationState():Unit = timeThis("GameInfo.updateCivilizationState") {
        for (civInfo in civilizations.asSequence()
            // update city-state resource first since the happiness of major civ depends on it.
            // See issue: https://github.com/yairm210/Unciv/issues/7781
            .sortedByDescending { it.isCityState }
        ) {
            for (unit in civInfo.units.getCivUnits())
                unit.updateVisibleTiles(false) // this needs to be done after all the units are assigned to their civs and all other transients are set
            if (civInfo.playerType == PlayerType.Human)
                civInfo.exploredRegion.setMapParameters(tileMap.mapParameters) // Required for the correct calculation of the explored region on world wrap maps

            civInfo.cache.updateOurTiles()
            civInfo.cache.updateSightAndResources() // only run ONCE and not for each unit - this is a huge performance saver!

            // Since this depends on the cities of ALL civilizations,
            // we need to wait until we've set the transients of all the cities before we can run this.
            // Hence why it's not in CivInfo.setTransients().
            civInfo.cache.updateCitiesConnectedToCapital(true)

            // We need to determine the GLOBAL happiness state in order to determine the city stats
            for (city in civInfo.cities) {
                city.cityStats.updateTileStats() // Some nat wonders can give happiness!
                city.cityStats.updateCityHappiness(
                    city.cityConstructions.getStats()
                )
            }

            for (city in civInfo.cities) {
                /** We remove constructions from the queue that aren't defined in the ruleset.
                 * This can lead to situations where the city is puppeted and had its construction removed, and there's no way to user-set it
                 * So for cities like those, we'll auto-set the construction
                 * Also set construction for human players who have automate production turned on
                 */
                if (city.cityConstructions.constructionQueue.isEmpty())
                    city.cityConstructions.chooseNextConstruction()

                // We also remove resources that the city may be demanding but are no longer in the ruleset
                if (!ruleset.tileResources.containsKey(city.demandedResource))
                    city.demandedResource = ""

                // No uniques have changed since the cache was created, so we can still use it
                city.cityStats.update()
            }
        }
    }

    private fun convertOldSavesToNewSaves() {
        val baseRulesetInMods = gameParameters.mods.firstOrNull { RulesetCache[it]?.modOptions?.isBaseRuleset == true }
        if (baseRulesetInMods != null) {
            gameParameters.baseRuleset = baseRulesetInMods
            gameParameters.mods = LinkedHashSet(gameParameters.mods.filter { it != baseRulesetInMods })
        }
    }

    //endregion

    @Readonly fun asPreview() = GameInfoPreview(this)

}

/**
 * Reduced variant of GameInfo used for load preview and multiplayer saves.
 * Contains additional data for multiplayer settings.
 */
class GameInfoPreview() {
    var civilizations = mutableListOf<CivilizationInfoPreview>()
    var difficulty = "Chieftain"
    var gameParameters = GameParameters()
    var turns = 0
    var gameId = ""
    var currentPlayer = ""
    var currentTurnStartTime = System.currentTimeMillis()

    /**
     * Converts a GameInfo object (can be uninitialized) into a GameInfoPreview object.
     * Sets all multiplayer settings to default.
     */
    constructor(gameInfo: GameInfo) : this() {
        civilizations = gameInfo.getCivilizationsAsPreviews()
        difficulty = gameInfo.difficulty
        gameParameters = gameInfo.gameParameters
        turns = gameInfo.turns
        gameId = gameInfo.gameId
        currentPlayer = gameInfo.currentPlayer
        currentTurnStartTime = gameInfo.currentTurnStartTime
    }

    @Readonly fun getCivilization(civID: String) = civilizations.first { it.civID == civID }
    @Readonly fun getCurrentPlayerCiv() = getCivilization(currentPlayer)
    @Readonly fun getPlayerCiv(playerId: String) = civilizations.firstOrNull { it.playerId == playerId }
    
    companion object {
        fun randomGameId() = pseudoRandomUuid(SecureRandom()).toString()
    }
}
