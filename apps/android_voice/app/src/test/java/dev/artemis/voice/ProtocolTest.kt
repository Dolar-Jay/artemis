package dev.artemis.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtocolTest {
    private val element = Element("e1", "Example", "fingerprint", clickable = true, editable = false, scrollable = false)
    private val screen = Observation("screen-1", "com.example.target", listOf(element))
    private val allowed = setOf("com.example.target")

    private fun rejects(block: () -> Unit) {
        var rejected = false
        try { block() } catch (_: Exception) { rejected = true }
        assertTrue("Expected the operation to be rejected", rejected)
    }

    @Test fun parsesStructuredAction() {
        val action = AgentAction.parse("""{"observation_id":"screen-1","type":"click","element_id":"e1"}""")
        assertEquals("click", action.type)
        ActionPolicy.validate(action, screen, allowed)
    }
    @Test fun rejectsExecutableCode() = rejects {
        AgentAction.parse("""{"observation_id":"screen-1","type":"shell","text":"anything"}""")
    }
    @Test fun rejectsUnknownFields() = rejects {
        AgentAction.parse("""{"observation_id":"screen-1","type":"click","script":"anything"}""")
    }
    @Test fun rejectsStaleObservation() = rejects {
        ActionPolicy.validate(AgentAction("old", "click", "e1"), screen, allowed)
    }
    @Test fun rejectsUnknownElement() = rejects {
        ActionPolicy.validate(AgentAction("screen-1", "click", "e9"), screen, allowed)
    }
    @Test fun rejectsNonEditableTarget() = rejects {
        ActionPolicy.validate(AgentAction("screen-1", "input_text", "e1", text = "hello"), screen, allowed)
    }
    @Test fun rejectsNonScrollableTarget() = rejects {
        ActionPolicy.validate(AgentAction("screen-1", "scroll", "e1"), screen, allowed)
    }
    @Test fun rejectsUnallowedLaunch() = rejects {
        ActionPolicy.validate(AgentAction("screen-1", "launch_app", packageName = "com.other.app"), screen, allowed)
    }
    @Test fun rejectsAssistantAsTarget() = rejects {
        ActionPolicy.packages("dev.artemis.voice", "dev.artemis.voice")
    }
    @Test fun rejectsSystemUiAsTarget() = rejects {
        ActionPolicy.packages("com.android.systemui", "dev.artemis.voice")
    }
    @Test fun rejectsBlankFinish() = rejects {
        ActionPolicy.validate(AgentAction("screen-1", "finish"), screen, allowed)
    }
    @Test fun acceptsPackageIdsAndDeduplicates() {
        assertEquals(setOf("com.android.settings"), ActionPolicy.packages("com.android.settings, com.android.settings", "dev.artemis.voice"))
    }
    @Test fun rejectsOversizedText() = rejects {
        AgentAction.parse("""{"observation_id":"screen-1","type":"input_text","text":"${"x".repeat(301)}"}""")
    }
}
