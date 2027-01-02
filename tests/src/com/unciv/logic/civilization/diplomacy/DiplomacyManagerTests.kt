package com.unciv.logic.civilization.diplomacy

import com.unciv.logic.civilization.Civilization
import com.unciv.logic.civilization.diplomacy.DiplomacyTurnManager.nextTurn
import com.unciv.logic.map.HexCoord
import com.unciv.logic.map.tile.Tile
import com.unciv.models.ruleset.BeliefType
import com.unciv.testing.BaseTestRunner
import com.unciv.testing.TestGame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(BaseTestRunner::class)
class DiplomacyManagerTests {

    private val testGame = TestGame()

    fun addCiv(cityStateType: String? = null, defaultUnitTile: Tile? = null) = testGame.addCiv(cityStateType = cityStateType).apply { testGame.addUnit("Warrior", this@apply, defaultUnitTile) }
    // We need to add units so they are not considered defeated, since defeated civs are filtered out of knowncivs
    private val a = addCiv()
    private val b = addCiv()
    private val c = addCiv()
    private val d = addCiv()


    private fun meet(civilization: Civilization, otherCivilization: Civilization) {
        civilization.diplomacyFunctions.makeCivilizationsMeet(otherCivilization)
    }

    @Before
    fun setUp() {
        testGame.makeHexagonalMap(4)
    }

    @Test
    fun `getCommonKnownCivs does not include either DiplomacyManagers's civs`() {
        meet(a, b)
        val commonKnownCivs = a.getDiplomacyManager(b)!!.getCommonKnownCivs()

        assertTrue(a !in commonKnownCivs)
        assertTrue(b !in commonKnownCivs)
    }

    @Test
    fun `getCommonKnownCivs includes civs met by both civs`() {
        meet(a,b)
        meet(b,c)
        meet(c,a)
        val commonKnownCivs = a.getDiplomacyManager(b)!!.getCommonKnownCivs()

        assertTrue(c in commonKnownCivs)
    }

    @Test
    fun `getCommonKnownCivs does not include civs met by only one civ`() {
        meet(a,b)
        meet(a,c)
        val commonKnownCivs = a.getDiplomacyManager(b)!!.getCommonKnownCivs()

        assertTrue(c !in commonKnownCivs)
    }

    @Test
    fun getCommonKnownCivsIsEqualForMirroredDiplomacyManagers() {
        meet(a,b)
        meet(a,c)
        meet(b,c)
        meet(a,d)
        meet(b,d)

        assertEquals(
            a.getDiplomacyManager(b)!!.getCommonKnownCivs(),
            b.getDiplomacyManager(a)!!.getCommonKnownCivs()
        )
    }

    @Test
    fun `should have 0 opinion when just met`() {
        // when
        meet(a, b)

        // then
        val opinionOfOtherCiv = a.getDiplomacyManager(b)!!.opinionOfOtherCiv()
        assertEquals(0f, opinionOfOtherCiv)
    }

    @Test
    fun `should change opinion when denouncing`() {
        // given
        meet(a, b)

        // when
        a.getDiplomacyManager(b)!!.denounce()

        // then
        val aOpinionOfB = a.getDiplomacyManager(b)!!.opinionOfOtherCiv()
        val bOpinionOfA = b.getDiplomacyManager(a)!!.opinionOfOtherCiv()

        // B is upset that A denounced them
        assertEquals(DiplomacyManager.INITIAL_OPINION_CHANGE_WHEN_DENOUNCED, bOpinionOfA)
     
        // A denounces B because A already dislikes B
        // denouncing simply reflects that - it does not change their opinion further
        assertEquals(0f, aOpinionOfB)
    }

    @Test
    fun `should change opinions when liberating city`() {
        // given
        meet(a, b)
        meet(a, c)
        meet(c, b)
        meet(a, d)
        meet(b, d)
        meet(c, d)

        testGame.gameInfo.currentPlayerCiv = addCiv() // otherwise test crashes when puppetying city
        testGame.gameInfo.currentPlayer = testGame.gameInfo.currentPlayerCiv.civID

        val bCity = testGame.addCity(b, testGame.getTile(HexCoord.Zero), initialPopulation = 2)
        testGame.addCity(b, testGame.getTile(1,1))  // another city otherwise b is destroyed when bCity is captured
        bCity.puppetCity(c)

        // when
        bCity.liberateCity(a)

        // then
        val aOpinionOfB = a.getDiplomacyManager(b)!!.opinionOfOtherCiv()
        val bOpinionOfA = b.getDiplomacyManager(a)!!.opinionOfOtherCiv()
        val cOpinionOfA = c.getDiplomacyManager(a)!!.opinionOfOtherCiv()
        val dOpinionOfA = d.getDiplomacyManager(a)!!.opinionOfOtherCiv()

        assertEquals(0f, aOpinionOfB) // A shouldn't change its opinion of others
        assertEquals(66f, bOpinionOfA) // massive boost, liberated their city
        assertEquals(0f, cOpinionOfA) // city conquering counters liberated city
        assertEquals(6f, dOpinionOfA) // small boost, liberated another civ's city
    }

