package blue.catbird.data.repository

import android.os.Build
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.TIRAMISU], application = android.app.Application::class)
class BookmarkRepositoryTest {

    private lateinit var repository: BookmarkRepository

    @Before
    fun setUp() {
        val context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("catbird_bookmarks", 0).edit().clear().commit()
        repository = BookmarkRepository(context)
    }

    @Test
    fun testAddRemoveRoundTrip() = runBlocking {
        val initial = repository.bookmarks().first()
        assertTrue(initial.isEmpty())
        assertFalse(repository.isBookmarked("at://uri1").first())

        repository.add("at://uri1", "cid1")
        repository.add("at://uri2", "cid2")

        val bookmarks = repository.bookmarks().first()
        assertEquals(2, bookmarks.size)
        assertTrue(repository.isBookmarked("at://uri1").first())
        assertTrue(repository.isBookmarked("at://uri2").first())

        repository.remove("at://uri1")

        val postRemove = repository.bookmarks().first()
        assertEquals(1, postRemove.size)
        assertEquals("at://uri2", postRemove[0].postUri)
        assertFalse(repository.isBookmarked("at://uri1").first())
        assertTrue(repository.isBookmarked("at://uri2").first())
    }

    @Test
    fun testDuplicateAddIsIdempotent() = runBlocking {
        repository.add("at://uri1", "cid1")
        repository.add("at://uri1", "cid1")
        repository.add("at://uri1", "cid2")

        val bookmarks = repository.bookmarks().first()
        assertEquals(1, bookmarks.size)
        assertEquals("at://uri1", bookmarks[0].postUri)
    }

    @Test
    fun testOrderByAddedAtDesc() = runBlocking {
        repository.add("at://uri1", "cid1")
        Thread.sleep(50)
        repository.add("at://uri2", "cid2")
        Thread.sleep(50)
        repository.add("at://uri3", "cid3")

        val bookmarks = repository.bookmarks().first()
        assertEquals(3, bookmarks.size)
        assertEquals("at://uri3", bookmarks[0].postUri)
        assertEquals("at://uri2", bookmarks[1].postUri)
        assertEquals("at://uri1", bookmarks[2].postUri)
    }
}
