package com.unciv.logic.files

import com.badlogic.gdx.Files
import com.badlogic.gdx.Gdx
import com.badlogic.gdx.files.FileHandle
import com.badlogic.gdx.scenes.scene2d.ui.TextField
import com.badlogic.gdx.utils.GdxRuntimeException
import com.badlogic.gdx.utils.JsonReader
import com.badlogic.gdx.utils.SerializationException
import com.unciv.UncivGame
import com.unciv.json.fromJsonFile
import com.unciv.json.json
import com.unciv.logic.BackwardCompatibility.migrateCivID
import com.unciv.logic.GameInfo
import com.unciv.logic.GameInfoPreview
import com.unciv.logic.UncivShowableException
import com.unciv.models.metadata.GameSettings
import com.unciv.models.metadata.doMigrations
import com.unciv.models.metadata.isMigrationNecessary
import com.unciv.models.ruleset.RulesetCache
import com.unciv.ui.screens.modmanager.ModUIData
import com.unciv.logic.CompatibilityVersion
import com.unciv.utils.Concurrency
import com.unciv.utils.Dispatcher
import com.unciv.logic.GameInfoSerializationVersion
import com.unciv.logic.HasGameInfoSerializationVersion
import com.unciv.logic.files.UncivFiles.Companion.createTempName
import com.unciv.utils.Log
import com.unciv.utils.PlatformSpecific
import com.unciv.utils.debug
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.InputStream
import java.io.Writer
import kotlin.random.Random

const val SAVE_FILES_FOLDER = "SaveFiles"
private const val MULTIPLAYER_FILES_FOLDER = "MultiplayerGames"
private const val AUTOSAVE_FILE_NAME = "Autosave"
private const val TEMP_FILE_EXTENSION = "tmp"
const val SETTINGS_FILE_NAME = "GameSettings.json"
private const val MOD_LIST_CACHE_FILE_NAME = "ModListCache.json"
private const val MOD_LIST_CACHE_FILE_BASE = "ModListCache"
private const val MOD_LIST_CACHE_FILE_EXT = "json"
private const val EXCLUDED_MOD_AUTHORS_FILE_NAME = "ExcludedModAuthors.txt"

