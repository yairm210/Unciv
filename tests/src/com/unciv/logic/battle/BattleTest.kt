package com.unciv.logic.battle

import com.unciv.UncivGame
import com.unciv.logic.civilization.Civilization
import com.unciv.logic.civilization.diplomacy.DiplomaticStatus
import com.unciv.logic.map.HexCoord
import com.unciv.logic.map.mapunit.MapUnit
import com.unciv.models.metadata.GameSettings.PathfindingAlgorithm
import com.unciv.models.metadata.GameSettings.PathfindingAlgorithm.AStarPathfinding
import com.unciv.models.ruleset.unique.UniqueType
import com.unciv.testing.TestRunnerFactory
import com.unciv.testing.TestGame
import junit.framework.TestCase.assertEquals
import junit.framework.TestCase.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import org.junit.runners.Parameterized.Parameters
import org.junit.runners.Parameterized.UseParametersRunnerFactory

@RunWith(Parameterized::class)
@UseParametersRunnerFactory(TestRunnerFactory::class)
class BattleTest(private val pathfindingAlgorithm: PathfindingAlgorithm) {
    companion object {
        @Suppress("unused")
        @Parameters
        @JvmStatic
        fun parameters() = TestRunnerFactory.Parameters.pathfinding
    }

    private lateinit var attackerCiv: Civilization
    private lateinit var defenderCiv: Civilization

    private lateinit var defaultAttackerUnit: MapUnit
    private lateinit var defaultDefenderUnit: MapUnit

    private val testGame = TestGame()

    @Before
    fun setUp() {
        UncivGame.Current.settings.useAStarPathfinding = (pathfindingAlgorithm == AStarPathfinding)
        testGame.makeHexagonalMap(4)
        attackerCiv = testGame.addCiv()
        defenderCiv = testGame.addCiv()

        defaultAttackerUnit = testGame.addUnit("Warrior", attackerCiv, testGame.getTile(1,0))
        defaultAttackerUnit.currentMovement = 2f
        defaultDefenderUnit = testGame.addUnit("Warrior", defenderCiv, testGame.getTile(HexCoord.Zero))
        defaultDefenderUnit.currentMovement = 2f
    }

    @Test
    fun `defender should withdraw from melee attack if has the unique to do so`() {
        // given
        val defenderUnit = testGame.addDefaultMeleeUnitWithUniques(attackerCiv, testGame.getTile(0,1), UniqueType.WithdrawsBeforeMeleeCombat.text)
        defenderUnit.currentMovement = 2f

        // when
        val damageDealt = Battle.attack(MapUnitCombatant(defaultAttackerUnit), MapUnitCombatant(defenderUnit))

        // thenvi
        assertEquals(0, damageDealt.attackerDealt)
        assertEquals(0, damageDealt.defenderDealt)
        assertFalse(defenderUnit.getTile().position.eq(0,1)) // defender moves away
        assertTrue(defaultAttackerUnit.getTile().position.eq(1,0))  // attacker didn't move
        assertEquals(0f, defaultAttackerUnit.currentMovement) // warriors cannot move anymore after attacking
    }

    @Test
    fun `both defender and attacker should do damage when are melee`() {
        // when
        val damageDealt = Battle.attack(MapUnitCombatant(defaultAttackerUnit), MapUnitCombatant(defaultDefenderUnit))

        // then
        assertEquals(31, damageDealt.attackerDealt)
        assertEquals(31, damageDealt.defenderDealt)
        assertEquals(69, defaultAttackerUnit.health)
        assertEquals(69, defaultDefenderUnit.health)
    }

    @Test
    fun `only attacker should do damage when he's ranged`() {
        // given
        val attackerUnit = testGame.addUnit("Archer", attackerCiv, testGame.getTile(0,1))

        // when
        val damageDealt = Battle.attack(MapUnitCombatant(attackerUnit), MapUnitCombatant(defaultDefenderUnit))

        // then
        assertEquals(28, damageDealt.attackerDealt)
        assertEquals(0, damageDealt.defenderDealt)
    }

