package bot.seira.companion.core

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TeachGateTest {
    private fun instance(id: String, agents: Boolean?) = CompanionJson.decodeFromString<Instance>(
        """{"instanceId":"$id","driverKind":"claudeAgent","snapshot":{"state":"available","authenticated":true},
        "models":{"default":"m","options":[]}${agents?.let { ",\"capabilities\":{\"agentsMcp\":$it}" } ?: ""}}""",
    )

    private fun config(json: String) = CompanionJson.decodeFromString<ConfigStatus>(json)

    private val instances = listOf(instance("claude", true), instance("plain", null))

    @Test
    fun teachNeedsAnEngineThatRunsAgents() {
        assertTrue(TeachGate.allows(null, instances, listOf("claude")))
        assertFalse(TeachGate.allows(null, instances, listOf("plain")))
        assertFalse(TeachGate.allows(null, instances, listOf("missing")))
        assertTrue(TeachGate.allows(null, instances, listOf("plain", "claude")))
    }

    @Test
    fun theWorkspaceSwitchCanTurnTeachOff() {
        assertFalse(TeachGate.allows(config("""{"features":{"skillAuthoring":false}}"""), instances, listOf("claude")))
        assertTrue(TeachGate.allows(config("""{"features":{"skillAuthoring":true}}"""), instances, listOf("claude")))
        assertTrue(TeachGate.allows(config("{}"), instances, listOf("claude")))
    }
}