class UncivFiles(
    /**
     * This is necessary because the Android turn check background worker does not hold any reference to the actual [com.badlogic.gdx.Application],
     * which is normally responsible for keeping the [Gdx] static variables from being garbage collected.
     */
    private val files: Files,

    /** If not null, this is the path to the directory in which to store the local files - mods, saves, maps, etc */
    val customDataDirectory: String? = null
) {
    init {
        debug("Creating UncivFiles, localStoragePath: %s, externalStoragePath: %s",
            files.localStoragePath, files.externalStoragePath)
    }

    val autosaves = Autosaves(this)

    //region Helpers

    fun getLocalFile(fileName: String): FileHandle {
        return if (customDataDirectory == null) files.local(fileName)
        else files.absolute(customDataDirectory).child(fileName)
    }

    fun getModsFolder() = getLocalFile("mods")
    fun getModFolder(modName: String): FileHandle = getModsFolder().child(modName)

    /** The folder that holds data that the game changes while running - all the mods, maps, save files, etc */
    fun getDataFolder() = getLocalFile("")

    fun getSave(gameName: String): FileHandle {
        return getSave(SAVE_FILES_FOLDER, gameName)
    }
    fun getMultiplayerSave(gameName: String): FileHandle {
        return getSave(MULTIPLAYER_FILES_FOLDER, gameName)
    }

    private fun getSave(saveFolder: String, gameName: String): FileHandle {
        debug("Getting save %s from folder %s, preferExternal: %s",
            gameName, saveFolder, preferExternalStorage, files.externalStoragePath)
        val location = "${saveFolder}/$gameName"
        val localFile = getLocalFile(location)
        val externalFile = if (files.isExternalStorageAvailable) files.external(location) else null

        val toReturn = if (externalFile != null && (
                externalFile.exists() && !localFile.exists() || // external file is only valid choice
                preferExternalStorage && (externalFile.exists() || !localFile.exists()) // unless local file is only valid choice, choose external
                ) ) {
            if (externalFile.isDirectory) externalFile.deleteDirectory() // fix for #13113
            externalFile
        } else {
            localFile
        }

        toReturn.parent().mkdirs()
        debug("Save found: %s", toReturn.path())
        return toReturn
    }

    /**
     * @throws GdxRuntimeException if the [path] represents a directory
     */
    fun fileWriter(path: String, append: Boolean = false): Writer {
        val file = pathToFileHandle(path)
        return file.writer(append, Charsets.UTF_8.name())
    }

    fun pathToFileHandle(path: String): FileHandle {
        return if (preferExternalStorage && files.isExternalStorageAvailable) files.external(path)
        else getLocalFile(path)
    }


    fun getMultiplayerSaves(): Sequence<FileHandle> {
        return getSaves(MULTIPLAYER_FILES_FOLDER)
    }

    fun getSaves(autoSaves: Boolean = true): Sequence<FileHandle> {
        val saves = getSaves(SAVE_FILES_FOLDER)
        if (autoSaves) return saves
        return saves.filter { !it.name().startsWith(AUTOSAVE_FILE_NAME) }
    }

    private fun getSaves(saveFolder: String): Sequence<FileHandle> {
        debug("Getting saves from folder %s, externalStoragePath: %s", saveFolder, files.externalStoragePath)
        // This construct instead of asSequence causes the actual list() to happen when the
        // first element is pulled, not right now before a Sequence is wrapped around the result.
        // Note that any performance gains are moot when logging is on: See the the `debug` below.
        val localFiles = Sequence { getLocalFile(saveFolder).list().iterator() }

        val externalFiles = when {
            !files.isExternalStorageAvailable || !PlatformSpecific.current.hasJavaFileAccess -> emptySequence()
            getDataFolder().file().absolutePath == files.external("").file().absolutePath -> emptySequence()
            else -> Sequence { files.external(saveFolder).list().iterator() }
        }

        debug("Local files: %s, external files: %s",
            { localFiles.joinToString(prefix = "[", postfix = "]", transform = { it.path() }) },
            { externalFiles.joinToString(prefix = "[", postfix = "]", transform = { it.path() }) })
        // Skip leftovers of interrupted atomic writes, they may be truncated
        return (localFiles + externalFiles).filter { it.extension() != TEMP_FILE_EXTENSION }
    }

    /**
     * @return `true` if successful.
     * @throws SecurityException when delete access was denied
     */
    fun deleteSave(gameName: String): Boolean {
        return deleteSave(getSave(gameName))
    }

    /**
     * Only use this with a [FileHandle] obtained by one of the methods of this class!
     *
     * @return `true` if successful.
     * @throws SecurityException when delete access was denied
     */
    fun deleteSave(file: FileHandle): Boolean {
        debug("Deleting save %s", file.path())
        return file.delete()
    }

    //endregion

    //region Saving

    private fun rethrowIfNotNull(ex: Exception?) {
        if (ex != null) throw ex
    }

    fun saveGame(game: GameInfo, gameName: String, saveCompletionCallback: (Exception?) -> Unit = ::rethrowIfNotNull): FileHandle {
        val file = getSave(gameName)
        saveGame(game, file, saveCompletionCallback)
        return file
    }

    /**
     * Only use this with a [FileHandle] obtained by one of the methods of this class!
     */
    fun saveGame(game: GameInfo, file: FileHandle, saveCompletionCallback: (Exception?) -> Unit = ::rethrowIfNotNull) {
        try {
            debug("Saving GameInfo %s to %s", game.gameId, file.path())
            game.version = CompatibilityVersion.CURRENT_COMPATIBILITY_VERSION
            FileConversions.writeJson(file, game, saveZipped)
            saveCompletionCallback(null)
        } catch (ex: Exception) {
            saveCompletionCallback(ex)
        }
    }

    /**
     * Overload of function saveGame to save a GameInfoPreview in the MultiplayerGames folder
     */
    fun saveMultiplayerGamePreview(game: GameInfoPreview, gameName: String, saveCompletionCallback: (Exception?) -> Unit = ::rethrowIfNotNull): FileHandle {
        val file = getMultiplayerSave(gameName)
        saveMultiplayerGamePreview(game, file, saveCompletionCallback)
        return file
    }

    /**
     * Only use this with a [FileHandle] obtained by one of the methods of this class!
     */
    fun saveMultiplayerGamePreview(game: GameInfoPreview, file: FileHandle, saveCompletionCallback: (Exception?) -> Unit = ::rethrowIfNotNull) {
        try {
            debug("Saving GameInfoPreview %s to %s", game.gameId, file.path())
            json().toJson(game, file)
            saveCompletionCallback(null)
        } catch (ex: Exception) {
            saveCompletionCallback(ex)
        }
    }

    /**
     * [gameName] is a suggested name for the file. If the file has already been saved to or loaded from a custom location,
     * this previous custom location will be used.
     *
     * Calls the [onSaved] on the main thread on success.
     * Calls the [onError] on the main thread with an [Exception] on error.
     */
    fun saveGameToCustomLocation(
        game: GameInfo,
        gameName: String,
        onSaved: () -> Unit,
        onError: (Exception) -> Unit
    ) {
        val saveLocation = game.customSaveLocation ?: UncivGame.Current.files.getLocalFile(gameName).path()

        try {
            val data = gameInfoToString(game)
            debug("Initiating UI to save GameInfo %s to custom location %s", game.gameId, saveLocation)
            saverLoader.saveGame(data, saveZipped, saveLocation,
                { location ->
                    game.customSaveLocation = location
                    Concurrency.runOnGLThread { onSaved() }
                },
                {
                    Concurrency.runOnGLThread { onError(it) }
                }
            )

        } catch (ex: Exception) {
            Concurrency.runOnGLThread { onError(ex) }
        }
    }

    //endregion
    //region Loading

    fun loadGameByName(gameName: String) =
            loadGameFromFile(getSave(gameName))

    fun loadGameFromFile(gameFile: FileHandle): GameInfo {
        if (gameFile.length() == 0L) throw emptyFile(gameFile)

        val gameInfo = try {
            FileConversions.readJson(gameFile, GameInfo::class.java)
        } catch (outOfMemory: OutOfMemoryError) {
            throw UncivShowableException("Not enough memory on phone to load game!", outOfMemory)
        } catch (ex: Exception) {
            Log.error("Exception while deserializing GameInfo JSON", ex)
            val onlyVersion = FileConversions.readJson(gameFile, GameInfoSerializationVersion::class.java)!!
            throw IncompatibleGameInfoVersionException(onlyVersion.version, ex)
        } ?: throw UncivShowableException("The file data seems to be corrupted.")

        if (gameInfo.version > CompatibilityVersion.CURRENT_COMPATIBILITY_VERSION) {
            // this means there wasn't an immediate error while serializing, but this version will cause other errors later down the line
            throw IncompatibleGameInfoVersionException(gameInfo.version)
        }
        gameInfo.setTransients()
        return gameInfo
    }

    fun loadGamePreviewFromFile(gameFile: FileHandle): GameInfoPreview {
        val preview = FileConversions.readJson(gameFile, GameInfoPreview::class.java)
            ?: throw emptyFile(gameFile)
        preview.migrateCivID()
        return preview
    }

    /**
     * GDX JSON deserialization does not throw when the file is empty, it just returns `null`.
     *
     * Since we work with non-nullable types, we convert this to an actual exception here to have a nice exception message instead of a NPE.
     */
    private fun emptyFile(gameFile: FileHandle): SerializationException {
        return SerializationException("The file for the game ${gameFile.name()} is empty")
    }

    /**
     * Calls the [onLoaded] on the main thread with the [GameInfo] on success.
     * Calls the [onError] on the main thread with the [Exception] on error
     * The exception may be [IncompatibleGameInfoVersionException] if the [GameInfo] was created by a version of this game that is incompatible with the current one.
     */
    fun loadGameFromCustomLocation(
        onLoaded: (GameInfo) -> Unit,
        onError: (Exception) -> Unit
    ) {
        saverLoader.loadGame(
            { data, location ->
                try {
                    val game = gameInfoFromString(data)
                    game.customSaveLocation = location
                    Concurrency.runOnGLThread { onLoaded(game) }
                } catch (ex: Exception) {
                    Concurrency.runOnGLThread { onError(ex) }
                }
            },
            {
                Concurrency.runOnGLThread { onError(it) }
            }
        )
    }


    //endregion

    //region Settings

    private fun getGeneralSettingsFile(): FileHandle {
        return if (UncivGame.Current.isConsoleMode) FileHandle(SETTINGS_FILE_NAME)
        else getLocalFile(SETTINGS_FILE_NAME)
    }

    fun getGeneralSettings(): GameSettings {
        val settingsFile = getGeneralSettingsFile()
        var settings: GameSettings? = null
        if (settingsFile.exists()) {
            try {
                settings = json().fromJson(GameSettings::class.java, settingsFile)
                if (settings.isMigrationNecessary()) {
                    settings.doMigrations(JsonReader().parse(settingsFile))
                }
            } catch (ex: Exception) {
                // I'm not sure of the circumstances,
                // but some people were getting null settings, even though the file existed??? Very odd.
                // ...Json broken or otherwise unreadable is the only possible reason.
                Log.error("Error reading settings file", ex)
            }
        }

        return settings ?: GameSettings().apply { isFreshlyCreated = true }
    }

    fun setGeneralSettings(gameSettings: GameSettings) {
        getGeneralSettingsFile().writeString(json().toJson(gameSettings), false, Charsets.UTF_8.name())
    }

    //endregion

    //region Scenarios
    private val scenarioFolder = "scenarios"
    fun getScenarioFiles() = sequence {
        for (mod in RulesetCache.values) {
            val modFolder = mod.folderLocation ?: continue
            val scenarioFolder = modFolder.child(scenarioFolder)
            if (scenarioFolder.exists())
                for (file in scenarioFolder.list())
                    yield(Pair(file, mod))
        }
    }
    //endregion

    //region Mod caching
    fun saveModCache(modDataList: Array<ModUIData>) {
        // Gdx will bork the element type for a List, needlessly increasing size.
        // Using Array is easier than using the toJson with an element type.
        val file = getLocalFile(MOD_LIST_CACHE_FILE_NAME)
        val tempFile = file.sibling(createTempName(MOD_LIST_CACHE_FILE_BASE, MOD_LIST_CACHE_FILE_EXT))
        try {
            json().toJson(modDataList, tempFile)
            tempFile.renameOrMove(file)
        } catch (ex: Exception) { // Not a huge deal if this fails
            Log.error("Error saving mod cache", ex)
        } finally {
            if (tempFile.exists()) tempFile.delete()
        }
    }

    fun loadModCache(): Iterable<ModUIData> {
        val file = getLocalFile(MOD_LIST_CACHE_FILE_NAME)
        if (!file.exists()) return emptyList()
        try {
            return json().fromJsonFile(Array<ModUIData>::class.java, file).asIterable()
        } catch (ex: Exception) { // Not a huge deal if this fails
            Log.error("Error loading mod cache", ex)
            return emptyList()
        }
    }

    fun loadExcludedModAuthors(): Iterable<String> {
        val file = files.internal(EXCLUDED_MOD_AUTHORS_FILE_NAME).takeIf { it.exists() } // First look inside packaged assets
            ?: getLocalFile(EXCLUDED_MOD_AUTHORS_FILE_NAME) // Then locally for runs from source
        if (!file.exists()) return emptyList()
        try {
            return file.reader().readLines()
        } catch (ex: Exception) {
            Log.error("Error loading mod author exclusion list", ex)
            return emptyList()
        }
    }


    //endregion

    companion object {

        var saveZipped = false

        /**
         * If the GDX [com.badlogic.gdx.Files.getExternalStoragePath] should be preferred for this platform,
         * otherwise uses [com.badlogic.gdx.Files.getLocalStoragePath]
         */
        var preferExternalStorage = false

        /**
         * Platform dependent saver-loader to custom system locations
         */
        var saverLoader: PlatformSaverLoader = PlatformSaverLoader.None

        /** Specialized function to access settings before Gdx is initialized.
         *
         * @param baseDirectory Path to the directory where the file should be - if not set, the OS current directory is used (which is "/" on Android)
         */
        fun getSettingsForPlatformLaunchers(baseDirectory: String): GameSettings {
            // FileHandle is Gdx, but the class and JsonParser are not dependent on app initialization
            // In fact, at this point Gdx.app or Gdx.files are null but this still works.
            val file = FileHandle(baseDirectory).child(SETTINGS_FILE_NAME)
            if (file.exists()){
                try {
                    return json().fromJson(GameSettings::class.java, file)
                } catch (ex: Exception) {
                    Log.error("Exception while deserializing GameSettings JSON", ex)
                }
            }
            return GameSettings().apply { isFreshlyCreated = true }
        }

        /** @throws IncompatibleGameInfoVersionException if the [gameData] was created by a version of this game that is incompatible with the current one. */
        fun gameInfoFromString(gameData: String): GameInfo {
            val fixedData = gameData.trim().replace("\r", "").replace("\n", "")
            val unzippedJson = try {
                FileConversions.unzip(fixedData)
            } catch (_: Exception) {
                fixedData
            }
            val gameInfo = try {
                json().fromJson(GameInfo::class.java, unzippedJson)
            } catch (ex: Exception) {
                Log.error("Exception while deserializing GameInfo JSON", ex)
                val onlyVersion = json().fromJson(GameInfoSerializationVersion::class.java, unzippedJson)
                throw IncompatibleGameInfoVersionException(onlyVersion.version, ex)
            } ?: throw UncivShowableException("The file data seems to be corrupted.")

            if (gameInfo.version > CompatibilityVersion.CURRENT_COMPATIBILITY_VERSION) {
                // this means there wasn't an immediate error while serializing, but this version will cause other errors later down the line
                throw IncompatibleGameInfoVersionException(gameInfo.version)
            }
            gameInfo.setTransients()
            return gameInfo
        }

        /**
         * Streams the stream from [openInput] into a [GameInfo] without buffering the full text.
         * [openInput] is called again if parsing fails, to read only the version for an [IncompatibleGameInfoVersionException] -
         * a stream can't be rewound once consumed.
         * @throws IncompatibleGameInfoVersionException if the data was created by a version of this game that is incompatible with the current one.
         */
        fun gameInfoFromStream(openInput: () -> InputStream): GameInfo {
            val gameInfo = try {
                FileConversions.readJson(openInput(), GameInfo::class.java)
            } catch (ex: Exception) {
                Log.error("Exception while deserializing GameInfo JSON", ex)
                // NOTE: To accomodate "minimize RAM spikes by streaming" this means that if we fail with the json parse 
                //  we need to download the whole thing again for the version
                // I don't have a better solution, and I prefer paying on failure vs paying every successful download
                // (Alternatively we could forgo the "get version" entirely since it's really not very often the problem)
                val onlyVersion = FileConversions.readJson(openInput(), GameInfoSerializationVersion::class.java)!!
                throw IncompatibleGameInfoVersionException(onlyVersion.version, ex)
            } ?: throw UncivShowableException("The file data seems to be corrupted.")

            if (gameInfo.version > CompatibilityVersion.CURRENT_COMPATIBILITY_VERSION) {
                // this means there wasn't an immediate error while serializing, but this version will cause other errors later down the line
                throw IncompatibleGameInfoVersionException(gameInfo.version)
            }
            gameInfo.setTransients()
            return gameInfo
        }

        /** Returns gzipped serialization of [game], optionally gzipped ([forceZip] overrides [saveZipped]) */
        fun gameInfoToString(game: GameInfo, forceZip: Boolean? = null, updateChecksum: Boolean = false): String {
            game.version = CompatibilityVersion.CURRENT_COMPATIBILITY_VERSION

            if (updateChecksum) game.checksum = game.calculateChecksum()
            val plainJson = json().toJson(game)

            return if (forceZip ?: saveZipped) FileConversions.zip(plainJson) else plainJson
        }

        /** Returns gzipped serialization of preview [game] */
        fun gameInfoToString(game: GameInfoPreview): String {
            return FileConversions.zip(json().toJson(game))
        }

        private val charsForbiddenInFileNames = setOf('\\', '/', ':')
        private val _fileNameTextFieldFilter = TextField.TextFieldFilter { _, char ->
            char !in charsForbiddenInFileNames
        }
        /** Check characters typed into a file name TextField: Disallows both Unix and Windows path separators, plus the
         *  ['NTFS alternate streams'](https://learn.microsoft.com/en-us/openspecs/windows_protocols/ms-fscc/b134f29a-6278-4f3f-904f-5e58a713d2c5)
         *  indicator, irrespective of platform, in case players wish to exchange files cross-platform.
         *  @see isValidFileName
         *  @return A `TextFieldFilter` appropriate for `TextField`s used to enter a file name for saving
         */
        fun fileNameTextFieldFilter() = _fileNameTextFieldFilter

        /** Determines whether a filename is acceptable.
         *  - Forbids trailing blanks because Windows has trouble with them.
         *  - Forbids leading blanks because they might confuse users (neither Windows nor Linux have noteworthy problems with them).
         *  - Does **not** deal with problems that can be recognized inspecting a single character, use [fileNameTextFieldFilter] for that.
         *  @param  fileName A base file name, not a path.
         */
        fun isValidFileName(fileName: String) = fileName.isNotEmpty() && !fileName.endsWith(' ') && !fileName.startsWith(' ')

        /** Create a temp filename (random component, not using OS temp semantics) */
        fun createTempName(base: String, extension: String) =
            "$base-${Random.nextLong().toULong().toString(16)}.$extension"
    }
}

