package com.unciv.view

import com.unciv.logic.map.mapunit.actions.UnitActionsPillage
import com.unciv.models.ruleset.unique.Unique
import com.unciv.models.ruleset.unique.UniqueTriggerActivation
import com.unciv.models.ruleset.unique.UniqueType
import com.unciv.logic.map.mapunit.actions.UnitActionModifiers
import com.unciv.Constants
import com.unciv.logic.battle.AirInterception
import com.unciv.logic.battle.Battle
import com.unciv.logic.battle.BattleDamage
import com.unciv.logic.battle.MapUnitCombatant
import com.unciv.logic.battle.Nuke
import com.unciv.logic.battle.TargetHelper
import com.unciv.logic.civilization.Civilization
import com.unciv.logic.civilization.MapUnitAction
import com.unciv.logic.civilization.NotificationCategory
import com.unciv.logic.map.MapPathing
import com.unciv.logic.map.mapunit.MapUnit
import com.unciv.logic.map.mapunit.PossibleUpgrade
import com.unciv.logic.map.mapunit.actions.UnitActions
import com.unciv.logic.map.mapunit.actions.UnitActionsFromUniques
import com.unciv.models.Counter
import com.unciv.models.UnitActionConfirmation
import com.unciv.models.UnitActionType
import com.unciv.models.ruleset.tile.TileImprovement
import com.unciv.logic.map.mapunit.AvailablePromotion
import com.unciv.models.ruleset.unit.BaseUnit
import com.unciv.models.ruleset.unit.Promotion
import com.unciv.utils.hashOf
import yairm210.purity.annotations.Readonly
import kotlin.random.Random

/** An action a unit has, see [MapUnitView.getActions] and [MapUnitView.tryInvokeUnitAction].
 *  @property id Tells apart several actions of the same [type] (target unit, improvement, unique...), `null` if the type has at most one
 *  @property available `false` if the unit has this action, but can't perform it right now (no movement left, etc)
 *  @property confirmation If not null, the player should be asked before invoking this action
 *  @property priority Modder-set priority of this action, if any - the UI can use it to order actions */
data class UnitActionView(
    val type: UnitActionType,
    val id: String?,
    val available: Boolean,
    val title: String,
    val isCurrentAction: Boolean,
    val confirmation: UnitActionConfirmation?,
    val priority: Float?
)