    @Test
    fun `should move to enemy position when melee killing`() {
        // given
        defaultDefenderUnit.health = 1

        // when
        Battle.attack(MapUnitCombatant(defaultAttackerUnit), MapUnitCombatant(defaultDefenderUnit))

        // then
        assertTrue(defaultAttackerUnit.getTile().position.eq(0,0))
        assertTrue(defaultDefenderUnit.isDestroyed)
    }

    @Test
    fun `should stay in original position when ranged killing`() {
        // given
        val attackerUnit = testGame.addUnit("Archer", attackerCiv, testGame.getTile(0,1))
        attackerUnit.currentMovement = 2f
        defaultDefenderUnit.health = 1

        // when
        Battle.attack(MapUnitCombatant(attackerUnit), MapUnitCombatant(defaultDefenderUnit))

        // then
        assertTrue(attackerUnit.getTile().position.eq(0,1))
        assertTrue(defaultDefenderUnit.isDestroyed)
    }

    @Test
    fun `both attacker and defender should earn XP`() {
        // when
        Battle.attack(MapUnitCombatant(defaultAttackerUnit), MapUnitCombatant(defaultDefenderUnit))

        // then
        assertEquals(5, defaultAttackerUnit.promotions.XP)
        assertEquals(4, defaultDefenderUnit.promotions.XP)
    }

    @Test
    fun `should earn XP when fighting barbarian and below XP cap`() {
        // given
        val barbarianCiv = testGame.addBarbarianCiv()
        val barbarianUnit = testGame.addUnit("Brute", barbarianCiv, testGame.getTile(0,1))

        // when
        Battle.attack(MapUnitCombatant(barbarianUnit), MapUnitCombatant(defaultDefenderUnit))

        // then
        assertEquals(5, barbarianUnit.promotions.XP)
        assertEquals(4, defaultDefenderUnit.promotions.XP)
    }

    @Test
    fun `should not earn XP when fighting barbarian if exceeding XP cap`() {
        // given
        val barbarianCiv = testGame.addBarbarianCiv()
        val barbarianUnit = testGame.addUnit("Brute", barbarianCiv, testGame.getTile(0,1))
        defaultDefenderUnit.promotions.XP = 35

        // when
        Battle.attack(MapUnitCombatant(barbarianUnit), MapUnitCombatant(defaultDefenderUnit))

        // then
        assertEquals(5, barbarianUnit.promotions.XP)
        assertEquals(35, defaultDefenderUnit.promotions.XP)
    }

    @Test
    fun `attacker should expend all movement points to attack without uniques`() {
        // when
        Battle.attack(MapUnitCombatant(defaultAttackerUnit), MapUnitCombatant(defaultDefenderUnit))

        // then
        assertEquals(0f, defaultAttackerUnit.currentMovement)
    }

    @Test
    fun `attacker should still have movement points left with 'additional attack per turn' unique`() {
        // given
        val attackerUnit = testGame.addDefaultMeleeUnitWithUniques(attackerCiv, testGame.getTile(0,1), "[1] additional attacks per turn")
        attackerUnit.currentMovement = 2f

        // when
        Battle.attack(MapUnitCombatant(attackerUnit), MapUnitCombatant(defaultDefenderUnit))

        // then
        assertEquals(1f, attackerUnit.currentMovement)
    }

    @Test
    fun `attacker should still have movement points left with 'can move after attacking' unique`() {
        // given
        val attackerUnit = testGame.addDefaultMeleeUnitWithUniques(attackerCiv, testGame.getTile(0,1), "Can move after attacking")
        attackerUnit.currentMovement = 2f

        // when
        Battle.attack(MapUnitCombatant(attackerUnit), MapUnitCombatant(defaultDefenderUnit))

        // then
        assertEquals(1f, attackerUnit.currentMovement)
    }

    @Test
    fun `should capture civilian`() {
        // given
        val defenderUnit = testGame.addUnit("Worker", defenderCiv, testGame.getTile(2, 0))

        // when
        val attack = Battle.attack(MapUnitCombatant(defaultAttackerUnit), MapUnitCombatant(defenderUnit))

        // then
        assertEquals(0, attack.attackerDealt)
        assertEquals(0, attack.defenderDealt)
        assertEquals(HexCoord(2,0), defaultAttackerUnit.getTile().position)
        assertEquals(attackerCiv, defaultAttackerUnit.getTile().civilianUnit!!.civ)  // captured unit
    }

