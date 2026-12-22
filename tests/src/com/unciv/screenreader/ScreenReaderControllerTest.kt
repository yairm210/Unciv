package com.unciv.screenreader

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.Input.Keys
import com.badlogic.gdx.InputProcessor
import com.badlogic.gdx.backends.headless.HeadlessApplication
import com.badlogic.gdx.graphics.g2d.Batch
import com.badlogic.gdx.scenes.scene2d.ui.Table
import com.badlogic.gdx.utils.viewport.StretchViewport
import com.unciv.UncivGame
import com.unciv.dev.FontDesktop
import com.unciv.models.UncivSound
import com.unciv.testing.GdxTestRunner
import com.unciv.testing.TestGame
import com.unciv.ui.components.extensions.toTextButton
import com.unciv.ui.components.fonts.FontRulesetIcons
import com.unciv.ui.components.fonts.Fonts
import com.unciv.ui.components.input.onClick
import com.unciv.ui.components.input.semantics
import com.unciv.ui.images.ImageGetter
import com.unciv.ui.popups.Popup
import com.unciv.ui.screens.basescreen.BaseScreen
import com.unciv.ui.screens.basescreen.UncivStage
import com.unciv.utils.PlatformScreenReader
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`

@RunWith(GdxTestRunner::class)
class ScreenReaderControllerTest {
    /** Stands in for a real screen reader, like another platform's implementation would */
    private class FakeScreenReader : PlatformScreenReader {
        @Volatile var isRunning = false
        val spoken = ArrayList<String>()
        override fun isScreenReaderRunning() = isRunning
        override fun announce(text: String, interrupt: Boolean) { spoken += text }
        fun takeSpoken() = spoken.toList().also { spoken.clear() }
    }

    private class ScreenReaderGame(override val screenReader: PlatformScreenReader) : UncivGame()

    private val screenReader = FakeScreenReader()
    private lateinit var screen: BaseScreen
    private lateinit var stage: UncivStage
    private lateinit var input: InputProcessor
    private var closePresses = 0

    @Before
    fun setUp() {
        val game = TestGame()
        Fonts.fontImplementation = FontDesktop()
        ImageGetter.setNewRuleset(game.ruleset)
        val settings = UncivGame.Current.settings
        UncivGame.Current = ScreenReaderGame(screenReader)
        UncivGame.Current.settings = settings

        stage = UncivStage(StretchViewport(1000f, 700f), mock(Batch::class.java))
        screen = mock(BaseScreen::class.java)
        `when`(screen.stage).thenReturn(stage)
        stage.root.semantics("Main menu")
        stage.addActor(Table().apply {
            add("Resume".toTextButton())
            add("Close".toTextButton().onClick(UncivSound.Silent) { closePresses++ })
        })
        input = ScreenReaderController.onScreenChanged(screen)
    }

    @After
    fun tearDown() {
        setScreenReader(false)
        stage.dispose()
        FontRulesetIcons.rulesetObjectNameToChar.clear() // other tests expect translations without icons
        FontRulesetIcons.charToRulesetImageActor.clear()
    }

    /** Starts or stops the screen reader, and renders until the game noticed */
    private fun setScreenReader(running: Boolean) {
        screenReader.isRunning = running
        val timeout = System.currentTimeMillis() + 10_000
        while (ScreenReader.enabled != running && System.currentTimeMillis() < timeout) {
            ScreenReaderController.onRender(screen)
            Thread.sleep(20)
            (Gdx.app as HeadlessApplication).executeRunnables()
        }
        assertEquals("The game should notice the screen reader", running, ScreenReader.enabled)
    }

    private fun press(key: Int): List<String> {
        input.keyDown(key)
        input.keyUp(key)
        return screenReader.takeSpoken()
    }

    @Test
    fun nothingHappensWithoutAScreenReader() {
        ScreenReaderController.onRender(screen)
        assertFalse(ScreenReader.enabled)
        assertFalse("Tab must not be taken away from the game", input.keyDown(Keys.TAB))
        assertEquals(emptyList<String>(), screenReader.spoken)
    }

    @Test
    fun keyboardReachesAndPressesEveryControl() {
        setScreenReader(true)
        assertTrue("The welcome names the screen", screenReader.takeSpoken().single().endsWith("Main menu"))
        assertEquals(listOf("Resume, button"), press(Keys.TAB))
        assertEquals(listOf("Close, button"), press(Keys.TAB))
        press(Keys.ENTER)
        assertEquals(1, closePresses)
        assertEquals("Going past the end starts over", listOf("Top. Resume, button"), press(Keys.TAB))
    }

    @Test
    fun popupsAreAnnouncedAndTakeTheFocus() {
        setScreenReader(true)
        screenReader.takeSpoken()

        val popup = Popup(stage).apply {
            addGoodSizedLabel("Do you want to exit the game?")
            add("Exit".toTextButton())
        }
        popup.open()
        ScreenReaderController.onRender(screen)
        assertEquals(listOf("Do you want to exit the game? Exit"), screenReader.takeSpoken())
        assertEquals("Only the popup is reachable", listOf("Exit, button"), press(Keys.TAB))

        popup.close()
        ScreenReaderController.onRender(screen)
        assertEquals(listOf("Back to Main menu"), screenReader.takeSpoken())
    }

    @Test
    fun focusSurvivesAScreenRebuildingItsWidgets() {
        setScreenReader(true)
        screenReader.takeSpoken()
        press(Keys.TAB)
        press(Keys.TAB)
        stage.clear()
        stage.addActor(Table().apply {
            for (text in listOf("Resume", "Close", "Exit")) add(text.toTextButton())
        })
        assertEquals("Continues after Close", listOf("Exit, button"), press(Keys.TAB))
    }

    @Test
    fun pressingAButtonThatRebuildsTheScreenSaysWhatItChanged() {
        setScreenReader(true)
        screenReader.takeSpoken()
        val playerTypes = arrayOf("Human", "AI", "AI")
        fun build() {
            stage.clear()
            stage.addActor(Table().apply {
                for ((index, type) in playerTypes.withIndex())
                    add(type.toTextButton().onClick(UncivSound.Silent) {
                        playerTypes[index] = if (type == "AI") "Human" else "AI"
                        build()
                    })
            })
        }
        build()
        press(Keys.TAB)
        assertEquals(listOf("AI, button"), press(Keys.TAB))
        assertEquals(listOf("Human, button"), press(Keys.ENTER))
        assertEquals("Only the focused one changed", listOf("Human", "Human", "AI"), playerTypes.toList())
        assertEquals("The focus stayed there", listOf("AI, button"), press(Keys.ENTER))
    }

    @Test
    fun enterNeverPressesSomethingThePlayerHasNotHeard() {
        setScreenReader(true)
        screenReader.takeSpoken()
        press(Keys.TAB)
        var isDeleted = false
        stage.clear()
        stage.addActor(Table().apply {
            add("Delete save".toTextButton().onClick(UncivSound.Silent) { isDeleted = true })
            add("Close".toTextButton())
        })
        assertEquals(listOf("Delete save, button"), press(Keys.ENTER))
        assertFalse(isDeleted)
        press(Keys.ENTER)
        assertTrue(isDeleted)
    }

    @Test
    fun selectingSaysSo() {
        setScreenReader(true)
        screenReader.takeSpoken()
        var isSelected = false
        stage.clear()
        stage.addActor("Sound".toTextButton().onClick(UncivSound.Silent) { isSelected = true }.semantics(selected = { isSelected }))
        assertEquals(listOf("Sound, button"), press(Keys.TAB))
        assertEquals(listOf("selected"), press(Keys.ENTER))
        assertEquals(listOf("Top. Sound, button, selected"), press(Keys.TAB))
    }
}
