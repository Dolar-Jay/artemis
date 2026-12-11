package dev.artemis.voice

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class CoreContractTest {
    @Test fun productionEngineContracts() = runBlocking {
        assertEquals(52, CoreContractChecks.runAll())
    }
}