    @Test
    fun `should transform settler into worker upon capture`() {
        // given
        val defenderUnit = testGame.addUnit("Settler", defenderCiv, testGame.getTile(2, 0))

        // when
        val attack = Battle.attack(MapUnitCombatant(defaultAttackerUnit), MapUnitCombatant(defenderUnit))

        // then
        assertEquals(0, attack.attackerDealt)
        assertEquals(0, attack.defenderDealt)
        assertTrue(defaultAttackerUnit.getTile().position.eq(2,0))
        assertEquals(attackerCiv, defaultAttackerUnit.getTile().civilianUnit!!.civ)  // captured unit
        assertEquals("Worker", defaultAttackerUnit.getTile().civilianUnit!!.baseUnit.name)
    }

    @Test
    fun `should earn Great General from combat`() {
        // when
        Battle.attack(MapUnitCombatant(defaultAttackerUnit), MapUnitCombatant(defaultDefenderUnit))

        // then
        assertEquals(5, attackerCiv.greatPeople.greatGeneralPointsCounter["Great General"])
        assertEquals(4, defenderCiv.greatPeople.greatGeneralPointsCounter["Great General"])
    }

    @Test
    fun `should not earn Great General from combat against barbarians`() {
        // given
        val barbarianCiv = testGame.addBarbarianCiv()
        val barbarianUnit = testGame.addUnit("Brute", barbarianCiv, testGame.getTile(0,1))

        // when
        Battle.attack(MapUnitCombatant(defaultAttackerUnit), MapUnitCombatant(barbarianUnit))

        // then
        assertEquals(0, attackerCiv.greatPeople.greatGeneralPointsCounter["Great General"])
        assertEquals(0, barbarianCiv.greatPeople.greatGeneralPointsCounter["Great General"])
    }

    @Test
    fun `should earn more Great General Points from uniques`() {
        // given
        val attackerUnit = testGame.addDefaultMeleeUnitWithUniques(attackerCiv, testGame.getTile(0,1), "[Great General] is earned [100]% faster")

        // when
        Battle.attack(MapUnitCombatant(attackerUnit), MapUnitCombatant(defaultDefenderUnit))

        // then
        assertEquals(10, attackerCiv.greatPeople.greatGeneralPointsCounter["Great General"])
    }

    @Test
    fun `should conquer city when defeated and melee attacked`() {
        // given
        val defenderCity = testGame.addCity(defenderCiv, testGame.getTile(0,1), initialPopulation = 1)
        defenderCity.health = 1

        testGame.gameInfo.currentPlayerCiv = testGame.addCiv() // otherwise test crashes when puppetying city
        testGame.gameInfo.currentPlayer = testGame.gameInfo.currentPlayerCiv.civID

        // when
        Battle.attack(MapUnitCombatant(defaultAttackerUnit), CityCombatant(defenderCity))

        // then
        assertEquals(attackerCiv, defenderCity.civ)
        assertEquals(defenderCiv.civID, defenderCity.previousOwner)
        assertEquals(defenderCiv, defenderCity.foundingCivObject)
    }

    @Test
    fun `city at 0 HP should still deal full damage to melee attacker`() {
        // given
        val defenderCity = testGame.addCity(defenderCiv, testGame.getTile(0,1), initialPopulation = 1)
        defenderCity.health = 1

        testGame.gameInfo.currentPlayerCiv = testGame.addCiv() // otherwise test crashes when puppetying city
        testGame.gameInfo.currentPlayer = testGame.gameInfo.currentPlayerCiv.civID

        val attacker = MapUnitCombatant(defaultAttackerUnit)
        val expectedDamage = BattleDamage.calculateDamageToAttacker(attacker, CityCombatant(defenderCity))
        assertTrue(expectedDamage > 1)

        // when
        val damageDealt = Battle.attack(attacker, CityCombatant(defenderCity))

        // then
        assertEquals(expectedDamage, damageDealt.defenderDealt)
        assertEquals(100 - expectedDamage, defaultAttackerUnit.health)
        assertEquals(attackerCiv, defenderCity.civ)
    }

