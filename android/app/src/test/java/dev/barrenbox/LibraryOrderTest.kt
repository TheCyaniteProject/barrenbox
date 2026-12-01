package dev.barrenbox

import org.junit.Assert.*
import org.junit.Test

class LibraryOrderTest {
    @Test fun rearrangesExistingAppsWithoutLosingTheirData() {
        assertEquals(listOf(2, 0, 1), LibraryOrder.indices(listOf("a", "b", "c"), listOf("c", "a", "b")))
        assertEquals(emptyList<Int>(), LibraryOrder.indices(emptyList(), emptyList()))
    }
    @Test fun rejectsStaleMissingDuplicateAndUnknownApps() {
        for (ids in listOf(listOf("a"), listOf("a", "a"), listOf("a", "other"), listOf("a", "b", "c"))) {
            try { LibraryOrder.indices(listOf("a", "b"), ids); fail("Invalid order was accepted: $ids") }
            catch (_: IllegalArgumentException) { }
        }
    }
}
