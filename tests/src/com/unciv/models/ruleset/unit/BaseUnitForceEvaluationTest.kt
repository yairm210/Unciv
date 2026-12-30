package com.unciv.models.ruleset.unit

import com.unciv.testing.BaseTestRunner
import com.unciv.testing.TestGame
import org.junit.Assert
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(BaseTestRunner::class)
class BaseUnitForceEvaluationTest {

    @Test
    fun `embarked defense bonus does not inflate Marine above Infantry`() {
        val testGame = TestGame()
        val infantry = testGame.ruleset.units["Infantry"]!!
        val marine = testGame.ruleset.units["Marine"]!!

        Assert.assertTrue(
            "Infantry (${infantry.getForceEvaluation()}) should evaluate stronger than Marine (${marine.getForceEvaluation()})",
            infantry.getForceEvaluation() > marine.getForceEvaluation()
        )
    }

    @Test
    fun `embarked defense promotion does not inflate Conquistador above Knight`() {
        val testGame = TestGame()
        val knight = testGame.ruleset.units["Knight"]!!
        val conquistador = testGame.ruleset.units["Conquistador"]!!

        Assert.assertEquals(knight.getForceEvaluation(), conquistador.getForceEvaluation())
    }

    @Test
    fun `non-embarked defense and vs-embarked bonuses still count in force evaluation`() {
        val testGame = TestGame()
        val baseline = testGame.createBaseUnit("Sword").apply {
            strength = 20
            movement = 2
        }
        val embarkedWhen = testGame.createBaseUnit("Sword", "[+100]% Strength <when defending> <when [Embarked]>").apply {
            strength = 20
            movement = 2
        }
        val embarkedFor = testGame.createBaseUnit("Sword", "[+100]% Strength <when defending> <for [Embarked] units>").apply {
            strength = 20
            movement = 2
        }
        val normalDefense = testGame.createBaseUnit("Sword", "[+50]% Strength <when defending>").apply {
            strength = 20
            movement = 2
        }
        val vsEmbarked = testGame.createBaseUnit("Sword", "[+50]% Strength <vs [Embarked] units>").apply {
            strength = 20
            movement = 2
        }

        Assert.assertEquals(baseline.getForceEvaluation(), embarkedWhen.getForceEvaluation())
        Assert.assertEquals(baseline.getForceEvaluation(), embarkedFor.getForceEvaluation())
        Assert.assertTrue(normalDefense.getForceEvaluation() > baseline.getForceEvaluation())
        Assert.assertTrue(vsEmbarked.getForceEvaluation() > baseline.getForceEvaluation())
    }
}