/** View of a [MapUnit] from the perspective of [viewer] via [gameView]. */
class MapUnitView internal constructor(
    unit: MapUnit,
    viewer: Civilization,
    spectatorMode: Boolean,
    gameView: GameView,
) : ForeignMapUnitView(unit, viewer, spectatorMode, gameView) {
    val due: Boolean get() = unit.due

    val xp: Int get() = unit.promotions.XP
    @Readonly fun isDestroyed(): Boolean = unit.isDestroyed
    @Readonly fun xpForNextPromotion(): Int = unit.promotions.xpForNextPromotion()
    @Readonly fun canBePromoted(): Boolean = unit.promotions.canBePromoted()
    @Readonly fun getPromotionNames(): Set<String> = unit.promotions.promotions
    /** The unit's promotions as objects, in json order. */
    @Readonly fun getPromotions(): Sequence<Promotion> = unit.promotions.getPromotions(sorted = true)
    /** Upgrades of this unit worth showing (normal ones, not ruins-only), see [PossibleUpgrade.isShownToPlayer] */
    @Readonly fun getPossibleUpgrades(): List<PossibleUpgrade> = unit.upgrade.getUpgradesOfKind(isSpecial = false)
    /** `true` if a regular upgrade to [baseUnit] could be performed right now */
    @Readonly fun canUpgradeTo(baseUnit: BaseUnit): Boolean = getPossibleUpgrades()
        .any { it.upgradedUnit == baseUnit && unit.upgrade.canPerformUpgrade(it, isFree = false) }
    /** Performs a regular upgrade to [baseUnit] if [canUpgradeTo] allows it
     *  @return whether an upgrade was performed */
    fun tryUpgradeTo(baseUnit: BaseUnit): Boolean {
        val upgrade = getPossibleUpgrades()
            .firstOrNull { it.upgradedUnit == baseUnit && unit.upgrade.canPerformUpgrade(it, isFree = false) }
            ?: return false
        unit.upgrade.performUpgrade(upgrade, isFree = false)
        return true
    }
    @Readonly fun getAvailablePromotions(): List<AvailablePromotion> = unit.promotions.getPromotionTreeCandidates()
    val numberOfPromotions: Int get() = unit.promotions.numberOfPromotions
    @Readonly fun canIntercept(): Boolean = unit.canIntercept()
    @Readonly fun canAffordPromotions(count: Int): Boolean = unit.promotions.canAffordPromotions(count)
    /** `true` if this unit stands in a non-puppet city of its own civ, so its promotions can be saved as the city's default. */
    @Readonly fun canSaveDefaultPromotions(): Boolean {
        val city = unit.currentTile.getCity() ?: return false
        return city.civ == unit.civ && !city.isPuppet
    }

    @Readonly override fun civ(): CivView = gameView.getCivView(unit.civ)

    @Readonly fun getOtherEscortUnit(): MapUnitView? = unit.getOtherEscortUnit()?.let { gameView.getMapUnitView(it) }
    // All "prepare and then choose tile" logic is actually UI stuff, and should be migrated out of logic layer
    // This is pure UI and should be migrated somewhere where it can be shared by both its usages
    @Readonly fun getMovementString(): String = unit.getMovementString()
    @Readonly fun getMovementDestination(): TileView = gameView.tileMapView.getTile(unit.getMovementDestination())
    val action: String? get() = unit.action
    @Readonly fun isEscorting(): Boolean = unit.isEscorting()
    @Readonly fun isAutomated(): Boolean = unit.isAutomated()
    /** Whether this unit can build [improvement] on [tile] (by default, the tile it stands on) */
    @Readonly fun canBuildImprovement(improvement: TileImprovement, tile: TileView? = null): Boolean =
        if (tile == null) unit.canBuildImprovement(improvement) else unit.canBuildImprovement(improvement, tile.unwrap())
    /** Turns needed to repair the pillaged improvement on the tile this unit stands on (0 if nothing is pillaged) */
    @Readonly fun getRepairTurns(): Int = UnitActionsFromUniques.getRepairTurns(unit)
    @Readonly fun getTurnsToBuild(improvement: TileImprovement): Int = improvement.getTurnsToBuild(unit.civ, unit)
    @Readonly fun getStockpiledResourceRequirements(improvement: TileImprovement): Counter<String> =
        improvement.getStockpiledResourceRequirements(unit.cache.state)
    /** `true` if [unit] was removed from its tile (captured, killed) since being selected. */
    @Readonly fun hasDisappeared(): Boolean = unit !in unit.getTile().getUnits()

    /** @throws com.unciv.logic.map.mapunit.movement.UnitMovement.UnreachableDestinationException if no tile can be reached this turn towards [targetTileView] */
    @Readonly fun getTileToMoveToThisTurn(targetTileView: TileView): TileView =
        gameView.tileMapView.getTile(unit.movement.getTileToMoveToThisTurn(targetTileView.unwrap()))
    /** Tiles this unit can reach this turn, with the total movement needed to get there.
     *  @param startingTile If given, compute reach from this tile instead of the unit's current tile
     *  @param movementBudget If given, use this total movement instead of the unit's current movement (enables multi-turn reach) */
    @Readonly fun getDistanceToTiles(startingTile: TileView? = null, movementBudget: Float? = null): Map<TileView, Float> {
        val paths = if (startingTile != null || movementBudget != null)
            unit.movement.getMovementToTilesAtPosition(
                (startingTile?.unwrap() ?: unit.currentTile).position,
                movementBudget ?: unit.currentMovement
            )
        else unit.movement.getDistanceToTiles()
        return paths.entries.associate { gameView.tileMapView.getTile(it.key) to it.value.totalMovement }
    }
    @Readonly fun getPathToTile(tileView: TileView): List<TileView> =
        unit.movement.getDistanceToTiles().getPathToTile(tileView.unwrap()).map { gameView.tileMapView.getTile(it) }
    @Readonly fun getRoadPath(tileView: TileView): List<TileView>? =
        unit.movement.getRoadPath(tileView.unwrap())?.map { gameView.tileMapView.getTile(it) }
    @Readonly fun canPassThrough(tileView: TileView): Boolean = unit.movement.canPassThrough(tileView.unwrap())
    @Readonly fun canReach(tileView: TileView): Boolean = unit.movement.canReach(tileView.unwrap())
    @Readonly fun getShortestPath(tileView: TileView): List<TileView> =
        unit.movement.getShortestPath(tileView.unwrap()).map { gameView.tileMapView.getTile(it) }
    @Readonly fun canSwapTo(tileView: TileView): Boolean = unit.movement.canUnitSwapTo(tileView.unwrap())
    // All "prepare and then choose tile" logic is actually UI stuff, and should be migrated out of logic layer
    @Readonly fun canMoveTo(tileView: TileView): Boolean = unit.movement.canMoveTo(tileView.unwrap())
    @Readonly fun getDamageFromTerrain(tileView: TileView): Int = unit.getDamageFromTerrain(tileView.unwrap())
    // This reads as "logic leaking through to UI"
    @Readonly fun isUnknownTileWeShouldAssumeToBePassable(tileView: TileView): Boolean =
        unit.movement.isUnknownTileWeShouldAssumeToBePassable(tileView.unwrap())
    /** How many tiles away this unit can relocate to or reach in one move, or `null` if it isn't an air unit */
    /** `true` if [tileView] holds something this unit could attack */
    @Readonly fun containsAttackableEnemy(tileView: TileView): Boolean =
        TargetHelper.containsAttackableEnemy(tileView.unwrap(), MapUnitCombatant(unit))
    @Readonly fun maxAttacksPerTurn(): Int = unit.maxAttacksPerTurn()
    @Readonly fun cannotMove(): Boolean = unit.cache.cannotMove
    @Readonly fun getReachableTilesInCurrentTurn(): List<TileView> =
        unit.movement.getReachableTilesInCurrentTurn().map { gameView.tileMapView.getTile(it) }.toList()
    /** Defensive bonus of [tile] as seen by this unit - unit-specific uniques of the improvement are taken into account */
    @Readonly fun getDefensiveBonusOn(tile: TileView, includeImprovementBonus: Boolean = true): Float =
        tile.unwrap().getDefensiveBonus(includeImprovementBonus, unit)
    @Readonly fun getVisibilityRange(): Int = unit.getVisibilityRange()
    @Readonly fun getViewableTiles(): List<TileView> = unit.viewableTiles.map { gameView.tileMapView.getTile(it) }
    /** Health points this unit would receive if healing on [tile] */
    @Readonly fun healingAmountForTile(tile: TileView, noTerrainDamage: Boolean = false): Int = unit.healingAmountForTile(tile.unwrap(), noTerrainDamage)
    @Readonly fun getUnitSwappableTiles(): List<TileView> =
        unit.movement.getUnitSwappableTiles().map { gameView.tileMapView.getTile(it) }.toList()
    @Readonly fun getValidRoadConnectionTiles(): List<TileView> =
        unit.civ.gameInfo.tileMap.tileList.filter { MapPathing.isValidRoadPathTile(unit.civ, it) }
            .map { gameView.tileMapView.getTile(it) }
    @Readonly fun getTilesInAttackRange(): List<TileView> =
        unit.getTile().getTilesInDistanceRange(IntRange(1, unit.getRange())).map { gameView.tileMapView.getTile(it) }.toList()
    /** @param stayOnTile If `true`, only attacks from the tile this unit is standing on are considered
     *  @param startingTile If given, compute reachable tiles from this tile instead of the unit's current tile
     *  @param movementBudget If given, use this total movement instead of the unit's current movement (enables multi-turn reach)
     *  @param tileRadius If given, only consider enemies within this many tiles of the unit's current tile */
    @Readonly fun getAttackableEnemies(
        stayOnTile: Boolean = false,
        startingTile: TileView? = null,
        movementBudget: Float? = null,
        tileRadius: Int? = null
    ): List<AttackableTileView> {
        val paths = if (startingTile != null || movementBudget != null)
            unit.movement.getMovementToTilesAtPosition(
                (startingTile?.unwrap() ?: unit.currentTile).position,
                movementBudget ?: unit.currentMovement
            )
        else unit.movement.getDistanceToTiles()
        val tilesToCheck = tileRadius?.let { unit.getTile().getTilesInDistance(it).toList() }
        return TargetHelper.getAttackableEnemies(unit, paths, tilesToCheck, stayOnTile)
            .map { AttackableTileView(it, viewer, spectatorMode, gameView) }
    }
    /** The tile this unit is automatically connecting a road to, or `null` if it has none */
    @Readonly fun getAutomatedRoadConnectionDestination(): TileView? =
        unit.automatedRoadConnectionDestination?.let { gameView.tileMapView.getTile(unit.civ.gameInfo.tileMap[it]) }
    /** Cheaper than [canReach], as it's cached */
    @Readonly fun canReachInCurrentTurn(tileView: TileView): Boolean = unit.movement.canReachInCurrentTurn(tileView.unwrap())

    // Actions
    fun trySwapMoveToTile(tileView: TileView, keepEscorting: Boolean = false): Boolean {
        unit.movement.swapMoveToTile(tileView.unwrap(), keepEscorting)
        return true
    }
    /** Clears the improvement queue of the tile this unit stands on. */
    fun tryStopWorkingOnImprovement(): Boolean {
        unit.getTile().stopWorkingOnImprovement()
        return true
    }
    /** Starts working on [improvement] on the tile this unit stands on, and queues [queuedImprovement] after it if given. */
    fun tryStartWorkingOnImprovement(improvement: TileImprovement, queuedImprovement: TileImprovement? = null): Boolean {
        val tile = unit.getTile()
        tile.startWorkingOnImprovement(improvement, unit.civ, unit)
        if (queuedImprovement != null)
            tile.queueImprovement(queuedImprovement, unit.civ, unit)
        return true
    }
    fun trySetInstanceName(name: String?): Boolean {
        unit.instanceName = name
        return true
    }
    fun tryAddPromotion(promotionName: String): Boolean {
        unit.promotions.addPromotion(promotionName)
        return true
    }
    /** Remembers this unit's promotions as the default for new units of its type built in the city it stands in. */
    fun trySaveDefaultPromotions(): Boolean {
        val city = unit.currentTile.getCity() ?: return false
        city.unitShouldUseSavedPromotion[unit.baseUnit.name] = true
        city.unitToPromotions[unit.baseUnit.name] = unit.promotions
        return true
    }
    /** Notifies the owning civ about this unit - activating the notification shows the unit on the map */
    fun tryAddNotification(text: String, category: NotificationCategory, vararg notificationIcons: String): Boolean {
        unit.civ.addNotification(text, MapUnitAction(unit), category, *notificationIcons)
        return true
    }
    /** Ends any automation, including the destination of an automated road connection */
    fun tryStopAutomation(): Boolean {
        unit.automated = false
        unit.action = null
        unit.automatedRoadConnectionDestination = null
        return true
    }
    /** Starts an automated road connection from this unit's tile to [tileView] */
    fun tryStartRoadConnection(tileView: TileView): Boolean {
        unit.automatedRoadConnectionDestination = tileView.position()
        unit.action = Constants.connectRoadAction
        unit.automated = true
        return true
    }
    fun tryDisband(): Boolean {
        unit.disband()
        return true
    }
    fun tryResetAction(): Boolean {
        unit.action = null
        return true
    }
    fun tryHeadTowards(tileView: TileView): Boolean {
        unit.movement.headTowards(tileView.unwrap())
        return true
    }
    /** Swaps places with the unit on [tileView] - check [canSwapTo] first */
    fun trySwapMoveToTile(tileView: TileView): Boolean {
        unit.movement.swapMoveToTile(tileView.unwrap())
        return true
    }
    /** Performs the unit's pending action (moving, automation, etc.) if it has one */
    fun tryDoAction(): Boolean {
        unit.doAction()
        return true
    }
    fun trySetMoveToAction(tileView: TileView): Boolean {
        val position = tileView.position()
        unit.action = "moveTo ${position.x},${position.y}"
        return true
    }
    /** Moves [unit] to [attackableTileView], handles siege setup, and returns `true` if an attack is still possible. */
    fun tryMovePreparingAttack(attackableTileView: AttackableTileView, tryHealPillage: Boolean = false): Boolean =
        Battle.movePreparingAttack(MapUnitCombatant(unit), attackableTileView.unwrap(), tryHealPillage)
    /** Meant to be called only after all prerequisite checks (e.g. [tryMovePreparingAttack]) have been done. */
    fun attackOrNuke(attackableTileView: AttackableTileView): Battle.DamageDealt =
        Battle.attackOrNuke(MapUnitCombatant(unit), attackableTileView.unwrap())
    @Readonly fun mayUseNuke(targetTileView: TileView): Boolean = Nuke.mayUseNuke(MapUnitCombatant(unit), targetTileView.unwrap())
    fun tryNuke(targetTileView: TileView): Boolean {
        Nuke.NUKE(MapUnitCombatant(unit), targetTileView.unwrap())
        return true
    }
    fun tryAirSweep(targetTileView: TileView): Boolean {
        AirInterception.airSweep(MapUnitCombatant(unit), targetTileView.unwrap())
        return true
    }
    /** `true` if [tryInvokeUnitAction] would currently find an enabled action of type [unitActionType]
     *  @param tile Check as if the unit were performing the action on this tile (defaults to the unit's current tile) - not all action types respect it */
    fun canInvokeUnitAction(unitActionType: UnitActionType, tile: TileView? = null): Boolean =
        UnitActions.getUnitActions(unit, unitActionType, tile?.unwrap() ?: unit.getTile()).any { it.action != null }
    /** The actions this unit has, enabled or not (see [UnitActionView.available]) - pass them to [tryInvokeUnitAction] to invoke them */
    fun getActions(): List<UnitActionView> =
        UnitActions.getUnitActions(unit).map { UnitActionView(it.type, it.id, it.action != null, it.title, it.isCurrentAction, it.confirmation,
            UnitActionModifiers.getActionPriority(unit, it.associatedUnique)) }.toList()
    /** Invokes the first enabled action of type [unitActionType], and matching [id] if given (see [UnitActionView.id])
     *  @return whether an action was invoked */
    fun tryInvokeUnitAction(unitActionType: UnitActionType, id: String? = null): Boolean = UnitActions.invokeUnitAction(unit, unitActionType, id)
    @Readonly fun canPillage(tile: TileView): Boolean = UnitActionsPillage.canPillage(unit, tile.unwrap())
    /** Invokes the first enabled [UnitActionType.TriggerUnique] action whose unique is of [uniqueType]
     *  @return whether an action was invoked */
    fun tryInvokeTriggerUniqueAction(uniqueType: UniqueType): Boolean {
        val action = UnitActions.getUnitActions(unit, UnitActionType.TriggerUnique)
            .firstOrNull { it.action != null && it.associatedUnique?.type == uniqueType }?.action ?: return false
        action.invoke()
        return true
    }
    /** Total HP that triggering [unique] (a [UniqueType.OneTimeUnitsInRadiusHeal]) from this unit would restore */
    @Readonly fun hpRestoredByHealingUnitsInRadius(unique: Unique): Int {
        val amount = unique.params[2].toInt()
        return UniqueTriggerActivation.getUnitsInRadiusToHeal(unit, unique)
            .sumOf { minOf(amount, 100 - it.health) }
    }
    /** `true` if this unit's civ may spread its religion with this unit at all */
    @Readonly fun maySpreadReligion(): Boolean = unit.civ.religionManager.maySpreadReligionAtAll(unit)
    /** `true` if the unit action [unique] has usages left, see [UnitActionModifiers.canUse] */
    @Readonly fun canUseUnitActionUnique(unique: Unique): Boolean = UnitActionModifiers.canUse(unit, unique)
    /** Triggers [unique] on this unit's tile, and applies its action side effects (movement cost, consuming the unit, etc.) */
    fun tryActivateUnitActionUnique(unique: Unique): Boolean {
        UniqueTriggerActivation.triggerUnique(unique, unit.civ, unit = unit, tile = unit.currentTile)
        UnitActionModifiers.activateSideEffects(unit, unique)
        return true
    }
    fun tryFortifyIfCan(): Boolean {
        unit.fortifyIfCan()
        return true
    }
    fun tryMoveToTile(tileView: TileView): Boolean {
        unit.movement.moveToTile(tileView.unwrap())
        return true
    }

    /** @return whether [due] was set */
    fun setDue(value: Boolean): Boolean {
        unit.due = value
        return true
    }

    @Readonly fun getAirSweepAttackModifiers(): Map<String, Int> = BattleDamage.getAirSweepAttackModifiers(MapUnitCombatant(unit))
}