    @Test
    fun `melee attacker survives with 1 HP and conquers city at 0 HP when its damage would be lethal`() {
        // given
        val defenderCity = testGame.addCity(defenderCiv, testGame.getTile(0,1), initialPopulation = 1)
        defenderCity.health = 1
        defaultAttackerUnit.health = 10

        testGame.gameInfo.currentPlayerCiv = testGame.addCiv() // otherwise test crashes when puppetying city
        testGame.gameInfo.currentPlayer = testGame.gameInfo.currentPlayerCiv.civID

        val attacker = MapUnitCombatant(defaultAttackerUnit)
        // the AI and the battle preview must see that the attacker survives
        assertEquals(9, BattleDamage.calculateDamageToAttacker(attacker, CityCombatant(defenderCity)))

        // when
        Battle.attack(attacker, CityCombatant(defenderCity))

        // then
        assertEquals(1, defaultAttackerUnit.health)
        assertEquals(attackerCiv, defenderCity.civ)
        assertEquals(defenderCity.getCenterTile(), defaultAttackerUnit.getTile())
    }

    @Test
    fun `city about to fall should still deal full damage to melee attacker`() {
        // given
        val defenderCity = testGame.addCity(defenderCiv, testGame.getTile(0,1), initialPopulation = 1)
        defenderCity.health = 2

        testGame.gameInfo.currentPlayerCiv = testGame.addCiv() // otherwise test crashes when puppetying city
        testGame.gameInfo.currentPlayer = testGame.gameInfo.currentPlayerCiv.civID

        val attacker = MapUnitCombatant(defaultAttackerUnit)
        val expectedDamage = BattleDamage.calculateDamageToAttacker(attacker, CityCombatant(defenderCity))
        assertTrue(expectedDamage > 1)

        // when
        val damageDealt = Battle.attack(attacker, CityCombatant(defenderCity))

        // then
        assertEquals(expectedDamage, damageDealt.defenderDealt)
        assertEquals(100 - expectedDamage, defaultAttackerUnit.health)
        assertEquals(attackerCiv, defenderCity.civ)
    }

    @Test
    fun `melee attacker survives with 1 HP and conquers city that falls in the same attack`() {
        // given
        val defenderCity = testGame.addCity(defenderCiv, testGame.getTile(0,1), initialPopulation = 1)
        defenderCity.health = 3
        defaultAttackerUnit.health = 10

        testGame.gameInfo.currentPlayerCiv = testGame.addCiv() // otherwise test crashes when puppetying city
        testGame.gameInfo.currentPlayer = testGame.gameInfo.currentPlayerCiv.civID

        val attacker = MapUnitCombatant(defaultAttackerUnit)
        assertTrue(BattleDamage.calculateDamageToDefender(attacker, CityCombatant(defenderCity)) >= 2)
        assertEquals(9, BattleDamage.calculateDamageToAttacker(attacker, CityCombatant(defenderCity)))

        // when
        Battle.attack(attacker, CityCombatant(defenderCity))

        // then
        assertEquals(1, defaultAttackerUnit.health)
        assertEquals(attackerCiv, defenderCity.civ)
        assertEquals(defenderCity.getCenterTile(), defaultAttackerUnit.getTile())
    }

    @Test
    fun `melee attacker gets no survival protection when the city does not fall`() {
        // given
        val defenderCity = testGame.addCity(defenderCiv, testGame.getTile(0,1), initialPopulation = 1)
        defaultAttackerUnit.health = 1
        val attacker = MapUnitCombatant(defaultAttackerUnit)
        assertTrue(BattleDamage.calculateDamageToDefender(attacker, CityCombatant(defenderCity)) < defenderCity.health - 1)
        assertTrue(BattleDamage.calculateDamageToAttacker(attacker, CityCombatant(defenderCity)) >= 1)

        // when
        Battle.attack(attacker, CityCombatant(defenderCity))

        // then
        assertEquals(0, defaultAttackerUnit.health)
        assertEquals(defenderCiv, defenderCity.civ)
    }

