package blue.catbird.data.local.db

import android.content.Context
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.TIRAMISU], application = android.app.Application::class)
class AppDatabaseTest {

    private lateinit var db: AppDatabase

    @Before
    fun createDb() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = AppDatabase.buildInMemoryDatabase(context)
    }

    @After
    @Throws(IOException::class)
    fun closeDb() {
        db.close()
    }

    @Test
    fun databaseCreationProvidesCachedPostDao() {
        val dao = db.cachedPostDao()
        assertNotNull(dao)
    }

    @Test
    fun databaseCreationProvidesFeedCursorDao() {
        val dao = db.feedCursorDao()
        assertNotNull(dao)
    }

    @Test
    fun databaseIsOpen() {
        db.openHelper.writableDatabase
        assertTrue(db.isOpen)
    }
}