/** Like [com.unciv.models.ruleset.unique.GameContext.stateBasedRandom], but seeded only from what [this] unit can be read as through the view:
 *  owner, unit type, tile, remaining movement and the current turn. Deterministic for the same state, so reloading a save gives the same choices. */
@Readonly fun MapUnitView.stateBasedRandom(caller: String, seed: Int = 31): Random {
    val position = getTile().position()
    return Random(hashOf(caller.hashCode(), seed, civ().civID.hashCode(), name.hashCode(),
        position.x, position.y, (17 * currentMovement).hashCode(), gameView.getTurn()))
}

// Unit state derived from [MapUnitView.action]
@Readonly fun MapUnitView.isActionUntilHealed(): Boolean = action?.endsWith("until healed") == true
@Readonly fun MapUnitView.isSleeping(): Boolean = action?.startsWith(UnitActionType.Sleep.value) == true
@Readonly fun MapUnitView.isSleepingUntilHealed(): Boolean = isSleeping() && isActionUntilHealed()
@Readonly fun MapUnitView.isFortifyingUntilHealed(): Boolean = isFortified() && isActionUntilHealed()
@Readonly fun MapUnitView.isMoving(): Boolean = action?.startsWith("moveTo") == true
@Readonly fun MapUnitView.isExploring(): Boolean = action == UnitActionType.Explore.value
@Readonly fun MapUnitView.isAutomatingRoadConnection(): Boolean = action == Constants.connectRoadAction
@Readonly fun MapUnitView.isPreparingParadrop(): Boolean = action == UnitActionType.Paradrop.value
@Readonly fun MapUnitView.isPreparingAirSweep(): Boolean = action == UnitActionType.AirSweep.value
/** `null` if the unit isn't currently pathing a road; otherwise the tiles still to come on that path. */
@Readonly fun MapUnitView.getFutureAutomatedRoadConnectionTiles(): List<TileView>? {
    val destination = getAutomatedRoadConnectionDestination() ?: return null
    val path = getRoadPath(destination) ?: return null
    val currTileIndex = path.indexOf(getTile())
    if (currTileIndex == -1) return emptyList()
    return path.drop(currTileIndex + 1)
}

@Readonly fun MapUnitView.getImprovementInProgress(): String? = getTile().improvementInProgress
@Readonly fun MapUnitView.canBuildCurrentImprovement(): Boolean {
    val tile = getTile()
    val improvementInProgress = tile.improvementInProgress ?: return false
    return canBuildImprovement(tile.getRuleset().tileImprovements[improvementInProgress]!!)
}
/** How many tiles away this unit can relocate to or reach in one move, or `null` if it isn't an air unit */
@Readonly fun MapUnitView.getAirUnitMovementRange(): Int? = if (isAirUnit()) getRange() * 2 else null
@Readonly fun MapUnitView.isNuclearWeapon(): Boolean = hasUnique(UniqueType.NuclearWeapon)
@Readonly fun MapUnitView.getNukeBlastRadius(): Int =
    getMatchingUniques(UniqueType.BlastRadius).firstOrNull()?.params?.get(0)?.toInt() ?: 2
