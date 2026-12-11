package dev.artemis.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class UiContractTest {
    @Test fun presentationPolicyAndBrandTokenContracts() { assertEquals(8, UiContractChecks.runAll()) }
}