class Autosaves(val files: UncivFiles) {

    @Volatile
    var autoSaveJob: Job? = null

    /**
     * Auto-saves a snapshot of the [gameInfo] in a new thread.
     */
    fun requestAutoSave(gameInfo: GameInfo, nextTurn: Boolean = false): Job {
        // The save takes a long time (up to a few seconds on large games!) and we can do it while the player continues his game.
        // On the other hand if we alter the game data while it's being serialized we could get a concurrent modification exception.
        // So what we do is we clone all the game data and serialize the clone.
        return requestAutoSaveUnCloned(gameInfo.clone(), nextTurn)
    }

    /**
     * In a new thread, auto-saves the [gameInfo] directly - only use this with [GameInfo] objects that are guaranteed not to be changed while the autosave is in progress!
     */
    fun requestAutoSaveUnCloned(gameInfo: GameInfo, nextTurn: Boolean = false): Job {
        autoSaveJob?.cancel()
        val job = Concurrency.run("autoSaveUnCloned") {
            autoSave(gameInfo, nextTurn)
        }
        autoSaveJob = job
        return job
    }

    fun saveOnPause(gameInfo: GameInfo) {
        if (!Dispatcher.usesEventLoop) {
            requestAutoSaveUnCloned(gameInfo)
            return
        }
        // A browser may dispose the game before the next timer gets a chance to run.
        autoSaveJob?.cancel()
        autoSaveJob = null // A completed console save may still be waiting to update the screen.
        try {
            writeAutosave(gameInfo)
        } catch (oom: OutOfMemoryError) {
            Log.error("Ran out of memory during autosave", oom)
        }
    }

