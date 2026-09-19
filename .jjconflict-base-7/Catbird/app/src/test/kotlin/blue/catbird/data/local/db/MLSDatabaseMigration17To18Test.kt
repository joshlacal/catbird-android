package blue.catbird.data.local.db

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import blue.catbird.data.local.db.entity.DirectRequestDraftEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
class MLSDatabaseMigration17To18Test {
    @Test
    fun `migration preserves existing rows and isolates equal draft IDs by owner`() {
        val context = RuntimeEnvironment.getApplication() as Context
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(null)
                .callback(object : SupportSQLiteOpenHelper.Callback(17) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL("CREATE TABLE history (body TEXT NOT NULL)")
                        db.execSQL("INSERT INTO history VALUES ('existing encrypted history')")
                    }
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                }).build(),
        )
        try {
            val db = helper.writableDatabase
            MLSDatabase.MIGRATION_17_18.migrate(db)
            for (owner in listOf("did:plc:alice", "did:plc:bob")) {
                db.execSQL("INSERT INTO direct_request_drafts (ownerUserDID,draftID,recipientDID,text,phase,updatedAtMs) VALUES (?, 'same-draft', 'did:plc:recipient', ?, 'draft', 0)",
                    arrayOf(owner, "draft for $owner"))
            }
            db.query("SELECT body FROM history").use { assertTrue(it.moveToFirst()); assertEquals("existing encrypted history", it.getString(0)) }
            db.query("SELECT text FROM direct_request_drafts WHERE ownerUserDID = 'did:plc:bob'").use {
                assertTrue(it.moveToFirst()); assertEquals("draft for did:plc:bob", it.getString(0)); assertFalse(it.moveToNext())
            }
        } finally { helper.close() }
    }

    @Test
    fun `unknown send freezes text and draft survives database reopen`() = runBlocking {
        val context = RuntimeEnvironment.getApplication() as Context
        val name = "request-draft-${java.util.UUID.randomUUID()}.db"
        fun open() = Room.databaseBuilder(context, MLSDatabase::class.java, name).allowMainThreadQueries().build()
        var db = open()
        val owner = "did:plc:alice"
        try {
            db.directRequestDao().insertDraft(DirectRequestDraftEntity(owner, "draft-1", "did:plc:bob", "encrypted introduction", updatedAtMs = 1))
            assertEquals(1, db.directRequestDao().updateOutcome(owner, "draft-1", "unknown", "request-1", null, null, null, 2))
            assertEquals(0, db.directRequestDao().editDraft(owner, "draft-1", "replacement", 3))
            assertNull(db.directRequestDao().draft("did:plc:bob", "draft-1"))
            db.close()
            db = open()
            assertEquals("encrypted introduction", db.directRequestDao().draft(owner, "draft-1")?.text)
            assertEquals("unknown", db.directRequestDao().draft(owner, "draft-1")?.phase)
            assertEquals("request-1", db.directRequestDao().draft(owner, "draft-1")?.requestID)
        } finally { db.close() }
    }
}
