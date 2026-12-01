package blue.catbird.mls

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class IncompleteWipeStoreTest {

    private val context = RuntimeEnvironment.getApplication()

    @Test
    fun `a new store is empty`() {
        assertTrue(IncompleteWipeStore(context).all().isEmpty())
    }

    @Test
    fun `markers survive into a store created later over the same files`() {
        IncompleteWipeStore(context).apply {
            add("hash-a")
            add("hash-b")
        }

        assertEquals(setOf("hash-a", "hash-b"), IncompleteWipeStore(context).all())
    }

    @Test
    fun `removing a marker removes only that one, durably`() {
        IncompleteWipeStore(context).apply {
            add("hash-a")
            add("hash-b")
            remove("hash-a")
        }

        assertEquals(setOf("hash-b"), IncompleteWipeStore(context).all())
    }

    @Test
    fun `adding twice and removing something absent are harmless`() {
        val store = IncompleteWipeStore(context)
        store.add("hash-a")
        store.add("hash-a")
        store.remove("hash-z")

        assertEquals(setOf("hash-a"), store.all())
    }
}
