package bot.seira.companion.core

import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/**
 * The saved copy of the last chats: who may see it, when it goes, and what it holds. Each session test runs the real
 * [Session] on a store in a temporary folder.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SavedCopyTest {
    private val directory: File = Files.createTempDirectory("saved-chats").toFile()
    private val air = Connection(id = "air", name = "MacBook Air", host = "air.local", port = 8810)
    private val pro = Connection(id = "pro", name = "MacBook Pro", host = "pro.local", port = 8810)

    @AfterTest
    fun deleteFolder() {
        directory.deleteRecursively()
    }

    // Isolation between computers and workspaces

    @Test
    fun goingFromOneComputerToAnotherAndBackNeverShowsAChatOfTheFirstOnTheSecond() = runTest {
        val phone = phone(SavedCopyStore(directory))
        phone.answer(air, fleet("air", "Scout", "air secret plan"))
        assertTrue(phone.save())

        phone.show(pro)
        assertNull(phone.saved, "nothing is known about the second computer yet")
        assertTrue(phone.session.state.value.bots.isEmpty())
        assertNull(phone.session.prepareSavedCopy(), "nothing is saved before the computer answers")

        phone.answer(pro, fleet("pro", "Ranger", "pro plan"))
        assertTrue(phone.save())
        assertEquals(listOf("Ranger"), phone.session.state.value.bots.map { it.name })

        phone.hold(air)
        phone.show(air)
        assertEquals(listOf("Scout"), phone.names())
        assertEquals(listOf("air secret plan"), phone.saved?.chat?.messages?.map { it.text })

        phone.hold(pro)
        phone.show(pro)
        assertEquals(listOf("Ranger"), phone.names())
        assertEquals(listOf("pro plan"), phone.saved?.chat?.messages?.map { it.text })
    }

    @Test
    fun aLiveAnswerTakesThePlaceOfTheSavedCopyAndNothingOfItStays() = runTest {
        val store = SavedCopyStore(directory)
        store.save(copy(air, "env-air", "Old"), store.epoch(air.id))
        val phone = phone(store)
        phone.start()
        assertEquals(listOf("Old"), phone.names())
        assertTrue(phone.session.state.value.bots.isEmpty(), "a saved row is never a live bot")
        assertTrue(phone.session.state.value.messages.isEmpty(), "a saved message is never a live message")
        assertFalse(phone.session.state.value.answered)

        phone.answer(air, fleet("air", "Scout", "new"))
        assertNull(phone.saved)
        assertTrue(phone.session.state.value.answered)
        assertEquals(listOf("Scout"), phone.session.state.value.bots.map { it.name })
    }

    @Test
    fun aWorkspaceChangeOnOneComputerOpensOnlyTheCopyOfTheNewWorkspace() = runTest {
        val store = SavedCopyStore(directory)
        store.save(copy(air, "env-2", "Second"), store.epoch(air.id))
        store.save(copy(air, "env-1", "First"), store.epoch(air.id))
        assertEquals("env-1", store.load(air)?.owner?.environmentId)

        store.showWorkspace(air.id, "env-2")
        assertEquals("env-2", store.load(air)?.owner?.environmentId)
        store.showWorkspace(air.id, null)
        assertNull(store.load(air), "a workspace the phone does not know shows nothing")
        store.showWorkspace(air.id, "env-1")
        assertEquals("env-1", store.load(air)?.owner?.environmentId)
    }

    @Test
    fun aSaveOfTheOldWorkspaceThatEndsAfterTheChangeSavesNothing() = runTest {
        val store = SavedCopyStore(directory)
        val before = store.epoch(air.id)
        store.showWorkspace(air.id, "env-2")
        assertFalse(store.save(copy(air, "env-1", "First"), before))
        assertNull(store.load(air))
        assertNoCopyFile()
    }

    @Test
    fun aPairingPinnedToAnEnvironmentOrToOtherRightsDoesNotOpenTheCopy() = runTest {
        val pinned = air.copy(serverEnvironmentId = "env-1", serverScopes = listOf("chat", "admin"))
        val store = SavedCopyStore(directory)
        assertTrue(store.save(copy(pinned, "env-1", "First"), store.epoch(air.id)))
        assertNotNull(store.load(pinned.copy(serverScopes = listOf("admin", "chat"))), "the order of rights is no difference")
        assertNull(store.load(pinned.copy(serverScopes = listOf("chat"))))
        assertNull(store.load(pinned.copy(serverEnvironmentId = "env-2")))
        assertNull(SavedCopyOwner.of(pinned, ServedFor("env-2")), "a pinned pairing owns no copy of another environment")
    }

    @Test
    fun theCopyOfAnotherPersonInTheSameWorkspaceIsReplaced() = runTest {
        val store = SavedCopyStore(directory)
        store.save(copy(air, "env-1", "Hers", person = "person-1"), store.epoch(air.id))
        store.save(copy(air, "env-1", "His", person = "person-2"), store.epoch(air.id))
        assertEquals("session:person-2", store.load(air)?.owner?.person)
        assertEquals(1, copyFiles().size)
    }

    // Cleanup

    @Test
    fun signingOutDeletesTheCopy() = runTest {
        val phone = phone(SavedCopyStore(directory), listOf(air))
        phone.answer(air, fleet("air", "Scout", "plan"))
        assertTrue(phone.save())
        assertEquals(1, copyFiles().size)

        phone.session.signOutAndAwait()
        runCurrent()
        assertNoCopyFile()
        assertNull(phone.saved)
        assertNull(SavedCopyStore(directory).load(air), "the next start finds nothing")
    }

    @Test
    fun removingAComputerDeletesOnlyItsCopy() = runTest {
        val store = SavedCopyStore(directory)
        store.save(copy(pro, "env-pro", "Ranger"), store.epoch(pro.id))
        store.save(copy(air, "env-air", "Scout"), store.epoch(air.id))
        val phone = phone(store)
        phone.start()

        phone.session.forgetConnection(pro.id)
        runCurrent()
        assertNull(store.load(pro))
        assertNotNull(store.load(air))
        assertEquals(1, copyFiles().size)
    }

    @Test
    fun aSavePreparedBeforeTheSignOutSavesNothing() = runTest {
        val phone = phone(SavedCopyStore(directory), listOf(air))
        phone.answer(air, fleet("air", "Scout", "plan"))
        val prepared = assertNotNull(phone.session.prepareSavedCopy())

        phone.session.signOutAndAwait()
        assertFalse(phone.session.writeSavedCopy(prepared))
        assertNoCopyFile()
    }

    @Test
    fun aDeleteInTheMiddleOfAWriteLeavesNothing() = runTest {
        lateinit var store: SavedCopyStore
        var deletes = 0
        store = SavedCopyStore(directory, beforeCommit = {
            deletes++
            runBlocking { store.remove(air.id) }
        })
        assertFalse(store.save(copy(air, "env-1", "Scout"), store.epoch(air.id)))
        assertEquals(1, deletes)
        assertNull(store.load(air))
        assertNoCopyFile()
    }

    @Test
    fun theNextStartDeletesTheCopiesOfComputersThatAreGoneAndFilesNobodyNames() = runTest {
        val store = SavedCopyStore(directory)
        store.save(copy(air, "env-air", "Scout"), store.epoch(air.id))
        store.save(copy(pro, "env-pro", "Ranger"), store.epoch(pro.id))
        File(directory, "copy-left.json").writeText("left")

        val phone = phone(SavedCopyStore(directory), listOf(air))
        phone.start()
        assertEquals(listOf("Scout"), phone.names())
        assertEquals(1, copyFiles().size)
    }

    @Test
    fun aComputerThatDoesNotSayWhoseAnswerItGaveKeepsNoCopy() = runTest {
        val store = SavedCopyStore(directory)
        store.save(copy(air, "env-air", "Scout"), store.epoch(air.id))
        val phone = phone(store, listOf(air))
        phone.answer(air, fleet("air", "Scout", "plan").copy(servedFor = null))
        assertNull(phone.session.prepareSavedCopy())
        assertNoCopyFile()
    }

    // Damage and limits

    @Test
    fun aDamagedCopyIsIgnoredAndDeleted() = runTest {
        val store = SavedCopyStore(directory)
        store.save(copy(air, "env-air", "Scout"), store.epoch(air.id))
        copyFiles().single().writeText("{\"format\":1,\"owner\":")
        assertNull(store.load(air))
        assertNoCopyFile()

        assertTrue(store.save(copy(air, "env-air", "Scout"), store.epoch(air.id)), "the next save works")
        assertNotNull(store.load(air))
    }

    @Test
    fun aCopyWhoseOwnerOrFormatIsNotTheOneAskedForIsIgnored() = runTest {
        val good = copy(air, "env-air", "Scout")
        val store = SavedCopyStore(directory)
        store.save(good, store.epoch(air.id))
        copyFiles().single().writeText(SavedCopy.encode(good.copy(owner = good.owner.copy(connectionId = pro.id))))
        assertNull(store.load(air))

        store.save(good, store.epoch(air.id))
        copyFiles().single().writeText(SavedCopy.encode(good.copy(format = 2)))
        assertNull(store.load(air))
    }

    @Test
    fun aDamagedIndexOpensNothing() = runTest {
        SavedCopyStore(directory).let { it.save(copy(air, "env-air", "Scout"), it.epoch(air.id)) }
        File(directory, "index.json").writeText("not json")
        val next = SavedCopyStore(directory)
        assertNull(next.load(air))
        next.retain(setOf(air.id))
        assertNoCopyFile()
    }

    @Test
    fun onlyFiveCopiesStayAndTheLeastRecentlyOpenedGoesFirst() = runTest {
        val store = SavedCopyStore(directory)
        val computers = (1..6).map { air.copy(id = "computer-$it") }
        computers.take(5).forEachIndexed { index, computer ->
            store.save(copy(computer, "env", "Bot", savedAt = index + 1L), store.epoch(computer.id))
        }
        assertNotNull(store.load(computers[0]), "opening it makes it the newest")
        store.save(copy(computers[5], "env", "Bot", savedAt = 6), store.epoch(computers[5].id))

        assertEquals(5, copyFiles().size)
        assertNull(store.load(computers[1]))
        assertNotNull(store.load(computers[0]))
        assertNotNull(store.load(computers[5]))
    }

    // Content

    @Test
    fun aCopyHoldsTheLastFiftyTextMessagesOnly() {
        val messages = (1..60).map { message("m$it", "line $it") } +
            message("blank", " ") +
            message("activity", "ran a tool").copy(kind = Message.Kind.ACTIVITY)
        val state = CompanionState().hydrate(Fleet(listOf(bot("bot", "Scout").copy(messages = messages)), emptyList()))
            .copy(openThreadId = "thread-bot")
        val chat = assertNotNull(SavedCopy.of(state, owner(air, "env"), savedAt = 1).chat)
        assertEquals((11..60).map { "line $it" }, chat.messages.map { it.text })
    }

    @Test
    fun credentialsInlineDataAndPictureAddressesNeverReachTheCopy() {
        val key = "sk-" + "a1B2".repeat(8)
        assertFalse(key in SavedCopy.text("use $key now"))
        assertFalse("hunter2hunter2" in SavedCopy.text("password=hunter2hunter2"))
        assertEquals("see chart here", SavedCopy.text("see ![chart](https://example.com/a.png?sig=1) here"))
        assertFalse("AAAA" in SavedCopy.text("x data:image/png;base64,AAAABBBB y"))
        assertEquals(SavedCopy.MAX_TEXT, SavedCopy.text("a ".repeat(SavedCopy.MAX_TEXT)).length)
        assertEquals("Meet at 10, bring the key.", SavedCopy.text("Meet at 10, bring the key."))
    }

    @Test
    fun aRemovedMessageOrChatCountsAsLost() {
        val full = CompanionState().hydrate(fleet("air", "Scout", "plan")).copy(openThreadId = "thread-air")
        val copy = SavedCopy.of(full, owner(air, "env"), savedAt = 1)
        assertFalse(SavedCopy.hasLost(copy, full))
        assertTrue(SavedCopy.hasLost(copy, full.copy(messages = mapOf("thread-air" to emptyList()))))
        assertTrue(SavedCopy.hasLost(copy, full.copy(bots = emptyList())))
    }

    @Test
    fun servedForIsReadOnlyWhenBothPartsAreValid() {
        fun read(servedFor: String) =
            CompanionJson.decodeFromString(Fleet.serializer(), """{"bots":[],"groups":[]$servedFor}""").servedFor
        assertEquals(ServedFor("env", null), read(""","servedFor":{"environmentId":"env","sessionId":null}"""))
        assertEquals(ServedFor("env", "s1"), read(""","servedFor":{"environmentId":"env","sessionId":"s1"}"""))
        assertNull(read(""))
        assertNull(read(""","servedFor":{"environmentId":"env"}"""))
        assertNull(read(""","servedFor":{"environmentId":"","sessionId":null}"""))
        assertNull(read(""","servedFor":{"environmentId":"env","sessionId":7}"""))
    }

    // Keeper

    @Test
    fun theKeeperSavesTheFirstAnswerAndReplacesACopyThatLostAChat() = runTest {
        val store = SavedCopyStore(directory)
        val phone = phone(store, listOf(air))
        backgroundScope.launch { SavedCopyKeeper(phone.session).run() }
        phone.answer(air, fleet("air", "Scout", "plan"))
        advanceTimeBy(SavedCopyKeeper.SAVE_EVERY_MILLIS + 1)
        runCurrent()
        assertEquals(listOf("Scout"), store.load(air)?.sections?.flatMap { it.rows }?.map { it.name })

        phone.session.signOutAndAwait()
        advanceTimeBy(SavedCopyKeeper.SAVE_EVERY_MILLIS * 3)
        runCurrent()
        assertNoCopyFile()
    }

    private fun copyFiles(): List<File> = directory.listFiles().orEmpty().filter { it.name != "index.json" }

    private fun assertNoCopyFile() = assertEquals(emptyList(), copyFiles().map { it.name })

    private fun owner(connection: Connection, environment: String, person: String? = null) =
        assertNotNull(SavedCopyOwner.of(connection, ServedFor(environment, person)))

    private fun copy(connection: Connection, environment: String, name: String, person: String? = null, savedAt: Long = 1) =
        SavedCopy(
            owner = owner(connection, environment, person),
            savedAt = savedAt,
            sections = listOf(SavedSection(rows = listOf(SavedRow(id = "bot", name = name)))),
        )

    private fun message(id: String, text: String) =
        Message(id = id, role = Message.Role.BOT, kind = Message.Kind.TEXT, at = 1.0, text = text)

    private fun bot(id: String, name: String) = Bot(
        id = id,
        threadId = "thread-$id",
        name = name,
        title = "coder",
        description = "",
        notifications = true,
        color = "green",
        unread = false,
        modelSelection = ModelSelection("i", "m"),
        createdAt = 1.0,
        tasks = listOf(BotTask("thread-$id", "Task", 1.0)),
    )

    private fun fleet(id: String, name: String, text: String) = Fleet(
        bots = listOf(bot(id, name).copy(messages = listOf(message("m-$id", text)))),
        groups = emptyList(),
        servedFor = ServedFor("env-$id"),
    )

    private fun TestScope.phone(store: SavedCopyStore, computers: List<Connection> = listOf(air, pro)) =
        Phone(this, store, computers)

    /** A phone whose computers answer only when the test says so. */
    private class Phone(private val test: TestScope, store: SavedCopyStore, computers: List<Connection>) {
        private val answers = computers.associateTo(mutableMapOf()) { it.id to CompletableDeferred<Fleet>() }
        private var registry = ConnectionRegistry(computers, computers.first().id)
        private val tokens = computers.associateTo(mutableMapOf()) { it.id to "${it.id}-token" }

        val session: Session = Session(
            scope = test.backgroundScope,
            connectionStore = object : ConnectionStore {
                override suspend fun load(): Connection? = registry.activeConnection
                override suspend fun save(connection: Connection) { registry = registry.upsert(connection) }
                override suspend fun clear() { registry = ConnectionRegistry() }
                override suspend fun loadRegistry() = ConnectionRegistryRestore(registry, migratedLegacyConnection = false)
                override suspend fun saveRegistry(registry: ConnectionRegistry) { this@Phone.registry = registry.normalized() }
            },
            tokenStore = object : TokenStore {
                override suspend fun save(connectionId: String, token: String) { tokens[connectionId] = token }
                override suspend fun read(connectionId: String): TokenStore.ReadResult =
                    tokens[connectionId]?.let(TokenStore.ReadResult::Found) ?: TokenStore.ReadResult.Missing
                override suspend fun remove(connectionId: String) { tokens.remove(connectionId) }
            },
            onboardingStore = InMemoryOnboardingStore(),
            deviceNameProvider = { "Pixel" },
            eventsFn = { _, _, _ ->
                flow {
                    emit(StreamFrame(Frame.Hello(cursor = "s:1", resumed = false), seq = 1))
                    awaitCancellation()
                }
            },
            hydrateFn = { _, _ -> served() },
            instancesFn = { emptyList() },
            metadataFn = { throw APIError.Status(404) },
            liveCallFn = { null },
            savedCopies = store,
        )

        val saved: SavedCopy? get() = session.state.value.savedCopy

        fun names(): List<String>? = saved?.sections?.flatMap { it.rows }?.map { it.name }

        private suspend fun served(): Fleet = answers.getValue(checkNotNull(session.connection.value).id).await()

        suspend fun start() {
            session.awaitRestored()
            session.connect()
            test.runCurrent()
        }

        fun hold(computer: Connection) {
            answers[computer.id] = CompletableDeferred()
        }

        suspend fun show(computer: Connection) {
            session.activateComputer(computer.id)
            test.runCurrent()
        }

        /** The active [computer] answers, and its chat is open. */
        suspend fun answer(computer: Connection, fleet: Fleet) {
            start()
            assertEquals(computer.id, session.connection.value?.id)
            answers.getValue(computer.id).complete(fleet)
            test.runCurrent()
            fleet.bots.firstOrNull()?.let { session.noteOpenChat(it.threadId) }
            assertTrue(session.state.value.answered, "the computer answered")
        }

        suspend fun save(): Boolean = session.writeSavedCopy(assertNotNull(session.prepareSavedCopy()))
    }
}
