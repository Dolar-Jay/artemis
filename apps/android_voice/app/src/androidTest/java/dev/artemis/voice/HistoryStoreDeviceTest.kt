package dev.artemis.voice

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Real SQLite/SAF-format tests. Run connectedDebugAndroidTest on an emulator/device, not JVM stubs. */
@RunWith(AndroidJUnit4::class)
class HistoryStoreDeviceTest {
    // Instrumentation APK context isolates this test database from a user's target-app evidence.
    private val store = HistoryStore(InstrumentationRegistry.getInstrumentation().context, "history-device-tests.db")

    @After fun closeDatabase() = store.close()

    @Before fun clearEvidence() = runBlocking { store.deleteAll() }

    @Test fun successfulOutcomeCannotBeOverwrittenByCleanup() = runBlocking {
        val journal = store.start("Test goal", RunProfile.PRO)
        journal.append(StepEvent(1, "action_intent", "Tap example"))
        journal.append(StepEvent(1, "action", "Tap example"))
        journal.finish(RunOutcome(true, "Evidence verified", 1))
        journal.finish(RunOutcome(false, "Cancelled cleanup", 1))
        assertEquals("passed", store.recent().single().status)
    }

    @Test fun explicitExportContainsOrderedEventsAndNoCredentialField() = runBlocking {
        val journal = store.start("Test goal", RunProfile.FLASH)
        journal.append(StepEvent(1, "observation", "Example screen"))
        journal.append(StepEvent(1, "check_passed", "Expected text visible"))
        journal.finish(RunOutcome(true, "Expected text visible", 1))
        val session = store.recent().single()
        val bytes = ByteArrayOutputStream()
        store.export(session.id, bytes)
        val exported = JSONObject(bytes.toString(Charsets.UTF_8.name()))
        assertEquals("passed", exported.getJSONObject("session").getString("status"))
        assertEquals("observation", exported.getJSONArray("events").getJSONObject(0).getString("kind"))
        assertEquals(2, exported.getJSONArray("events").length())
        assertTrue(!exported.toString().contains("apiKey"))
    }

    @Test fun deleteAllRemovesSessions() = runBlocking {
        store.start("Delete test", RunProfile.FLASH)
        assertEquals(1, store.recent().size)
        store.deleteAll()
        assertTrue(store.recent().isEmpty())
    }
}
