package com.unciv.logic.multiplayer.chat

import com.badlogic.gdx.Application
import com.badlogic.gdx.Gdx
import com.unciv.testing.BaseTestRunner
import com.unciv.testing.TestGame
import com.unciv.ui.screens.worldscreen.chat.ChatPopup
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import java.util.UUID

@RunWith(BaseTestRunner::class)
class ChatStoreTest {
    private val openGameId = UUID.randomUUID()
    private val otherGameId = UUID.randomUUID()

    private var previousApp: Application? = null
    private lateinit var popup: ChatPopup

    @Before
    fun setUp() {
        TestGame() // initializes UncivGame.Current

        // ChatStore does its work in postRunnable - run that immediately
        previousApp = Gdx.app
        val app = mock(Application::class.java)
        `when`(app.postRunnable(any())).thenAnswer { (it.arguments[0] as Runnable).run() }
        Gdx.app = app

        ChatStore.clear()
        val openChat = ChatStore.getChatByGameId(openGameId)
        popup = mock(ChatPopup::class.java)
        `when`(popup.chat).thenReturn(openChat)
        ChatStore.chatPopup = popup
    }

    @After
    fun tearDown() {
        ChatStore.chatPopup = null
        ChatStore.clear()
        Gdx.app = previousApp
    }

    private fun receive(gameId: UUID) =
        ChatStore.relayChatMessage(Response.Chat("Rome", "Salve", gameId.toString()))

    private fun messagesOf(gameId: UUID) = buildList {
        ChatStore.getChatByGameId(gameId).forEachMessage { civName, message -> add(civName to message) }
    }

    @Test
    fun `message for another game should not go into the chat that is open`() {
        receive(otherGameId)

        assertEquals(listOf(Chat.INITIAL_MESSAGE), messagesOf(openGameId))
        assertEquals(listOf(Chat.INITIAL_MESSAGE, "Rome" to "Salve"), messagesOf(otherGameId))
        assertEquals(0, ChatStore.getChatByGameId(openGameId).unreadCount)
        assertEquals(1, ChatStore.getChatByGameId(otherGameId).unreadCount)
        verify(popup, never()).addMessage("Rome", "Salve")
    }

    @Test
    fun `message for the open chat should be stored and shown without counting as unread`() {
        receive(openGameId)

        assertEquals(listOf(Chat.INITIAL_MESSAGE, "Rome" to "Salve"), messagesOf(openGameId))
        assertEquals(0, ChatStore.getChatByGameId(openGameId).unreadCount)
        verify(popup).addMessage("Rome", "Salve")
    }
}