    @Test
    fun `should change opinions when conquering city`() {
        // given
        meet(a, b)
        meet(a, c)
        meet(c, b)

        testGame.gameInfo.currentPlayerCiv = addCiv() // otherwise test crashes when puppetying city
        testGame.gameInfo.currentPlayer = testGame.gameInfo.currentPlayerCiv.civID

        val bCity = testGame.addCity(b, testGame.getTile(HexCoord.Zero), initialPopulation = 2)
        testGame.addCity(b, testGame.getTile(1,1))  // another city otherwise b is destroyed when bCity is captured

        // when
        bCity.puppetCity(a)

        // then
        val aOpinionOfB = a.getDiplomacyManager(b)!!.opinionOfOtherCiv()
        val bOpinionOfA = b.getDiplomacyManager(a)!!.opinionOfOtherCiv()
        val cOpinionOfA = c.getDiplomacyManager(a)!!.opinionOfOtherCiv()

        assertEquals(0f, aOpinionOfB) // A shouldn't change its opinion of others
        assertEquals(-85f, bOpinionOfA) // massive penality, conquered their city
        assertEquals(-8f, cOpinionOfA) // warmonging penalty
    }

    @Test
    fun `should make city state friend when over threshold`() {
        // given
        val cityState = addCiv(cityStateType = "Militaristic")
        meet(a, cityState)

        // when
        cityState.getDiplomacyManager(a)!!.addInfluence(31f)

        // then
        assertTrue(cityState.getDiplomacyManager(a)!!.isRelationshipLevelEQ(RelationshipLevel.Friend))
    }

    @Test
    fun `gold gift updates city state friend bonuses immediately`() {
        // given
        val cityState = addCiv(cityStateType = "Militaristic")
        meet(a, cityState)
        val diplomacy = cityState.getDiplomacyManager(a)!!
        diplomacy.setInfluence(20f)
        a.cache.updateCivResources()
        val friendBonusUniqueMap = cityState.cityStateType.friendBonusUniqueMap
        assertFalse(a.cache.cityStateBonusUniqueMaps.contains(friendBonusUniqueMap))

        // when
        a.addGold(250)
        cityState.cityStateFunctions.receiveGoldGift(a, 250)

        // then
        assertTrue(diplomacy.isRelationshipLevelEQ(RelationshipLevel.Friend))
        assertTrue(a.cache.cityStateBonusUniqueMaps.contains(friendBonusUniqueMap))
    }

    @Test
    fun `gold tribute updates city state friend bonuses immediately`() {
        // given
        val cityState = addCiv(cityStateType = "Militaristic")
        meet(a, cityState)
        val diplomacy = cityState.getDiplomacyManager(a)!!
        diplomacy.setInfluence(40f)
        a.cache.updateCivResources()
        val friendBonusUniqueMap = cityState.cityStateType.friendBonusUniqueMap
        assertTrue(a.cache.cityStateBonusUniqueMaps.contains(friendBonusUniqueMap))

        // when
        cityState.cityStateFunctions.tributeGold(a)

        // then
        assertEquals(25f, diplomacy.getInfluence())
        assertFalse(a.cache.cityStateBonusUniqueMaps.contains(friendBonusUniqueMap))
    }

    @Test
    fun `city state joining ally war updates friend bonuses immediately`() {
        // given
        val cityState = addCiv(cityStateType = "Militaristic")
        meet(a, b)
        meet(a, cityState)
        meet(b, cityState)
        cityState.getDiplomacyManager(b)!!.setInfluence(70f)
        cityState.getDiplomacyManager(a)!!.setInfluence(40f)
        a.cache.updateCivResources()
        val friendBonusUniqueMap = cityState.cityStateType.friendBonusUniqueMap
        assertTrue(a.cache.cityStateBonusUniqueMaps.contains(friendBonusUniqueMap))

        // when
        a.getDiplomacyManager(b)!!.declareWar()

        // then
        assertTrue(cityState.isAtWarWith(a))
        assertFalse(a.cache.cityStateBonusUniqueMaps.contains(friendBonusUniqueMap))
    }