    @Test
    fun `air unit gets no survival protection when attacking city at 0 HP`() {
        // given
        val defenderCity = testGame.addCity(defenderCiv, testGame.getTile(0,1), initialPopulation = 1)
        defenderCity.health = 1
        testGame.addCity(attackerCiv, testGame.getTile(0,3)) // air units need a base
        val bomber = testGame.addUnit("Bomber", attackerCiv, testGame.getTile(0,3))
        bomber.health = 1
        val attacker = MapUnitCombatant(bomber)
        assertTrue(BattleDamage.calculateDamageToAttacker(attacker, CityCombatant(defenderCity)) >= 1)

        // when
        Battle.attack(attacker, CityCombatant(defenderCity))

        // then
        assertEquals(0, bomber.health)
        assertEquals(defenderCiv, defenderCity.civ)
    }

    @Test
    fun `should not conquer city when defeated and ranged attacked`() {
        // given
        val attackerUnit = testGame.addUnit("Archer", attackerCiv, testGame.getTile(0,2))
        val defenderCity = testGame.addCity(defenderCiv, testGame.getTile(0,1), initialPopulation = 1)
        defenderCity.health = 1

        // when
        Battle.attack(MapUnitCombatant(attackerUnit), CityCombatant(defenderCity))

        // then
        assertEquals(defenderCiv, defenderCity.civ)
        assertEquals(1, defenderCity.health)
    }

    @Test
    fun `should not conquer city when unit has 'unable to capture cities' unique`() {
        // given
        val attackerUnit = testGame.addDefaultMeleeUnitWithUniques(attackerCiv, testGame.getTile(0,2), "Unable to capture cities")
        val defenderCity = testGame.addCity(defenderCiv, testGame.getTile(0,1), initialPopulation = 1)
        defenderCity.health = 1

        // when
        Battle.attack(MapUnitCombatant(attackerUnit), CityCombatant(defenderCity))

        // then
        assertEquals(defenderCiv, defenderCity.civ)
        assertEquals(1, defenderCity.health)
    }

    @Test
    fun `should not gain XP when attacking defeated city`() {
        // given
        val attackerUnit = testGame.addUnit("Archer", attackerCiv, testGame.getTile(0,2))
        val defenderCity = testGame.addCity(defenderCiv, testGame.getTile(0,1), initialPopulation = 1)
        defenderCity.health = 1

        // when
        Battle.attack(MapUnitCombatant(attackerUnit), CityCombatant(defenderCity))

        // then
        assertEquals(0, attackerUnit.promotions.XP)
    }

    @Test
    fun `should earn prizes when defeating units`() {
        // given
        val attackerPolicy = testGame.createPolicy(
            "Earn [100]% of killed [Military] unit's [Strength] as [Culture]",
            "Earn [100]% of killed [Military] unit's [Strength] as [Gold]"
        )
        attackerCiv.policies.adopt(attackerPolicy, true)

        defaultDefenderUnit.health = 1

        // when
        Battle.attack(MapUnitCombatant(defaultAttackerUnit), MapUnitCombatant(defaultDefenderUnit))

        // then
        assertEquals(8, attackerCiv.gold)
        assertEquals(8, attackerCiv.policies.storedCulture)
    }

    @Test
    fun `should heal when defeating units if has unique`() {
        // given
        val attackerUnit = testGame.addDefaultRangedUnitWithUniques(attackerCiv, testGame.getTile(0,1), "Heals [10] damage if it kills a unit")
        attackerUnit.health = 90
        attackerUnit.currentMovement = 2f

        defaultDefenderUnit.health = 1

        // when
        Battle.attack(MapUnitCombatant(attackerUnit), MapUnitCombatant(defaultDefenderUnit))

        // then
        assertEquals(100, attackerUnit.health)
    }

