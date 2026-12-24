package com.unciv.screenreader

import com.badlogic.gdx.graphics.g2d.Batch
import com.badlogic.gdx.scenes.scene2d.Actor
import com.badlogic.gdx.scenes.scene2d.Group
import com.badlogic.gdx.scenes.scene2d.Stage
import com.badlogic.gdx.scenes.scene2d.ui.SelectBox
import com.badlogic.gdx.scenes.scene2d.ui.Table
import com.badlogic.gdx.scenes.scene2d.ui.TextField
import com.badlogic.gdx.utils.viewport.StretchViewport
import com.unciv.dev.FontDesktop
import com.unciv.models.UncivSound
import com.unciv.testing.GdxTestRunner
import com.unciv.testing.TestGame
import com.unciv.ui.components.extensions.toCheckBox
import com.unciv.ui.components.extensions.toLabel
import com.unciv.ui.components.extensions.toTextButton
import com.unciv.ui.components.fonts.FontRulesetIcons
import com.unciv.ui.components.fonts.Fonts
import com.unciv.ui.components.input.KeyboardBinding
import com.unciv.ui.components.input.onActivation
import com.unciv.ui.components.input.onClick
import com.unciv.ui.components.input.semantics
import com.unciv.ui.components.widgets.AutoScrollPane
import com.unciv.ui.images.ImageGetter
import com.unciv.ui.screens.basescreen.BaseScreen
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock

@RunWith(GdxTestRunner::class)
class ScreenReaderUiTest {
    private lateinit var stage: Stage

    @Before
    fun setUp() {
        val game = TestGame()
        Fonts.fontImplementation = FontDesktop()
        ImageGetter.setNewRuleset(game.ruleset)
        stage = Stage(StretchViewport(1000f, 700f), mock(Batch::class.java))
    }

    @After
    fun tearDown() {
        stage.dispose()
        FontRulesetIcons.rulesetObjectNameToChar.clear() // other tests expect translations without icons
        FontRulesetIcons.charToRulesetImageActor.clear()
    }

    /** Clicks only reach actors that are on a stage */
    private fun table(vararg actors: Actor) = Table().apply {
        for (actor in actors) add(actor)
        this@ScreenReaderUiTest.stage.addActor(this)
    }
    private fun spoken(actor: Actor) = SpokenText.clean(ScreenReaderUi.describe(actor).spokenText)
    private fun spokenControls(root: Group) = ScreenReaderUi.focusableActors(root).map(::spoken)

    @Test
    fun textIsTheLabelByDefault() {
        assertEquals("Close, button", spoken("Close".toTextButton()))
    }

    @Test
    fun semanticsLabelReplacesTheText() {
        assertEquals("Next unit, button", spoken(">".toTextButton().semantics("Next unit")))
    }

    @Test
    fun keyBindingNamesAnActorWithoutText() {
        val picture = Table().apply { onActivation(binding = KeyboardBinding.Undo) {} }
        assertEquals("Undo, button", spoken(picture))
    }

    @Test
    fun keyBindingDoesNotReplaceVisibleText() {
        val button = "Greetings".toTextButton()
        button.onActivation(binding = KeyboardBinding.Undo) {}
        assertEquals("Greetings, button", spoken(button))
    }

    @Test
    fun disabledButtonsSaySoAndDoNothing() {
        var pressed = false
        val button = "Close".toTextButton().apply {
            onClick { pressed = true }
            isDisabled = true
        }
        assertEquals("Close, button, unavailable", spoken(button))
        assertEquals("unavailable", ScreenReaderUi.press(button))
        assertTrue(!pressed)
    }

    @Test
    fun pressingAButtonClicksIt() {
        var presses = 0
        val button = "Close".toTextButton().onClick(UncivSound.Silent) { presses++ }
        assertNull(ScreenReaderUi.press(button))
        assertEquals(1, presses)
    }

    @Test
    fun checkBoxStateIsSpoken() {
        var reported = false
        val checkBox = "World Wrap".toCheckBox(false) { reported = it }
        table(checkBox).pack()
        assertEquals("World Wrap, checkbox, not checked", spoken(checkBox))
        assertEquals("checked", ScreenReaderUi.press(checkBox))
        assertTrue(checkBox.isChecked && reported)
    }

    @Test
    fun toggleThatIsNoCheckBox() {
        var isOn = false
        val toggle = Table().onClick(UncivSound.Silent) { isOn = !isOn }.semantics("Show tile yields", checked = { isOn })
        assertEquals("Show tile yields, checkbox, not checked", spoken(toggle))
        assertEquals("checked", ScreenReaderUi.press(toggle))
    }

    @Test
    fun dropdownCyclesBothWays() {
        val selectBox = SelectBox<String>(BaseScreen.skin).apply { setItems("Prince", "King", "Emperor") }
        selectBox.semantics("{Difficulty}:")
        assertEquals("Difficulty, dropdown, Prince", spoken(selectBox))
        assertEquals("King", ScreenReaderUi.press(selectBox))
        assertEquals("Prince", ScreenReaderUi.press(selectBox, backwards = true))
        assertEquals("Emperor", ScreenReaderUi.press(selectBox, backwards = true))
    }

    @Test
    fun passwordsAreNeverSpoken() {
        val textField = TextField("hunter2", BaseScreen.skin).apply { isPasswordMode = true }.semantics("Password")
        assertEquals("Password, text box, blank", spoken(textField))
        assertEquals("Password", ScreenReaderUi.textInside(table(textField)))
    }

    @Test
    fun hiddenAndExcludedControlsAreSkipped() {
        val hidden = "Hidden".toTextButton().apply { isVisible = false }
        val excluded = "Excluded".toTextButton().semantics(focusable = false)
        assertEquals(listOf("Close, button"), spokenControls(table(hidden, excluded, "Close".toTextButton())))
    }

    @Test
    fun hiddenSemanticsLeaveOutEverythingInside() {
        val decoration = table("3".toLabel(), "Close".toTextButton()).semantics(hidden = true)
        val root = table(decoration, "Exit".toTextButton())
        assertEquals(listOf("Exit, button"), spokenControls(root))
        assertEquals("Exit", ScreenReaderUi.textInside(root))
    }

    @Test
    fun plainTextIsNotAControl() {
        assertEquals(emptyList<String>(), spokenControls(table("Hello".toLabel())))
    }

    @Test
    fun clickableRowIsListedBeforeItsButton() {
        val row = table("Rome".toLabel(), "Raze".toTextButton()).onClick {}
        assertEquals(listOf("Rome, Raze, button", "Raze, button"), spokenControls(table(row)))
    }

    @Test
    fun scrollPaneAroundTextAndAButtonIsNoControl() {
        val scrollPane = AutoScrollPane(table("Do you want to exit the game?".toLabel(), "Exit".toTextButton()))
        assertEquals(listOf("Exit, button"), spokenControls(table(scrollPane)))
    }

    @Test
    fun captionIsTheFallbackForAnUnnamedDropdown() {
        val selectBox = SelectBox<String>(BaseScreen.skin).apply { setItems("Quick") }
        table("Game Speed:".toLabel(), selectBox)
        assertEquals("Game Speed, dropdown, Quick", spoken(selectBox))
    }
}
