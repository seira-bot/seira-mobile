package bot.seira.companion.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Whose answer a fleet is: the workspace and the signed-in person. Null in [Fleet] when an older computer omits it. */
@Serializable
data class ServedFor(val environmentId: String, val sessionId: String? = null)

/**
 * Who a saved copy belongs to. A copy opens only for the same four values: another computer, workspace, person or
 * set of rights never sees it.
 */
@Serializable
data class SavedCopyOwner(
    val connectionId: String,
    val environmentId: String,
    val person: String,
    val access: String,
) {
    companion object {
        fun of(connection: Connection, servedFor: ServedFor): SavedCopyOwner? {
            // A pairing that is pinned to one environment never owns a copy of another one.
            if (connection.serverEnvironmentId != null && connection.serverEnvironmentId != servedFor.environmentId) return null
            return SavedCopyOwner(
                connectionId = connection.id,
                environmentId = servedFor.environmentId,
                person = servedFor.sessionId?.let { "session:$it" } ?: "owner",
                access = accessOf(connection),
            )
        }

        fun accessOf(connection: Connection): String = connection.serverScopes.orEmpty().sorted().joinToString(" ")
    }
}

@Serializable
enum class SavedRowStatus {
    @SerialName("working") WORKING,
    @SerialName("waiting") WAITING,
    @SerialName("idle") IDLE,
}

@Serializable
data class SavedRow(
    val id: String,
    val name: String,
    val color: String? = null,
    val status: SavedRowStatus = SavedRowStatus.IDLE,
    val unread: Boolean = false,
    val room: Boolean = false,
)

@Serializable
data class SavedSection(val name: String? = null, val rows: List<SavedRow>)

@Serializable
data class SavedMessage(
    val id: String,
    val mine: Boolean,
    val name: String,
    val color: String? = null,
    val text: String,
    val at: Double,
)

@Serializable
data class SavedChat(val ownerId: String, val threadId: String, val name: String, val messages: List<SavedMessage>)

/**
 * The last chat list and the last open chat, for the moments before the computer answers. Text only: no attachment,
 * picture, card, token or setting is ever part of it. It is shown read-only and never joins the live state.
 */
