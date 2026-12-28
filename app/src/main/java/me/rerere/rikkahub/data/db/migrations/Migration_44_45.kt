package me.rerere.rikkahub.data.db.migrations

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

val Migration_44_45 = object : Migration(44, 45) {
    override fun migrate(db: SupportSQLiteDatabase) {
        val existingColumns = buildSet {
            db.query("PRAGMA table_info(image_hub_items)").use { cursor ->
                val nameIndex = cursor.getColumnIndex("name")
                while (cursor.moveToNext()) {
                    if (nameIndex >= 0) add(cursor.getString(nameIndex))
                }
            }
        }
        if ("code" !in existingColumns) {
            db.execSQL("ALTER TABLE image_hub_items ADD COLUMN code INTEGER NOT NULL DEFAULT 0")
        }
        if ("description" !in existingColumns) {
            db.execSQL("ALTER TABLE image_hub_items ADD COLUMN description TEXT NOT NULL DEFAULT ''")
        }
        if ("naming_status" !in existingColumns) {
            db.execSQL("ALTER TABLE image_hub_items ADD COLUMN naming_status TEXT NOT NULL DEFAULT 'none'")
        }
        if ("naming_error" !in existingColumns) {
            db.execSQL("ALTER TABLE image_hub_items ADD COLUMN naming_error TEXT NOT NULL DEFAULT ''")
        }
        if ("user_edited" !in existingColumns) {
            db.execSQL("ALTER TABLE image_hub_items ADD COLUMN user_edited INTEGER NOT NULL DEFAULT 0")
        }

        var nextCode = 0
        db.query("SELECT COALESCE(MAX(code), 0) FROM image_hub_items").use { cursor ->
            if (cursor.moveToFirst()) nextCode = cursor.getInt(0)
        }
        val unnumberedIds = mutableListOf<String>()
        db.query("SELECT id FROM image_hub_items WHERE code <= 0 ORDER BY created_at ASC, id ASC").use { cursor ->
            while (cursor.moveToNext()) {
                unnumberedIds.add(cursor.getString(0))
            }
        }
        unnumberedIds.forEach { id ->
            nextCode += 1
            db.execSQL("UPDATE image_hub_items SET code = ? WHERE id = ?", arrayOf<Any>(nextCode, id))
        }

        db.execSQL(
            "CREATE INDEX IF NOT EXISTS index_image_hub_items_code " +
                "ON image_hub_items(code)"
        )
    }
}