    @Test
    fun `spy coup influence loss updates city state friend bonuses immediately`() {
        // given
        val cityState = addCiv(cityStateType = "Militaristic")
        meet(a, cityState)
        val diplomacy = cityState.getDiplomacyManager(a)!!
        diplomacy.setInfluence(35f)
        a.cache.updateCivResources()
        val friendBonusUniqueMap = cityState.cityStateType.friendBonusUniqueMap
        assertTrue(a.cache.cityStateBonusUniqueMaps.contains(friendBonusUniqueMap))

        // when
        diplomacy.reduceInfluence(10f)

        // then
        assertEquals(25f, diplomacy.getInfluence())
        assertFalse(a.cache.cityStateBonusUniqueMaps.contains(friendBonusUniqueMap))
    }

    @Test
    fun `declaring war for protected city state updates friend bonuses immediately`() {
        // given
        val cityState = addCiv(cityStateType = "Militaristic")
        meet(a, b)
        meet(a, cityState)
        meet(b, cityState)
        cityState.cityStateFunctions.addProtectorCiv(a)
        val diplomacy = cityState.getDiplomacyManager(a)!!
        diplomacy.setInfluence(10f)
        a.cache.updateCivResources()
        val friendBonusUniqueMap = cityState.cityStateType.friendBonusUniqueMap
        assertFalse(a.cache.cityStateBonusUniqueMaps.contains(friendBonusUniqueMap))

        // when
        a.getDiplomacyManager(b)!!.declareWarForCityState(cityState, WarType.ProtectedCityStateWar)

        // then
        assertEquals(40f, diplomacy.getInfluence())
        assertTrue(a.cache.cityStateBonusUniqueMaps.contains(friendBonusUniqueMap))
    }

    @Test
    fun `should make city state allied when over threshold and no other civ are allied`() {
        // given
        val cityState = addCiv(cityStateType = "Militaristic")
        meet(a, cityState)

        // when
        cityState.getDiplomacyManager(a)!!.addInfluence(61f)

        // then
        assertTrue(cityState.getDiplomacyManager(a)!!.isRelationshipLevelEQ(RelationshipLevel.Ally))
    }

    @Test
    fun `should not make city state allied when over threshold and other civ has more influence`() {
        // given
        val cityState = addCiv(cityStateType = "Militaristic")
        meet(a, cityState)
        meet(b, cityState)
        cityState.getDiplomacyManager(a)!!.addInfluence(70f)

        // when
        cityState.getDiplomacyManager(b)!!.addInfluence(61f)

        // then
        assertTrue(cityState.getDiplomacyManager(a)!!.isRelationshipLevelEQ(RelationshipLevel.Ally))
        assertTrue(cityState.getDiplomacyManager(b)!!.isRelationshipLevelEQ(RelationshipLevel.Friend))
    }

    @Test
    fun `should make city state allied when over threshold and most influencial`() {
        // given
        val cityState = addCiv(cityStateType = "Militaristic")
        meet(a, b)
        meet(a, cityState)
        meet(b, cityState)
        cityState.getDiplomacyManager(a)!!.addInfluence(61f)

        // when
        cityState.getDiplomacyManager(b)!!.addInfluence(70f)

        // then
        assertTrue(cityState.getDiplomacyManager(a)!!.isRelationshipLevelEQ(RelationshipLevel.Friend))
        assertTrue(cityState.getDiplomacyManager(b)!!.isRelationshipLevelEQ(RelationshipLevel.Ally))
        assertEquals(-10f, a.getDiplomacyManager(b)!!.diplomaticModifiers[DiplomaticModifiers.StoleOurAlly.name])
        assertFalse(b.getDiplomacyManager(a)!!.hasModifier(DiplomaticModifiers.StoleOurAlly))
    }