    @Test
    fun `should declare war when nuking neutral civs`() {
        // given
        val thirdCiv = testGame.addCiv()
        testGame.addUnit("Warrior", thirdCiv, testGame.getTile(0,2))

        testGame.addCity(attackerCiv, testGame.getTile(0,1))
        val attackerUnit = testGame.addUnit("Atomic Bomb", attackerCiv, testGame.getTile(0,1))

        attackerCiv.diplomacyFunctions.makeCivilizationsMeet(defenderCiv)
        attackerCiv.diplomacyFunctions.makeCivilizationsMeet(thirdCiv)
        assertEquals(DiplomaticStatus.Peace, attackerCiv.getDiplomacyManager(defenderCiv)!!.diplomaticStatus)
        assertEquals(DiplomaticStatus.Peace, attackerCiv.getDiplomacyManager(thirdCiv)!!.diplomaticStatus)

        // when
        Battle.attackOrNuke(MapUnitCombatant(attackerUnit), AttackableTile(attackerUnit.getTile(), defaultDefenderUnit.currentTile, 0f, null))

        // then
        assertEquals(DiplomaticStatus.War, attackerCiv.getDiplomacyManager(defenderCiv)!!.diplomaticStatus)
        assertEquals(DiplomaticStatus.War, attackerCiv.getDiplomacyManager(thirdCiv)!!.diplomaticStatus)
    }

    @Test
    fun `barbarians may nuke civs they have no diplomacy with`() {
        // given
        val barbarians = testGame.addBarbarianCiv()
        // A land unit, as in the issue's mod: air units need a city or carrier to stand on
        val nukeUnit = testGame.createBaseUnit("Sword", "Nuclear weapon of Strength [1]").apply { range = 2 }
        val nuke = testGame.addUnit(nukeUnit.name, barbarians, testGame.getTile(0,2))
        val targetTile = defaultDefenderUnit.getTile()
        targetTile.setExplored(barbarians, true)
        assertTrue(barbarians.getDiplomacyManager(defenderCiv) == null)

        // when
        val mayUseNuke = Nuke.mayUseNuke(MapUnitCombatant(nuke), targetTile)

        // then
        assertTrue(mayUseNuke)
    }

    @Test
    fun `should give diplomacy penality for using a nuke`() {
        // given
        val thirdCiv = testGame.addCiv()
        testGame.addUnit("Warrior", thirdCiv, testGame.getTile(0,-3))  // need unit or civ is considered defeated

        testGame.addCity(attackerCiv, testGame.getTile(0,1))
        val attackerUnit = testGame.addUnit("Atomic Bomb", attackerCiv, testGame.getTile(0,1))

        attackerCiv.diplomacyFunctions.makeCivilizationsMeet(defenderCiv)
        attackerCiv.diplomacyFunctions.makeCivilizationsMeet(thirdCiv)

        // when
        Battle.attackOrNuke(MapUnitCombatant(attackerUnit), AttackableTile(attackerUnit.getTile(), defaultDefenderUnit.currentTile, 0f, null))

        // then
        assertEquals(-75f, defenderCiv.getDiplomacyManager(attackerCiv)!!.opinionOfOtherCiv()) // 50 for nuke, 25 for war declaration
        assertEquals(-5f, thirdCiv.getDiplomacyManager(attackerCiv)!!.opinionOfOtherCiv()) // 5 for warmongering, unaffected by nuke
    }

    @Test
    fun `should always destroy unit directly hit by nuke`() {
        // given
        val megaWarrior = testGame.createBaseUnit("Sword").apply { strength = 1_000_000 }
        val defenderUnit = testGame.addUnit(megaWarrior.name, defenderCiv, testGame.getTile(0,1))

        testGame.addCity(attackerCiv, testGame.getTile(0,1))
        val attackerUnit = testGame.addUnit("Atomic Bomb", attackerCiv, testGame.getTile(0,1))
        attackerCiv.resourceStockpiles["Uranium"] = 1

        // when
        Battle.attackOrNuke(MapUnitCombatant(attackerUnit), AttackableTile(attackerUnit.getTile(), defenderUnit.currentTile, 0f, null))

        // then
        assertTrue(defenderUnit.isDestroyed)
    }

