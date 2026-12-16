package bot.seira.companion.core

import kotlinx.serialization.Serializable
import kotlin.math.roundToInt

@Serializable
data class ContextReport(val threadId: String, val breakdown: ContextBreakdown?, val leafId: String? = null)

@Serializable
internal data class FreshStartReply(val threadId: String, val ok: Boolean)

enum class ContextRowId { SYSTEM_PROMPT, MEMORY_FILES, TOOLS, SKILLS, TOOL_CALLS, MESSAGES, OTHER, RESERVED, FREE }

data class ContextRow(val id: ContextRowId, val tokens: Long, val percent: Double)

@Serializable
data class ContextBreakdown(
    val tokens: Long,
    val window: Long,
    val categories: List<Category>,
    val messages: MessageCounts? = null,
    val autoCompact: Boolean? = null,
) {
    @Serializable
    data class Category(val id: String, val kind: String, val tokens: Long) {
        val row: ContextRowId
            get() = when {
                kind == "free" -> ContextRowId.FREE
                kind == "buffer" -> ContextRowId.RESERVED
                id == "system_prompt" -> ContextRowId.SYSTEM_PROMPT
                id == "memory_files" -> ContextRowId.MEMORY_FILES
                id == "system_tools" || id == "mcp_tools" || id == "mcp_instructions" -> ContextRowId.TOOLS
                id == "skills" || id == "custom_agents" -> ContextRowId.SKILLS
                id == "messages" -> ContextRowId.MESSAGES
                else -> ContextRowId.OTHER
            }
    }

    @Serializable
    data class MessageCounts(val toolCalls: Long, val toolResults: Long)

    val percent: Int?
        get() = if (window > 0 && tokens > 0) (tokens.toDouble() / window * 100).roundToInt().coerceAtMost(999) else null

    val rows: List<ContextRow>
        get() {
            if (window <= 0 || tokens < 0) return emptyList()
            val totals = mutableMapOf<ContextRowId, Long>()
            for (entry in categories) {
                if (entry.tokens <= 0) continue
                val previous = totals[entry.row] ?: 0L
                if (Long.MAX_VALUE - previous < entry.tokens) return emptyList()
                totals[entry.row] = previous + entry.tokens
            }
            val total = totals[ContextRowId.MESSAGES] ?: 0L
            val calls = (messages?.toolCalls ?: 0L).coerceIn(0L, total)
            val results = (messages?.toolResults ?: 0L).coerceIn(0L, total - calls)
            totals[ContextRowId.TOOL_CALLS] = calls + results
            totals[ContextRowId.MESSAGES] = total - calls - results
            if (totals.none { (row, count) -> count > 0 && row != ContextRowId.FREE && row != ContextRowId.RESERVED }) {
                return emptyList()
            }
            return ContextRowId.entries.mapNotNull { id ->
                val count = totals[id]?.takeIf { it > 0 } ?: return@mapNotNull null
                ContextRow(id, count, (count.toDouble() / window * 1000).roundToInt() / 10.0)
            }
        }
}

enum class ContextAction { COMPACT, START_FRESH }

@ConsistentCopyVisibility
data class ContextTarget private constructor(
    val botId: String,
    val threadId: String,
    val busy: Boolean,
    private val leaf: String?,
    private val fresh: Boolean,
    val compacted: Boolean,
) {
    val canStartFresh: Boolean get() = !busy && leaf != null && !fresh
    fun confirmsLeaf(leafId: String?): Boolean = canStartFresh && !leafId.isNullOrBlank() && leaf == leafId
    val canCompact: Boolean get() = canStartFresh && !compacted

    companion object {
        fun from(botId: String, threadId: String, busy: Boolean, messages: List<Message>): ContextTarget {
            val last = messages.lastOrNull()
            val counted = messages.lastOrNull {
                it.kind == Message.Kind.COMPACTION || (it.kind == Message.Kind.TEXT && it.role == Message.Role.BOT)
            }
            return ContextTarget(
                botId, threadId, busy, if (busy) null else last?.id,
                last?.compaction?.fresh == true, counted?.kind == Message.Kind.COMPACTION,
            )
        }
    }
}