@Serializable
data class SavedCopy(
    val format: Int = FORMAT,
    val owner: SavedCopyOwner,
    val savedAt: Long,
    val sections: List<SavedSection>,
    val chat: SavedChat? = null,
) {
    companion object {
        const val FORMAT = 1
        const val MAX_MESSAGES = 50
        const val MAX_TEXT = 20_000
        const val MAX_ROWS = 500
        const val MAX_NAME = 200

        /** No whole copy can be larger than this in UTF-8, so a bigger file is damaged and is not read. */
        const val MAX_BYTES = 8L * 1024 * 1024

        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

        fun encode(copy: SavedCopy): String = json.encodeToString(serializer(), copy)

        /** The copy in [text], or null when any part of it is unreadable, too long or of another format. */
        fun decode(text: String): SavedCopy? = runCatching { json.decodeFromString(serializer(), text) }.getOrNull()
            ?.takeIf { copy ->
                copy.format == FORMAT &&
                    copy.sections.size <= MAX_ROWS &&
                    copy.sections.sumOf { it.rows.size } <= MAX_ROWS &&
                    copy.sections.all { section ->
                        section.name.orEmpty().length <= MAX_NAME && section.rows.all { it.id.isNotEmpty() && it.name.length <= MAX_NAME }
                    } &&
                    copy.rowIds.let { it.size == it.toSet().size } &&
                    (copy.chat == null || copy.chat.isReadable)
            }

        private val SavedChat.isReadable: Boolean
            get() = name.length <= MAX_NAME && messages.size <= MAX_MESSAGES &&
                messages.map { it.id }.let { it.size == it.toSet().size } &&
                messages.all { it.id.isNotEmpty() && it.name.length <= MAX_NAME && it.text.length <= MAX_TEXT }

        /** What [state] shows now, for [owner]. The open chat is left out when its page is not loaded. */
        fun of(state: CompanionState, owner: SavedCopyOwner, savedAt: Long): SavedCopy {
            val shown = state.listed(advanced = true)
            val waiting = state.pendingApprovals.mapTo(mutableSetOf()) { it.threadId }
            fun botRow(bot: Bot): SavedRow {
                val threads = bot.tasks.orEmpty().map { it.threadId } + bot.threadId
                return SavedRow(
                    id = bot.id,
                    name = name(bot.name),
                    color = bot.color.take(MAX_NAME),
                    status = when {
                        threads.any { it in waiting } -> SavedRowStatus.WAITING
                        bot.busy == true || bot.activity == "working" || bot.activity == "running" -> SavedRowStatus.WORKING
                        else -> SavedRowStatus.IDLE
                    },
                    unread = bot.unread,
                )
            }
            fun roomRow(room: Room) = SavedRow(
                id = room.id,
                name = name(room.name),
                status = when {
                    room.threadId in waiting -> SavedRowStatus.WAITING
                    room.busyBotId != null -> SavedRowStatus.WORKING
                    else -> SavedRowStatus.IDLE
                },
                unread = room.unread,
                room = true,
            )
            val sections = buildList {
                add(
                    SavedSection(
                        rows = (listOfNotNull(shown.unsectionedChief) + shown.pinnedBots + shown.unsectionedBots).map(::botRow) +
                            shown.unsectionedChannels.map(::roomRow),
                    ),
                )
                shown.sidebarSections.forEach { section ->
                    add(
                        SavedSection(
                            name = name(section.name),
                            rows = (section.chiefs + section.bots).map(::botRow) + section.channels.map(::roomRow),
                        ),
                    )
                }
            }
            return SavedCopy(owner = owner, savedAt = savedAt, sections = bounded(sections), chat = chatOf(state))
        }

        /** Keeps each row once and at most [MAX_ROWS] in all, so what is written can always be read back. */
        private fun bounded(sections: List<SavedSection>): List<SavedSection> {
            val seen = mutableSetOf<String>()
            return sections.map { section ->
                section.copy(rows = section.rows.filter { it.id.isNotEmpty() && seen.size < MAX_ROWS && seen.add(it.id) })
            }.filter { it.rows.isNotEmpty() }
        }

        private fun chatOf(state: CompanionState): SavedChat? {
            val threadId = state.openThreadId ?: return null
            if (!state.hasLoadedPage(threadId)) return null
            val bot = state.botForThread(threadId)?.takeIf { it.hidden != true }
            val room = if (bot == null) state.roomOwningTask(threadId) else null
            val ownerId = bot?.id ?: room?.id ?: return null
            val chatName = name(bot?.name ?: room?.name.orEmpty())
            return SavedChat(
                ownerId = ownerId,
                threadId = threadId,
                name = chatName,
                messages = savedMessages(state, threadId).map { message ->
                    val mine = message.role == Message.Role.USER
                    val from = message.from
                    SavedMessage(
                        id = message.id,
                        mine = mine,
                        name = if (mine) "" else name(from?.name ?: chatName),
                        color = if (mine) null else (from?.color ?: bot?.color)?.take(MAX_NAME),
                        text = text(message.text.orEmpty()),
                        at = message.at,
                    )
                },
            )
        }

        private fun savedMessages(state: CompanionState, threadId: String): List<Message> {
            val pending = state.pendingEdits[threadId]?.placeholderId
            return state.visibleTranscript(threadId)
                .filter { it.kind == Message.Kind.TEXT && !it.text.isNullOrBlank() && it.id != pending }
                .distinctBy { it.id }
                .takeLast(MAX_MESSAGES)
        }

        private fun name(raw: String): String = clip(SecretRedaction.redact(raw), MAX_NAME)

        private val inlineData = Regex("data:[A-Za-z0-9.+/;=-]*;base64,[A-Za-z0-9+/=_-]+")
        private val picture = Regex("!\\[([^\\]\\n]{0,1000})\\]\\([^)\\n]{0,4000}\\)")
        private val openPicture = Regex("!+\\[")

        /** Secrets out first, then inline data and picture addresses, then the length limit. */
        internal fun text(raw: String): String {
            val clean = inlineData.replace(SecretRedaction.redact(raw), "").take(MAX_TEXT * 4)
            return clip(openPicture.replace(picture.replace(clean) { it.groupValues[1] }, "["), MAX_TEXT)
        }

        private fun clip(value: String, max: Int): String =
            if (value.length <= max) value
            else value.substring(0, if (value[max - 1].isHighSurrogate()) max - 1 else max)

        /**
         * True when [state] no longer has something [copy] holds: a chat that was deleted or hidden, or a message that
         * was removed. Such a copy is replaced at once, not at the next interval.
         */
        fun hasLost(copy: SavedCopy, state: CompanionState): Boolean {
            val ids = buildSet {
                state.listed(advanced = true).bots.forEach { if (it.hidden != true) add(it.id) }
                state.rooms.forEach { if (it.dm != true) add(it.id) }
            }
            if (copy.rowIds.any { it !in ids }) return true
            val chat = copy.chat ?: return false
            if (state.botForThread(chat.threadId)?.takeIf { it.hidden != true } == null && state.roomOwningTask(chat.threadId) == null) return true
            if (!state.hasLoadedPage(chat.threadId)) return false
            val current = state.visibleTranscript(chat.threadId).associateBy { it.id }
            return chat.messages.any { saved -> current[saved.id].let { it == null || it.text.isNullOrBlank() } }
        }
    }

    val rowIds: List<String> get() = sections.flatMap { section -> section.rows.map { it.id } }
}