    @Test
    fun `should damage ALL units in blast radius`() {
        // given
        val thirdCiv = testGame.addCiv()
        val thirdCivUnit = testGame.addUnit("Warrior", thirdCiv, testGame.getTile(0,2))
        val defenderUnit = testGame.addUnit("Warrior", defenderCiv, testGame.getTile(0,1))

        testGame.addCity(attackerCiv, testGame.getTile(0,1))
        val attackerUnit = testGame.addUnit("Atomic Bomb", attackerCiv, testGame.getTile(0,1))

        // when
        Battle.attackOrNuke(MapUnitCombatant(attackerUnit), AttackableTile(attackerUnit.getTile(), defaultDefenderUnit.currentTile, 0f, null))

        // then
        assertTrue(defenderUnit.health < 100)
        assertTrue(thirdCivUnit.health < 100)
        assertTrue(defaultAttackerUnit.health < 100)  // even attacker's own units
        assertTrue(defaultDefenderUnit.health < 100)
    }
    @Test
    fun `should kill people in city`() {
        // given
        val defenderCity = testGame.addCity(defenderCiv, testGame.getTile(2, 0), initialPopulation = 10)

        testGame.addCity(attackerCiv, testGame.getTile(0,1))
        val attackerUnit = testGame.addUnit("Atomic Bomb", attackerCiv, testGame.getTile(0,1))

        // when
        Battle.attackOrNuke(MapUnitCombatant(attackerUnit), AttackableTile(attackerUnit.getTile(), defenderCity.getCenterTile(), 0f, null))

        // then
        assertTrue(defenderCity.population.population in 3..7)  // there is some randomness in population killed
    }

    @Test
    fun `should kill fewer people in city with bomb shelter`() {
        // given
        val defenderCity = testGame.addCity(defenderCiv, testGame.getTile(2, 0), initialPopulation = 10)
        val building = testGame.createBuilding("Population loss from nuclear attacks [-100]% [in this city]")
        defenderCity.cityConstructions.addBuilding(building.name)

        testGame.addCity(attackerCiv, testGame.getTile(0,1))
        val attackerUnit = testGame.addUnit("Atomic Bomb", attackerCiv, testGame.getTile(0,1))

        // when
        Battle.attackOrNuke(MapUnitCombatant(attackerUnit), AttackableTile(attackerUnit.getTile(), defenderCity.getCenterTile(), 0f, null))

        // then
        assertEquals(10, defenderCity.population.population)
    }

    @Test
    fun `should not destroy city with nuclear missile when capital`() {
        // given
        val defenderCity = testGame.addCity(defenderCiv, testGame.getTile(2, 0), initialPopulation = 1)

        testGame.addCity(attackerCiv, testGame.getTile(0,1))
        val attackerUnit = testGame.addUnit("Nuclear Missile", attackerCiv, testGame.getTile(0,1))

        // when
        Battle.attackOrNuke(MapUnitCombatant(attackerUnit), AttackableTile(attackerUnit.getTile(), defenderCity.getCenterTile(), 0f, null))

        // then
        assertTrue(testGame.getTile(2, 0).isCityCenter())
    }

    @Test
    fun `should destroy city with nuclear missile when not capital and below population threshold`() {
        // given
        testGame.addCity(defenderCiv, testGame.getTile(2, 0), initialPopulation = 1) // capital
        val nonCapitalDefenderCity = testGame.addCity(defenderCiv, testGame.getTile(3, 0), initialPopulation = 1)

        testGame.addCity(attackerCiv, testGame.getTile(0,1))
        val attackerUnit = testGame.addUnit("Nuclear Missile", attackerCiv, testGame.getTile(0,1))

        // when
        Battle.attackOrNuke(MapUnitCombatant(attackerUnit), AttackableTile(attackerUnit.getTile(), nonCapitalDefenderCity.getCenterTile(), 0f, null))

        // then
        assertFalse(testGame.getTile(3,0).isCityCenter())
        assertTrue(testGame.getTile(3,0).terrainFeatures.contains("Fallout"))
    }

    @Test
    fun `should not destroy city with nuclear missile when not capital and above population threshold`() {
        // given
        testGame.addCity(defenderCiv, testGame.getTile(2, 0), initialPopulation = 1) // capital
        val nonCapitalDefenderCity = testGame.addCity(defenderCiv, testGame.getTile(3,0), initialPopulation = 7)

        testGame.addCity(attackerCiv, testGame.getTile(0,1))
        val attackerUnit = testGame.addUnit("Nuclear Missile", attackerCiv, testGame.getTile(0,1))

        // when
        Battle.attackOrNuke(MapUnitCombatant(attackerUnit), AttackableTile(attackerUnit.getTile(), nonCapitalDefenderCity.getCenterTile(), 0f, null))

        // then
        assertTrue(testGame.getTile(3,0).isCityCenter())
    }

