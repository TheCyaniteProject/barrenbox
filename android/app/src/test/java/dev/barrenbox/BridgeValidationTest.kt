package dev.barrenbox

import org.junit.Assert.*
import org.junit.Test

class BridgeValidationTest {
    @Test fun documentNamesCannotEscapeTheChosenFolder() {
        for (name in listOf("", " ", ".", "..", "../secret", "/data/file", "a/b", "a\\b", "a\u0000b", "x".repeat(181))) {
            try { BridgeValidation.documentName(name); fail("Accepted unsafe name") } catch (error: BridgeError) { assertEquals("TypeError", error.kind) }
        }
        BridgeValidation.documentName("notes.json"); BridgeValidation.documentName("Résumé 2026.txt")
    }
    @Test fun appGrantModesCannotBorrowOtherAppsBroaderPermissions() {
        BridgeValidation.documentAccess(1, false); BridgeValidation.documentAccess(2, true)
        BridgeValidation.documentAccess(3, false); BridgeValidation.documentAccess(3, true)
        for ((flags, write) in listOf(1 to true, 2 to false, 0 to true, 0 to false)) {
            try { BridgeValidation.documentAccess(flags, write); fail("Accepted ungranted access") } catch (error: BridgeError) { assertEquals("NotAllowedError", error.kind) }
        }
    }
    @Test fun ratesRespectAndroidsUnprivilegedSensorLimit() {
        assertEquals(20000, BridgeValidation.sensorPeriod(50.0)); assertEquals(5000, BridgeValidation.sensorPeriod(200.0)); assertEquals(1000000, BridgeValidation.sensorPeriod(1.0))
        for (rate in listOf(0.0, -1.0, 200.1, Double.NaN, Double.POSITIVE_INFINITY)) {
            try { BridgeValidation.sensorPeriod(rate); fail("Accepted invalid rate") } catch (error: BridgeError) { assertEquals("RangeError", error.kind) }
        }
    }
}