    /** Reserve the autosave before returning to the UI so a newer request can cancel this one. */
    fun saveAndReloadForDevConsole(snapshot: GameInfo): Deferred<GameInfo> {
        val previous = autoSaveJob
        previous?.cancel()
        val save = CoroutineScope(Dispatcher.NON_DAEMON).async(start = CoroutineStart.LAZY) {
            previous?.join()
            writeAutosave(snapshot, currentCoroutineContext()[Job])
            files.loadGameByName(AUTOSAVE_FILE_NAME)
        }
        autoSaveJob = save
        save.start()
        return save
    }

    private fun writeAutosave(gameInfo: GameInfo, job: Job? = null) {
        // Write to a temp file first and move it over the real one when complete,
        // so a thread dying mid-save can't leave a truncated Autosave behind
        val autosaveFile = files.getSave(AUTOSAVE_FILE_NAME)
        // Two autosaves can run at once (e.g. Next turn pressed quickly), so each gets its own temp file
        val tempFile = autosaveFile.sibling(createTempName(AUTOSAVE_FILE_NAME, TEMP_FILE_EXTENSION))
        try {
            files.saveGame(gameInfo, tempFile)
            job?.ensureActive()
            tempFile.renameOrMove(autosaveFile)
        } finally {
            if (tempFile.exists()) tempFile.delete()
        }
    }

