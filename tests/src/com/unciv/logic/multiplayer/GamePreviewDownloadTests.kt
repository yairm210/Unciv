package com.unciv.logic.multiplayer

import com.badlogic.gdx.Application
import com.badlogic.gdx.Gdx
import com.badlogic.gdx.files.FileHandle
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import com.unciv.UncivGame
import com.unciv.logic.GameInfoPreview
import com.unciv.logic.files.UncivFiles
import com.unciv.logic.multiplayer.storage.MultiplayerServer
import com.unciv.testing.BaseTestRunner
import com.unciv.testing.TestGame
import io.ktor.http.fromHttpToGmtDate
import io.ktor.http.toHttpDate
import io.ktor.util.date.GMTDate
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import java.net.InetAddress
import java.net.InetSocketAddress

@RunWith(BaseTestRunner::class)
class GamePreviewDownloadTests {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private val testGame = TestGame()
    private val httpServer = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
    private val serverUrl = "http://127.0.0.1:${httpServer.address.port}"
    private val server = MultiplayerServer(serverUrl, emptyMap())

    private var previousApp: Application? = null
    private lateinit var serverPreview: GameInfoPreview
    private var serverLastModified: GMTDate? = null
    private val responseCodes = mutableListOf<Int>()

    @Before
    fun setUp() {
        // Updates send their events in postRunnable - run that immediately
        previousApp = Gdx.app
        val app = mock(Application::class.java)
        `when`(app.postRunnable(any())).thenAnswer { (it.arguments[0] as Runnable).run() }
        Gdx.app = app

        UncivGame.Current.files = UncivFiles(Gdx.files)
        testGame.gameInfo.currentPlayerCiv = testGame.addCiv()
        testGame.gameInfo.currentPlayer = testGame.gameInfo.currentPlayerCiv.civID
        testGame.gameInfo.gameParameters.multiplayerServerUrl = serverUrl
        setServerPreview(turns = 1, secondsAgo = 60)
        httpServer.createContext("/files/", ::handle)
        httpServer.start()
    }

    @After
    fun tearDown() {
        httpServer.stop(0)
        Gdx.app = previousApp
    }

    private fun setServerPreview(turns: Int, secondsAgo: Int) {
        testGame.gameInfo.turns = turns
        serverPreview = testGame.gameInfo.asPreview()
        serverLastModified = GMTDate(System.currentTimeMillis() - secondsAgo * 1000L)
    }

    private fun handle(exchange: HttpExchange) = exchange.use {
        val lastModified = serverLastModified?.toHttpDate()
        if (lastModified != null) it.responseHeaders.add("Last-Modified", lastModified)

        val modifiedSince = it.requestHeaders.getFirst("If-Modified-Since")
        val isUnchanged = lastModified != null && modifiedSince != null
            && lastModified.fromHttpToGmtDate() <= modifiedSince.fromHttpToGmtDate()
        responseCodes += if (isUnchanged) 304 else 200
        if (isUnchanged) {
            it.sendResponseHeaders(304, -1)
        } else {
            val body = UncivFiles.gameInfoToString(serverPreview).toByteArray()
            it.sendResponseHeaders(200, body.size.toLong())
            it.responseBody.write(body)
        }
    }

    private fun download(lastModified: Long = 0) = runBlocking {
        server.tryDownloadGamePreviewIfModified(serverPreview.gameId, lastModified)
    }

    @Test
    fun `preview is only downloaded again after it changed`() {
        val first = download()!!
        assertEquals(1, first.preview.turns)
        assertNull(download(first.lastModified))

        setServerPreview(turns = 2, secondsAgo = 30)
        assertEquals(2, download(first.lastModified)!!.preview.turns)
        assertEquals(listOf(200, 304, 200), responseCodes)
    }

    @Test
    fun `preview is always downloaded when the server sends no Last-Modified`() {
        serverLastModified = null
        val first = download()!!
        assertEquals(0, first.lastModified)
        assertNotNull(download(first.lastModified))
    }

    @Test
    fun `second change within the same second is not missed`() {
        setServerPreview(turns = 1, secondsAgo = -1) // Ensures the response's Date isn't already in the next second
        val first = download()!!
        serverPreview.turns = 2
        assertEquals(2, download(first.lastModified)!!.preview.turns)
    }

    @Test
    fun `game update keeps the preview when the server reports no change`() = runBlocking {
        val localGame = MultiplayerGamePreview(FileHandle(tempFolder.newFile()), serverPreview)
        setServerPreview(turns = 2, secondsAgo = 60)

        localGame.requestUpdate(forceUpdate = true)
        assertEquals(2, localGame.preview!!.turns)
        localGame.requestUpdate(forceUpdate = true)
        assertEquals(2, localGame.preview!!.turns)
        assertNull(localGame.error)

        setServerPreview(turns = 3, secondsAgo = 30)
        localGame.requestUpdate(forceUpdate = true)
        assertEquals(3, localGame.preview!!.turns)
        assertEquals(listOf(200, 304, 200), responseCodes)
    }
}
