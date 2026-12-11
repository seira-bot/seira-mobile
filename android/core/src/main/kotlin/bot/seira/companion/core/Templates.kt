package bot.seira.companion.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** The apps a community template needs, by name. */
@Serializable
data class TeamCatalogRequires(val apps: List<String> = emptyList())

/** One community template in `GET /api/team-library/catalog`. */
@Serializable
data class TeamCatalogEntry(
    val slug: String,
    val name: String,
    val summary: String = "",
    val category: String = "",
    val outcome: String? = null,
    val setupMinutes: Double? = null,
    val featured: Boolean? = null,
    val members: Int = 0,
    val skills: List<String> = emptyList(),
    val requires: TeamCatalogRequires = TeamCatalogRequires(),
)

@Serializable
data class TeamCatalog(val repositoryUrl: String = "", val teams: List<TeamCatalogEntry> = emptyList())

/** What `POST /api/teams/import?mode=add` made. Only the bots are read whole; the rest are counted. */
@Serializable
data class TeamImportResult(
    val bots: List<Bot> = emptyList(),
    val connections: List<JsonElement> = emptyList(),
    val presets: List<JsonElement> = emptyList(),
)

/**
 * What a template brings, as desktop's Details sheet shows it (`shared/share-details.ts`).
 * A preview only: the computer validates the template again when it is added.
 */
data class TemplatePreview(
    val name: String,
    val summary: String?,
    val bots: List<Member>,
    val skills: List<Line>,
    val routines: List<Routine>,
    val apps: List<Line>,
    val groupChats: List<GroupChat>,
    val brief: String?,
) {
    data class Member(val key: String, val name: String, val title: String?, val instructions: String?, val lead: Boolean)
    data class Line(val name: String, val detail: String?)
    data class Routine(val name: String, val bot: String, val prompt: String)
    data class GroupChat(val name: String, val members: List<String>)

    companion object {
        /** A package or a legacy team file; null for anything else. */
        fun of(manifest: JsonElement): TemplatePreview? {
            val root = manifest as? JsonObject ?: return null
            return when (currentFormat(root.text("format"))) {
                "seira.package" -> (root["package"] as? JsonObject)?.let(::fromPackage)
                "seira.team" -> (root["team"] as? JsonObject)?.let(::fromTeam)
                else -> null
            }
        }

        private fun currentFormat(format: String?): String? = when (format) {
            "openmaus.package" -> "seira.package"
            else -> format
        }

        private fun fromPackage(pkg: JsonObject): TemplatePreview? {
            val name = pkg.text("name") ?: return null
            val agents = pkg.objects("agents")
            val names = agents.mapNotNull { agent -> agent.text("key")?.let { it to (agent.text("name") ?: it) } }.toMap()
            // v1 packages name their lead chiefOfStaff; the computer turns that into team.leader.
            val leader = (pkg["team"] as? JsonObject)?.text("leader") ?: pkg.text("chiefOfStaff")
            val referenced = agents.flatMap { it.strings("skills") }.toSet()
            val skillEntries = (pkg["skills"] as? JsonObject)?.objects("entries").orEmpty()
            return TemplatePreview(
                name = name,
                summary = pkg.text("summary"),
                bots = agents.mapNotNull { agent ->
                    val key = agent.text("key") ?: return@mapNotNull null
                    Member(
                        key = key,
                        name = agent.text("name") ?: key,
                        title = agent.text("title"),
                        instructions = listOfNotNull(agent.text("description"), agent.text("soul"))
                            .joinToString("\n\n").ifEmpty { null },
                        lead = leader == key,
                    )
                },
                skills = skillEntries
                    .filter { agents.isEmpty() || it.text("name") in referenced }
                    .mapNotNull { skill -> skill.text("name")?.let { Line(it, skill.text("description")) } },
                routines = pkg.objects("routines").mapNotNull { routine ->
                    val routineName = routine.text("name") ?: return@mapNotNull null
                    val agent = routine.text("agent").orEmpty()
                    Routine(routineName, names[agent] ?: agent, routine.text("prompt").orEmpty())
                },
                apps = ((pkg["requirements"] as? JsonObject)?.objects("apps").orEmpty() + pkg.objects("connections"))
                    .mapNotNull { app -> app.text("label")?.let { Line(it, app.text("reason")) } },
                groupChats = pkg.objects("rooms").mapNotNull { room ->
                    room.text("name")?.let { GroupChat(it, room.strings("members").map { key -> names[key] ?: key }) }
                },
                brief = (pkg["team"] as? JsonObject)?.text("brief"),
            )
        }

        private fun fromTeam(team: JsonObject): TemplatePreview? {
            val name = team.text("name") ?: return null
            val members = team.objects("members").mapIndexedNotNull { index, member ->
                val memberName = member.text("name") ?: return@mapIndexedNotNull null
                Member(member.text("key") ?: index.toString(), memberName, member.text("title"), member.text("description"), lead = false)
            }
            if (members.isEmpty()) return null
            return TemplatePreview(name, team.text("description"), members, emptyList(), emptyList(), emptyList(), emptyList(), null)
        }

        private fun JsonObject.text(key: String): String? =
            ((this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content)?.trim()?.ifEmpty { null }

        private fun JsonObject.objects(key: String): List<JsonObject> =
            (this[key] as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty()

        private fun JsonObject.strings(key: String): List<String> =
            (this[key] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf(JsonPrimitive::isString)?.content }.orEmpty()
    }
}
