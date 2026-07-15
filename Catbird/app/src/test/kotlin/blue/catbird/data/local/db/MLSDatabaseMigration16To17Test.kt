package blue.catbird.data.local.db

import android.content.Context
import android.os.Build
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.TIRAMISU], application = android.app.Application::class)
class MLSDatabaseMigration16To17Test {
    private lateinit var context: Context
    private val databaseName = "migration-16-17.db"

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        context.deleteDatabase(databaseName)
    }

    @After
    fun tearDown() {
        context.deleteDatabase(databaseName)
    }

    @Test
    fun `real version upgrade initializes join epoch from current epoch`() {
        open(version = 16) { db ->
            db.execSQL(
                "CREATE TABLE conversations (conversationID TEXT NOT NULL PRIMARY KEY, epoch INTEGER NOT NULL)",
            )
            db.execSQL(
                "INSERT INTO conversations (conversationID, epoch) VALUES (?, ?)",
                arrayOf<Any?>("convo-1", 741L),
            )
        }

        open(version = 17, migrate = true) { db ->
            db.query(
                "SELECT epoch, joinEpoch FROM conversations WHERE conversationID = ?",
                arrayOf("convo-1"),
            ).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(741L, cursor.getLong(0))
                assertEquals(741L, cursor.getLong(1))
            }
        }
    }

    private fun open(
        version: Int,
        migrate: Boolean = false,
        block: (SupportSQLiteDatabase) -> Unit,
    ) {
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(databaseName)
                .callback(
                    object : SupportSQLiteOpenHelper.Callback(version) {
                        override fun onCreate(db: SupportSQLiteDatabase) = Unit

                        override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {
                            if (migrate && oldVersion == 16 && newVersion == 17) {
                                MLSDatabase.MIGRATION_16_17.migrate(db)
                            }
                        }
                    },
                )
                .build(),
        )
        try {
            block(helper.writableDatabase)
        } finally {
            helper.close()
        }
    }
}