    @Test
    fun `should cap stole city-state ally penalty at -100`() {
        // given
        val cityState = addCiv(cityStateType = "Militaristic")
        meet(a, b)
        meet(a, cityState)
        meet(b, cityState)
        cityState.getDiplomacyManager(a)!!.setInfluence(61f)
        a.getDiplomacyManager(b)!!.setModifier(DiplomaticModifiers.StoleOurAlly, -95f)

        // when
        cityState.getDiplomacyManager(b)!!.setInfluence(70f)

        // then
        assertEquals(-100f, a.getDiplomacyManager(b)!!.diplomaticModifiers[DiplomaticModifiers.StoleOurAlly.name])

        // when stolen again while already at -100
        cityState.getDiplomacyManager(a)!!.setInfluence(80f)
        cityState.getDiplomacyManager(b)!!.setInfluence(90f)

        // then it remains capped at -100
        assertEquals(-100f, a.getDiplomacyManager(b)!!.diplomaticModifiers[DiplomaticModifiers.StoleOurAlly.name])
    }

    @Test
    fun `should cap stole city-state ally penalty after repeated alternating steals`() {
        // given
        val cityState = addCiv(cityStateType = "Militaristic")
        meet(a, b)
        meet(a, cityState)
        meet(b, cityState)
        var influence = 60f
        cityState.getDiplomacyManager(a)!!.setInfluence(influence)

        // when — twelve steals in each direction with no turns between them
        repeat(12) {
            influence += 10f
            cityState.getDiplomacyManager(b)!!.setInfluence(influence)
            influence += 10f
            cityState.getDiplomacyManager(a)!!.setInfluence(influence)
        }

        // then
        assertEquals(-100f, a.getDiplomacyManager(b)!!.diplomaticModifiers[DiplomaticModifiers.StoleOurAlly.name])
        assertEquals(-100f, b.getDiplomacyManager(a)!!.diplomaticModifiers[DiplomaticModifiers.StoleOurAlly.name])
    }

    @Test
    fun `should clamp legacy stole city-state ally penalty on next turn`() {
        // given
        meet(a, b)
        meet(a, c)
        meet(a, d)
        val aToB = a.getDiplomacyManager(b)!!
        val aToC = a.getDiplomacyManager(c)!!
        val aToD = a.getDiplomacyManager(d)!!
        aToB.setModifier(DiplomaticModifiers.StoleOurAlly, -272f)
        aToC.setModifier(DiplomaticModifiers.StoleOurAlly, -40f)

        // when
        aToB.nextTurn()
        aToC.nextTurn()
        aToD.nextTurn()

        // then
        val clamped = aToB.diplomaticModifiers[DiplomaticModifiers.StoleOurAlly.name]!!
        assertTrue(clamped >= -100f && clamped < 0f)
        val decayed = aToC.diplomaticModifiers[DiplomaticModifiers.StoleOurAlly.name]!!
        assertTrue(decayed > -40f && decayed < 0f)
        assertFalse(aToD.hasModifier(DiplomaticModifiers.StoleOurAlly))
    }

    @Test
    fun `should make city state angry when at war regardless of previous influence`() {
        // given
        val cityState = addCiv(cityStateType = "Militaristic")
        meet(a, cityState)
        cityState.getDiplomacyManager(a)!!.addInfluence(61f)

        // when
        a.getDiplomacyManager(cityState)!!.declareWar()

        // then
        assertTrue(cityState.getDiplomacyManager(a)!!.isRelationshipLevelEQ(RelationshipLevel.Unforgivable))
        assertEquals(-60f, cityState.getDiplomacyManager(a)!!.getInfluence())
    }

    @Test
    fun `should gain previous influence in city state after indirect war`() {
        // given
        val cityState = addCiv(cityStateType = "Militaristic", testGame.getTile(HexCoord.Zero)) // making peace tries to move units around, so we need to initialize their positions
        val e = addCiv(defaultUnitTile = testGame.getTile(HexCoord(1,0)))
        meet(e, cityState)
        // we cannot be allied and simoultaneously having a city state declare indirect war on us
        cityState.getDiplomacyManager(e)!!.addInfluence(31f)
        cityState.getDiplomacyManager(e)!!.declareWar(DeclareWarReason(WarType.DefensivePactWar, a))

        // when
        e.getDiplomacyManager(cityState)!!.makePeace()

        // then
        assertTrue(cityState.getDiplomacyManager(e)!!.isRelationshipLevelEQ(RelationshipLevel.Friend))
        assertEquals(31f, cityState.getDiplomacyManager(e)!!.getInfluence())
    }

