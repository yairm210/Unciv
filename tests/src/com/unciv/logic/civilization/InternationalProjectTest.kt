package com.unciv.logic.civilization

import com.unciv.logic.map.HexCoord
import com.unciv.logic.city.City
import com.unciv.models.InternationalProject
import com.unciv.models.ruleset.Building
import com.unciv.testing.BaseTestRunner
import com.unciv.testing.TestGame
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(BaseTestRunner::class)
class InternationalProjectTest {
    private lateinit var civ1: Civilization
    private lateinit var civ2: Civilization
    private lateinit var city1: City
    private lateinit var city2: City
    private lateinit var building: Building
    private lateinit var project: InternationalProject
    private val testGame = TestGame()

    @Before
    fun setUp() {
        testGame.makeHexagonalMap(5)
        civ1 = testGame.addCiv(isPlayer = true)
        civ2 = testGame.addCiv()
        city1 = testGame.addCity(civ1, testGame.getTile(HexCoord.Zero))
        city2 = testGame.addCity(civ2, testGame.getTile(2, 2))
        building = testGame.createBuilding("Gain [10] [Gold] <if our contribution is the highest>",
            "Gain [10] [Culture] <if contribution is above [[100] / [Remaining [Major] Civilizations]]%>",)
        building.cost = 10 // Base cost, with 2 civs actual cost should be 20
        building.buildingType = Building.BuildingType.InternationalProject.text
        project = testGame.gameInfo.getOrCreateInternationalProject(building.name)
    }

    @Test
    fun `test international project contributions and completion`() {

        assertFalse(project.isConstructed())

        project.contributions[civ1.civID] = 15
        project.contributions[civ2.civID] = 5

        assertEquals(20, project.getTotalContributions())
        assertTrue(project.isGreatestContributor(civ1))
        assertFalse(project.isGreatestContributor(civ2))
        assertTrue(project.isConstructed())
        assertTrue(project.hasContributionAbove(civ1, 74))
        assertFalse(project.hasContributionAbove(civ1, 75))

        project.contributions[civ2.civID] = 15
        assertTrue(project.isGreatestContributor(civ1) && project.isGreatestContributor(civ2))
    }

    @Test
    fun `test international project construction queue logic`() {
        project.contributions[civ1.civID] = 20

        city1.cityConstructions.setCurrentConstruction(building.name)
        city2.cityConstructions.setCurrentConstruction(building.name)

        city1.cityConstructions.constructIfEnough()

        assertFalse(city2.cityConstructions.getCurrentConstruction() == building)
    }

    @Test
    fun `project completion uniques happen (only once)`() {
        val civ1GoldBefore = civ1.gold
        val civ2GoldBefore = civ2.gold

        project.contributions[civ1.civID] = 15
        project.contributions[civ2.civID] = 5

        city1.cityConstructions.setCurrentConstruction(building.name)
        city1.cityConstructions.constructIfEnough()

        assertTrue(civ1.gold == civ1GoldBefore + 10)
        assertFalse(civ2.gold > civ2GoldBefore)

        val civ1GoldAfterCompletion = civ1.gold
        assertFalse(project.completeConstruction())

        city1.cityConstructions.setCurrentConstruction(building.name)
        city1.cityConstructions.constructIfEnough()

        assertEquals(civ1GoldAfterCompletion, civ1.gold)
    }

    @Test
    fun `test removal of missing international projects during backward compatibility normalisation`() {
        val obsoleteProject = InternationalProject("Removed Old Project")
        testGame.gameInfo.internationalProjects["Removed Old Project"] = obsoleteProject

        assertTrue(testGame.gameInfo.internationalProjects.containsKey("Removed Old Project"))

        com.unciv.logic.BackwardCompatibility.run {
            testGame.gameInfo.removeMissingModReferences()
        }

        assertFalse(testGame.gameInfo.internationalProjects.containsKey("Removed Old Project"))
    }
}

