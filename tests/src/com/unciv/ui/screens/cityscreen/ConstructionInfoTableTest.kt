package com.unciv.ui.screens.cityscreen

import com.badlogic.gdx.graphics.g2d.Batch
import com.badlogic.gdx.scenes.scene2d.Actor
import com.badlogic.gdx.scenes.scene2d.Group
import com.badlogic.gdx.scenes.scene2d.ui.ScrollPane
import com.badlogic.gdx.scenes.scene2d.ui.TextButton
import com.badlogic.gdx.utils.viewport.StretchViewport
import com.unciv.UncivGame
import com.unciv.dev.FontDesktop
import com.unciv.models.translations.tr
import com.unciv.testing.GdxTestRunner
import com.unciv.testing.TestGame
import com.unciv.ui.components.fonts.FontRulesetIcons
import com.unciv.ui.components.fonts.Fonts
import com.unciv.ui.images.ImageGetter
import com.unciv.ui.screens.basescreen.UncivStage
import com.unciv.view.GameView
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.mock

@RunWith(GdxTestRunner::class)
class ConstructionInfoTableTest {
    @After
    fun tearDown() {
        UncivGame.Current.settings.language = "English"
        UncivGame.Current.translations.clear()
        FontRulesetIcons.rulesetObjectNameToChar.clear() // other tests expect translations without icons
        FontRulesetIcons.charToRulesetImageActor.clear()
    }

    private fun buttonTexts(actor: Actor): List<String> = when (actor) {
        is TextButton -> listOf(actor.text.toString())
        is Group -> actor.children.flatMap { buttonTexts(it) }
        else -> emptyList()
    }

    private fun showButtons(
        language: String,
        buildingName: String = "National College",
        libraryInEveryCity: Boolean = false,
    ): Pair<String, List<String>> {
        val game = TestGame()
        Fonts.fontImplementation = FontDesktop()
        ImageGetter.setNewRuleset(game.ruleset)
        UncivGame.Current.settings.language = language
        UncivGame.Current.translations.tryReadTranslationForCurrentLanguage()

        game.makeHexagonalMap(5)
        val civ = game.addCiv(isPlayer = true)
        val capital = game.addCity(civ, game.getTile(0, 0))
        val otherCity = game.addCity(civ, game.getTile(3, 0))
        capital.cityConstructions.addBuilding("Library")
        if (libraryInEveryCity) otherCity.cityConstructions.addBuilding("Library")

        val building = game.ruleset.buildings.getValue(buildingName)
        val cityView = GameView(game.gameInfo, civ).getCityView(capital)
        val screen = mock(CityScreen::class.java)
        doReturn(cityView).`when`(screen).cityView
        doReturn(UncivStage(StretchViewport(1000f, 700f), mock(Batch::class.java))).`when`(screen).stage

        val table = ConstructionInfoTable(screen)
        table.update(building)
        return "Show [${otherCity.name}]".tr() to buttonTexts(table)
    }

    @Test
    fun showsTheCityMissingARequiredBuildingInEnglish() {
        val (expected, buttons) = showButtons("English")
        assertTrue("$expected not in $buttons", expected in buttons)
    }

    @Test
    fun showsTheCityMissingARequiredBuildingInAnotherLanguage() {
        val (expected, buttons) = showButtons("German")
        assertTrue("$expected not in $buttons", expected in buttons)
    }

    @Test
    fun noShowButtonWhenEveryCityHasTheRequiredBuilding() {
        for (language in listOf("English", "German")) {
            val (unexpected, buttons) = showButtons(language, libraryInEveryCity = true)
            assertFalse("$unexpected in $buttons ($language)", buttons.any { it == unexpected || it == "Show cities missing requirements".tr() })
        }
    }

    @Test
    fun longUnitDescriptionIsCappedAndScrollable() {
        // Regression test for #16375: a Great Prophet description in a language
        // needing more space than English must not make this bottom-anchored
        // table taller than the stage.
        val game = TestGame()
        Fonts.fontImplementation = FontDesktop()
        ImageGetter.setNewRuleset(game.ruleset)
        UncivGame.Current.settings.language = "Russian"
        UncivGame.Current.translations.tryReadTranslationForCurrentLanguage()

        game.makeHexagonalMap(5)
        val civ = game.addCiv(isPlayer = true)
        val capital = game.addCity(civ, game.getTile(0, 0))

        val unit = game.ruleset.units.getValue("Great Prophet")
        val cityView = GameView(game.gameInfo, civ).getCityView(capital)
        val screen = mock(CityScreen::class.java)
        doReturn(cityView).`when`(screen).cityView
        doReturn(UncivStage(StretchViewport(1000f, 700f), mock(Batch::class.java))).`when`(screen).stage

        val table = ConstructionInfoTable(screen)
        table.update(unit)

        fun scrollPanes(actor: Actor): List<ScrollPane> = when (actor) {
            is ScrollPane -> listOf(actor)
            is Group -> actor.children.flatMap { scrollPanes(it) }
            else -> emptyList()
        }
        val panes = scrollPanes(table)
        assertTrue("description should be in a ScrollPane", panes.isNotEmpty())
        assertTrue(
            "description height ${panes.first().height} exceeds cap",
            panes.first().height <= 700f * 0.65f + 1f
        )
        assertTrue("table height ${table.height} exceeds stage height", table.height <= 700f)
    }

    @Test
    fun noShowButtonForARequirementThatIsNotABuildingInAllCities() {
        // The Stable is rejected for a missing nearby resource, a reason that carries no list of cities
        for (language in listOf("English", "German")) {
            val (unexpected, buttons) = showButtons(language, buildingName = "Stable")
            assertFalse("$unexpected in $buttons ($language)", buttons.any { it == unexpected || it == "Show cities missing requirements".tr() })
        }
    }
}