    private suspend fun autoSave(gameInfo: GameInfo, nextTurn: Boolean = false) {
        try {
            writeAutosave(gameInfo, currentCoroutineContext()[Job])
        } catch (oom: OutOfMemoryError) {
            Log.error("Ran out of memory during autosave", oom)
            return
        }
        if (!nextTurn) return
        currentCoroutineContext().ensureActive()

        // keep auto-saves for the last `settings.maxAutosavesStored` turns
        val newAutosaveFile = files.pathToFileHandle(SAVE_FILES_FOLDER)
            .child("$AUTOSAVE_FILE_NAME-${gameInfo.currentPlayer}-${gameInfo.turns}")
        files.getSave(AUTOSAVE_FILE_NAME).copyTo(newAutosaveFile)

        // get GameSettings to check the maxAutosavesStored in the autoSave function
        val settings = files.getGeneralSettings()
        purgeOldAutosaves(settings.maxAutosavesStored)
    }

    private fun purgeOldAutosaves(maxAutosavesStored: Int) {
        // Leftovers of interrupted autosaves - getSaves hides these, so delete explicitly.
        // Skip recent ones, which may belong to an autosave still being written.
        files.getSave(AUTOSAVE_FILE_NAME).parent().list()
            .filter { it.extension() == TEMP_FILE_EXTENSION && it.name().startsWith("$AUTOSAVE_FILE_NAME-") }
            .filter { System.currentTimeMillis() - it.lastModified() > 60_000 }
            .forEach { it.delete() }

        // Since the latest numbered autosave is a copy of the un-numbered autosave file,
        // we add 1 so `maxAutosavesStored` numbered files AND the un-numbered one are kept (see #12790).
        val oldAutoSaves = files.getSaves()
            .filter { it.name().startsWith(AUTOSAVE_FILE_NAME) }
            .sortedByDescending { it.lastModified() }   // youngest to the top
            .drop(maxAutosavesStored + 1)  // dropping those we want to keep
            // The following only has an effect if an exception is thrown halfway through the list
            // We delete the oldest first - principle of least surprise
            .asIterable().reversed()
        for (file in oldAutoSaves)
            files.deleteSave(file)
    }

    fun loadLatestAutosave(): GameInfo {
        return try {
            files.loadGameByName(AUTOSAVE_FILE_NAME)
        } catch (_: Exception) {
            // silent fail if we can't read the autosave for any reason - try to load the last autosave by timestamp first
            val autosaves = files.getSaves().filter {
                it.name() != AUTOSAVE_FILE_NAME &&
                it.name().startsWith(AUTOSAVE_FILE_NAME)
            }
            files.loadGameFromFile(autosaves.maxBy { it.lastModified() })
        }
    }

    fun autosaveExists(): Boolean = files.getSave(AUTOSAVE_FILE_NAME).exists()
}

class IncompatibleGameInfoVersionException(
    override val version: CompatibilityVersion,
    cause: Throwable? = null
) : UncivShowableException(
    "The save was created with an incompatible version of Unciv: [${version.createdWith.toNiceString()}]. " +
            "Please update Unciv to this version or later and try again.",
    cause
), HasGameInfoSerializationVersion