    @Test
    fun `should degrade influence in city state on next turn`() {
        // given
        val cityState = addCiv(cityStateType = "Mercantile")
        cityState.cityStatePersonality = CityStatePersonality.Neutral
        meet(a, cityState)

        cityState.getDiplomacyManager(a)!!.addInfluence(30f)

        // when
        cityState.getDiplomacyManager(a)!!.nextTurn()

        // then
        assertEquals(29f, cityState.getDiplomacyManager(a)!!.getInfluence())
    }

    @Test
    fun `should degrade influence in hostile city state on next turn`() {
        // given
        val cityState = addCiv(cityStateType = "Militaristic")
        cityState.cityStatePersonality = CityStatePersonality.Hostile
        meet(a, cityState)

        cityState.getDiplomacyManager(a)!!.addInfluence(30f)

        // when
        cityState.getDiplomacyManager(a)!!.nextTurn()

        // then
        assertEquals(28.5f, cityState.getDiplomacyManager(a)!!.getInfluence())
    }

    @Test
    fun `should degrade influence in city state when sharing religion on next turn`() {
        // given
        val cityState = addCiv(cityStateType = "Mercantile")
        cityState.cityStatePersonality = CityStatePersonality.Neutral

        meet(a, cityState)

        // to spread religion, need cities
        testGame.addCity(a, testGame.getTile(HexCoord.Zero))
        val cityStateCapital = testGame.addCity(cityState, testGame.getTile(HexCoord(1,0)), initialPopulation = 2)

        val religion = testGame.addReligion(a)
        val belief = testGame.createBelief(BeliefType.Founder, "[+1 Food] from every [Shrine]")
        religion.addBeliefs(listOf(belief))
        cityStateCapital.religion.addPressure(religion.name, 1000)

        cityState.getDiplomacyManager(a)!!.addInfluence(30f)

        // when
        cityState.getDiplomacyManager(a)!!.nextTurn()

        // then
        assertEquals(29.25f, cityState.getDiplomacyManager(a)!!.getInfluence())
    }

    @Test
    fun `should increase influence in city state when under resting points`() {
        // given
        val cityState = addCiv(cityStateType = "Mercantile")
        cityState.cityStatePersonality = CityStatePersonality.Neutral
        meet(a, cityState)

        cityState.getDiplomacyManager(a)!!.addInfluence(-30f)

        // when
        cityState.getDiplomacyManager(a)!!.nextTurn()

        // then
        assertEquals(-29f, cityState.getDiplomacyManager(a)!!.getInfluence())
    }

    @Test
    fun `should increase influence in city state when under resting points and sharing religion`() {
        // given
        val cityState = addCiv(cityStateType = "Mercantile")
        cityState.cityStatePersonality = CityStatePersonality.Neutral
        meet(a, cityState)

        // to spread religion, need cities
        testGame.addCity(a, testGame.getTile(HexCoord.Zero))
        val cityStateCapital = testGame.addCity(cityState, testGame.getTile(HexCoord(1,0)), initialPopulation = 2)

        val religion = testGame.addReligion(a)
        val belief = testGame.createBelief(BeliefType.Founder, "[+1 Food] from every [Shrine]")
        religion.addBeliefs(listOf(belief))
        cityStateCapital.religion.addPressure(religion.name, 1000)

        cityState.getDiplomacyManager(a)!!.addInfluence(-30f)

        // when
        cityState.getDiplomacyManager(a)!!.nextTurn()

        // then
        assertEquals(-28.5f, cityState.getDiplomacyManager(a)!!.getInfluence())
    }

    @Test
    fun `should give science for research agreement`() {
        // given
        meet(a, b)

        testGame.addCity(a, testGame.getTile(HexCoord.Zero), initialPopulation = 10)
        testGame.addCity(b, testGame.getTile(HexCoord(1,0)), initialPopulation = 20)

        val expectedSciencePerTurnCivA = 13 // 10 pop, 3 palace. Smaller than 23 science per turn of civ B (20 pop, 3 palace)
        val turns = 10

        // when
        a.getDiplomacyManager(b)!!.setFlag(DiplomacyFlags.ResearchAgreement, turns)
        b.getDiplomacyManager(a)!!.setFlag(DiplomacyFlags.ResearchAgreement, turns)
        repeat(turns) {
            a.getDiplomacyManager(b)!!.nextTurn()
            b.getDiplomacyManager(a)!!.nextTurn()
        }

        // then
        assertFalse(a.getDiplomacyManager(b)!!.hasFlag(DiplomacyFlags.ResearchAgreement))
        assertFalse(b.getDiplomacyManager(a)!!.hasFlag(DiplomacyFlags.ResearchAgreement))
        assertEquals(expectedSciencePerTurnCivA * turns, a.tech.scienceFromResearchAgreements)
        assertEquals(expectedSciencePerTurnCivA * turns, b.tech.scienceFromResearchAgreements)
    }