    @Test
    fun `should consume nuke on usage`() {
        // given
        testGame.addCity(attackerCiv, testGame.getTile(0,1))
        val attackerUnit = testGame.addUnit("Atomic Bomb", attackerCiv, testGame.getTile(0,1))

        // when
        Battle.attackOrNuke(MapUnitCombatant(attackerUnit), AttackableTile(attackerUnit.getTile(), defaultDefenderUnit.getTile(), 0f, null))

        // then
        assertTrue(attackerUnit.isDestroyed)
    }

    
    @Test
    fun `should trigger damage triggers when ranged attacking`() {
        // given
        val unitType = testGame.createBaseUnit("Archery",
            "[This Unit] takes [5] damage <upon damaging a [Test] unit>")
        unitType.rangedStrength = 10
        val attackerUnit = testGame.addUnit(unitType.name, attackerCiv, testGame.getTile(0,1))
        attackerUnit.currentMovement = 2f
        defaultDefenderUnit.health = 1

        // when
        defaultDefenderUnit.setStatus("Test", 1)
        Battle.attack(MapUnitCombatant(attackerUnit), MapUnitCombatant(defaultDefenderUnit))

        // then
        assertEquals(95, attackerUnit.health)
        assertTrue(defaultDefenderUnit.isDestroyed)
    }

    @Test
    fun `Perform extra ranged attack if unique is present`() {
        // given
        val attackerUnit = testGame.addDefaultMeleeUnitWithUniques(attackerCiv, testGame.getTile(0,1), "Before engaging in combat performs an extra ranged attack with [50]% of melee combat strength")

        // when
        val damageDealt = Battle.attack(MapUnitCombatant(attackerUnit), MapUnitCombatant(defaultDefenderUnit))

        // then
        assertEquals(50, damageDealt.attackerDealt) // Attacker deals damage from both the ranged attack and melee attack
        assertEquals(27, damageDealt.defenderDealt)
        assertEquals(73, attackerUnit.health)
        assertEquals(50, defaultDefenderUnit.health)
    }

    @Test
    fun `extra ranged attack vs barbarians`() {
        // given
        val attackerUnit = testGame.addDefaultMeleeUnitWithUniques(attackerCiv, testGame.getTile(0,1), "Before engaging in combat performs an extra ranged attack with [50]% of melee combat strength")
        attackerUnit.promotions.XP = 28
        val barbarianCiv = testGame.addBarbarianCiv()
        val barbarianUnit = testGame.addUnit("Brute", barbarianCiv, testGame.getTile(0,2))

        // when
        val damageDealt = Battle.attack(MapUnitCombatant(attackerUnit), MapUnitCombatant(barbarianUnit))

        // then
        assertEquals(33, attackerUnit.promotions.XP) // Attacker should get no XP from ranged attack, full xp from melee attack
    }

    @Test
    fun `extra ranged attack lands before the defender withdraws from melee combat`() {
        // given
        defaultDefenderUnit.removeFromTile()
        val attackerUnit = testGame.addDefaultMeleeUnitWithUniques(attackerCiv, testGame.getTile(0,1), "Before engaging in combat performs an extra ranged attack with [50]% of melee combat strength")
        val defenderUnit = testGame.addDefaultMeleeUnitWithUniques(defenderCiv, testGame.getTile(0,0), UniqueType.WithdrawsBeforeMeleeCombat.text)
        defenderUnit.currentMovement = 2f

        // when
        val damageDealt = Battle.attack(MapUnitCombatant(attackerUnit), MapUnitCombatant(defenderUnit))

        // then
        assertTrue(defenderUnit.health < 100) // the extra ranged attack hit before the withdrawal
        assertEquals(100 - defenderUnit.health, damageDealt.attackerDealt)
        assertEquals(0, damageDealt.defenderDealt)
        assertEquals(100, attackerUnit.health)
        assertFalse(defenderUnit.getTile().position.eq(0,0)) // defender then withdrew
        assertTrue(attackerUnit.getTile().position.eq(0,1)) // attacker did not move
    }
}
