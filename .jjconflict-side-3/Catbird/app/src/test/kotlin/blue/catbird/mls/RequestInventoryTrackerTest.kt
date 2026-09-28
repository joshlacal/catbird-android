package blue.catbird.mls

import org.junit.Assert.*
import org.junit.Test

class RequestInventoryTrackerTest {
    @Test fun `pagination preserves account device session snapshot and representation scope`() {
        val tracker = RequestInventoryTracker()
        tracker.observe("alice", "phone", null, "session", "event", "digest", true, "page-2")
        tracker.observe("alice", "phone", "page-2", "session", "event", "digest", false, null)
        for (args in listOf(listOf("bob", "phone", "session", "event", "digest"),
            listOf("alice", "tablet", "session", "event", "digest"),
            listOf("alice", "phone", "other", "event", "digest"),
            listOf("alice", "phone", "session", "event-2", "digest"),
            listOf("alice", "phone", "session", "event", "v1-digest"))) {
            assertTrue(runCatching { tracker.observe(args[0], args[1], "page-2", args[2], args[3], args[4], false, null) }.isFailure)
        }
        assertTrue(runCatching { tracker.observe("alice", "phone", "page-2", "session", "event", "digest", true, "page-2") }.isFailure)
    }
}