    @Test
    fun `liberating city-state keeps third-party influence and applies Civ5 liberator formula`() {
        // given — CS with varied influence; capture then liberate (resurrection)
        val cityState = addCiv(cityStateType = "Militaristic")
        val liberator = addCiv()
        val conqueror = addCiv()
        val ally = addCiv()
        val rival = addCiv()

        meet(liberator, cityState)
        meet(conqueror, cityState)
        meet(ally, cityState)
        meet(rival, cityState)
        meet(liberator, conqueror)
        meet(liberator, ally)
        meet(liberator, rival)

        testGame.gameInfo.currentPlayerCiv = addCiv()
        testGame.gameInfo.currentPlayer = testGame.gameInfo.currentPlayerCiv.civID

        val csCity = testGame.addCity(cityState, testGame.getTile(HexCoord.Zero), initialPopulation = 2)
        cityState.getDiplomacyManager(ally)!!.setInfluence(93f)
        cityState.getDiplomacyManager(rival)!!.setInfluence(-20f)
        cityState.getDiplomacyManager(liberator)!!.setInfluence(19f)

        csCity.puppetCity(conqueror)
        assertTrue(cityState.isDefeated())
        assertEquals(93f, cityState.getDiplomacyManager(ally)!!.getInfluence(), 0.01f)
        assertEquals(-20f, cityState.getDiplomacyManager(rival)!!.getInfluence(), 0.01f)

        // when
        csCity.liberateCity(liberator)

        // then — third parties unchanged (no full diplo wipe); liberator gets Civ5-style bonus
        assertFalse(cityState.isDefeated())
        assertEquals(cityState, csCity.civ)
        assertEquals(93f, cityState.getDiplomacyManager(ally)!!.getInfluence(), 0.01f)
        assertEquals(-20f, cityState.getDiplomacyManager(rival)!!.getInfluence(), 0.01f)
        // max(max(-60, 93, -20), 19) + 105 = 93 + 105 = 198
        assertEquals(198f, cityState.getDiplomacyManager(liberator)!!.getInfluence(), 0.01f)
    }

    @Test
    fun `peace treaty blocks indirect wars and holds until both copies expire`() {
        // given
        val cityState = addCiv(cityStateType = "Militaristic")
        meet(a, b)
        meet(a, c)
        meet(b, c)
        meet(a, cityState)
        meet(c, cityState)

        val abDiplo = a.getDiplomacyManager(b)!!
        val baDiplo = b.getDiplomacyManager(a)!!
        abDiplo.addPeaceTreaty()

        val csDiplo = cityState.getDiplomacyManager(a)!!
        csDiplo.addPeaceTreaty()

        // Defensive pact with c and city-state alliance with c must not break active peace treaties with a
        c.getDiplomacyManager(b)!!.signDefensivePact(30)
        cityState.getDiplomacyManager(c)!!.setInfluence(70f)

        // when
        a.getDiplomacyManager(c)!!.declareWar()

        // then
        assertTrue(a.isAtWarWith(c))
        assertFalse(a.isAtWarWith(b))
        assertFalse(a.isAtWarWith(cityState))
        assertTrue(abDiplo.turnsToPeaceTreaty() > 0)
        assertTrue(csDiplo.turnsToPeaceTreaty() > 0)

        // Peace treaty copies tick down on different players' turns: expiring only b's copy must still block war
        val duration = baDiplo.turnsToPeaceTreaty()
        repeat(duration) { baDiplo.nextTurn() }
        repeat(duration - 1) { abDiplo.nextTurn() }

        assertEquals(1, baDiplo.turnsToPeaceTreaty())
        assertFalse(baDiplo.canAttack())
        assertFalse(baDiplo.canDeclareWar())
        baDiplo.declareWar()
        assertFalse(b.isAtWarWith(a))

        // Once both sides' copies expire, war can be declared
        abDiplo.nextTurn()
        assertEquals(0, baDiplo.turnsToPeaceTreaty())
        assertTrue(baDiplo.canDeclareWar())
        baDiplo.declareWar()
        assertTrue(b.isAtWarWith(a))
    }

}
