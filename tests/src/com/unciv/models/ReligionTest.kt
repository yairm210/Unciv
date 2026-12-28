package com.unciv.models

import com.unciv.testing.BaseTestRunner
import com.unciv.testing.TestGame
import org.junit.Assert
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(BaseTestRunner::class)
class ReligionTest {

    @Test
    fun `buildingsPurchasableByBeliefs updates when beliefs are added after first access`() {
        val testGame = TestGame()
        val civ = testGame.addCiv()
        val religion = testGame.addReligion(civ)

        // Accessing before enhancement used to cache an empty list permanently via `by lazy`
        Assert.assertEquals(emptyList<String>(), religion.buildingsPurchasableByBeliefs)

        religion.addBelief("Pagodas")
        Assert.assertEquals(listOf("Pagoda"), religion.buildingsPurchasableByBeliefs)

        religion.addBelief("Mosques")
        Assert.assertEquals(setOf("Pagoda", "Mosque"), religion.buildingsPurchasableByBeliefs.toSet())
    }

    @Test
    fun `clone preserves buildingsPurchasableByBeliefs`() {
        val testGame = TestGame()
        val civ = testGame.addCiv()
        val religion = testGame.addReligion(civ)
        religion.addBelief("Pagodas")

        val cloned = religion.clone()
        Assert.assertEquals(listOf("Pagoda"), cloned.buildingsPurchasableByBeliefs)

        cloned.addBelief("Cathedrals")
        Assert.assertEquals(listOf("Pagoda"), religion.buildingsPurchasableByBeliefs)
        Assert.assertEquals(setOf("Pagoda", "Cathedral"), cloned.buildingsPurchasableByBeliefs.toSet())
    }
}
