package me.rerere.rikkahub.data.db

import android.app.Application
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import me.rerere.rikkahub.data.db.migrations.Migration_44_45
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE, application = Application::class)
class Migration44To45Test {
    @Test
    fun migrationAssignsSequentialCodesAndAddsMetadataColumns() {
        val context = RuntimeEnvironment.getApplication()
        val name = "migration-44-45-${UUID.randomUUID()}.db"
        val path = "schemas/me.rerere.rikkahub.data.db.AppDatabase/44.json"
        val schema = listOf(File(path), File("app", path)).first { it.isFile }
        val entities = JSONObject(schema.readText()).getJSONObject("database").getJSONArray("entities")
        val callback = object : SupportSQLiteOpenHelper.Callback(44) {
            override fun onCreate(db: SupportSQLiteDatabase) {
                for (i in 0 until entities.length()) {
                    val entity = entities.getJSONObject(i)
                    val table = entity.getString("tableName")
                    fun create(definition: JSONObject) {
                        db.execSQL(definition.getString("createSql").replace("\${TABLE_NAME}", table))
                    }
                    create(entity)
                    val indices = entity.optJSONArray("indices") ?: continue
                    for (j in 0 until indices.length()) create(indices.getJSONObject(j))
                }
                db.execSQL(
                    """INSERT INTO image_hub_items
                        (id, owner_scope, source_type, producer_id, source_ref, source_revision, storage_mode,
                         managed_file_id, display_name, mime_type, width, height, byte_size, digest,
                         idempotency_key, created_at, updated_at, state)
                        VALUES
                        ('hub_first', 'shared', 'upload', '', 'managed:upload/a.png', 'sha1', 'ref', 1, 'a.png', 'image/png', 10, 10, 100, 'sha1', NULL, 1000, 1000, 'active'),
                        ('hub_second', 'shared', 'upload', '', 'managed:upload/b.png', 'sha2', 'copy', 2, 'b.png', 'image/png', 20, 20, 200, 'sha2', NULL, 2000, 2000, 'active')"""
                )
            }

            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = error("Unexpected")
        }
        val config = SupportSQLiteOpenHelper.Configuration.builder(context).name(name).callback(callback).build()
        try {
            FrameworkSQLiteOpenHelperFactory().create(config).use {
                assertEquals(44, it.writableDatabase.version)
            }
            val room = Room.databaseBuilder(context, AppDatabase::class.java, name)
                .allowMainThreadQueries()
                .addMigrations(Migration_44_45)
                .build()
            try {
                val db = room.openHelper.writableDatabase
                assertEquals(45, db.version)
                db.query("SELECT id, code, description, naming_status, user_edited FROM image_hub_items ORDER BY code ASC").use { c ->
                    assertTrue(c.moveToFirst())
                    assertEquals("hub_first", c.getString(0))
                    assertEquals(1, c.getInt(1))
                    assertEquals("", c.getString(2))
                    assertEquals("none", c.getString(3))
                    assertEquals(0, c.getInt(4))

                    assertTrue(c.moveToNext())
                    assertEquals("hub_second", c.getString(0))
                    assertEquals(2, c.getInt(1))
                }
            } finally {
                room.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
    }
}
