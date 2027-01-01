package me.rerere.rikkahub.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import me.rerere.rikkahub.data.db.entity.ImageHubItemEntity
import me.rerere.rikkahub.data.db.entity.ImageHubProvenanceEntity

@Dao
interface ImageHubDAO {
    @Insert
    suspend fun insertItem(item: ImageHubItemEntity)

    @Transaction
    suspend fun insertNumberedItem(item: ImageHubItemEntity, previousCode: Int): ImageHubItemEntity {
        val last = maxOf(maxCode(), previousCode)
        check(last < Int.MAX_VALUE) { "Image number limit reached" }
        val numbered = item.copy(code = last + 1)
        insertItem(numbered)
        deleteItemById(CODE_RESERVATION)
        return numbered
    }

    // Existing v45 databases may be restored without the old preferences. Keep at most one
    // anonymous removed row until a higher code exists. Never retain deleted image metadata.
    @Transaction
    suspend fun removeNumberedItem(id: String, previousCode: Int): Boolean {
        val last = maxOf(maxCode(), previousCode)
        if (deleteItemById(id) == 0) return false
        reserveLastCode(last)
        return true
    }

    @Transaction
    suspend fun reserveLastCode(last: Int) {
        if (maxCode() < last) {
            deleteItemById(CODE_RESERVATION)
            insertItem(
                ImageHubItemEntity(
                    id = CODE_RESERVATION, ownerScope = "", state = "removed", code = last,
                    sourceType = "", sourceRef = "", sourceRevision = "", storageMode = "",
                    displayName = "", mimeType = "", digest = "", width = 0, height = 0,
                    byteSize = 0, createdAt = 0, updatedAt = 0,
                )
            )
        }
    }

    @Update
    suspend fun updateItem(item: ImageHubItemEntity)

    @Query("""UPDATE image_hub_items SET naming_status = 'failed', naming_error = :reason, updated_at = :now
        WHERE owner_scope = 'shared' AND naming_status = 'pending' AND state != 'removed'""")
    suspend fun recoverInterruptedNaming(reason: String, now: Long): Int

    @Query("SELECT * FROM image_hub_items WHERE id = :id")
    suspend fun getItemById(id: String): ImageHubItemEntity?

    @Query("SELECT * FROM image_hub_items WHERE idempotency_key = :idempotencyKey")
    suspend fun getItemByIdempotencyKey(idempotencyKey: String): ImageHubItemEntity?

    @Query("""SELECT * FROM image_hub_items WHERE source_ref = :sourceRef AND state = 'active'
        ORDER BY created_at DESC, id DESC LIMIT 1""")
    suspend fun findActiveBySourceRef(sourceRef: String): ImageHubItemEntity?

    @Query("""SELECT id FROM image_hub_items WHERE source_ref IN (:sourceRefs)
        AND owner_scope = 'shared' AND storage_mode = 'ref' AND state = 'active'""")
    suspend fun activeSharedRefIds(sourceRefs: List<String>): List<String>

    @Query("""SELECT * FROM image_hub_items WHERE owner_scope = 'shared' AND state != 'removed'
        ORDER BY created_at DESC, id DESC""")
    fun observeSharedItems(): Flow<List<ImageHubItemEntity>>

    @Query("""SELECT * FROM image_hub_items WHERE owner_scope = :ownerScope AND state != 'removed'
        AND (:beforeCreatedAt IS NULL OR created_at < :beforeCreatedAt
            OR (created_at = :beforeCreatedAt AND id < :beforeId))
        AND (:sourceType IS NULL OR source_type = :sourceType)
        AND (:storageMode IS NULL OR storage_mode = :storageMode)
        AND (:producerId IS NULL OR producer_id = :producerId)
        AND (:query IS NULL OR display_name LIKE '%' || :query || '%' ESCAPE '\'
            OR description LIKE '%' || :query || '%' ESCAPE '\'
            OR CAST(code AS TEXT) = :query)
        ORDER BY created_at DESC, id DESC LIMIT :limit""")
    suspend fun listPage(
        ownerScope: String,
        limit: Int,
        beforeCreatedAt: Long? = null,
        beforeId: String? = null,
        sourceType: String? = null,
        storageMode: String? = null,
        producerId: String? = null,
        query: String? = null,
    ): List<ImageHubItemEntity>

    @Query("SELECT COALESCE(MAX(code), 0) FROM image_hub_items")
    suspend fun maxCode(): Int

    @Query("""SELECT * FROM image_hub_items WHERE owner_scope = 'shared' AND state != 'removed'
        AND code = :code ORDER BY created_at DESC LIMIT 1""")
    suspend fun getSharedItemByCode(code: Int): ImageHubItemEntity?

    @Query("DELETE FROM image_hub_provenance WHERE file_name = :fileName")
    suspend fun deleteProvenance(fileName: String): Int

    @Query("DELETE FROM genmediaentity WHERE path = :path")
    suspend fun deleteGeneratedMediaByPath(path: String)

    @Query("""UPDATE image_hub_items SET state = 'source_missing', updated_at = :now
        WHERE source_ref = :sourceRef AND storage_mode = 'ref' AND state = 'active'""")
    suspend fun markGeneratedRefsMissing(sourceRef: String, now: Long)

    @Transaction
    suspend fun removeGeneratedFileRecords(fileName: String, now: Long) {
        deleteGeneratedMediaByPath("images/$fileName")
        deleteProvenance(fileName)
        markGeneratedRefsMissing("images:$fileName", now)
    }

    @Query("SELECT * FROM image_hub_items WHERE producer_id = :producerId")
    suspend fun listByProducer(producerId: String): List<ImageHubItemEntity>

    @Query("""SELECT COUNT(*) FROM image_hub_items WHERE managed_file_id = :managedFileId
        AND storage_mode = 'ref' AND state = 'active'""")
    suspend fun countActiveRefsByManagedFileId(managedFileId: Long): Int

    @Query("""SELECT COUNT(*) FROM image_hub_items WHERE managed_file_id IN (:ids)
        AND storage_mode = 'ref' AND state = 'active'""")
    suspend fun countActiveRefsByManagedFileIds(ids: List<Long>): Int

    @Query("""UPDATE image_hub_items
        SET managed_file_id = :targetManagedFileId, source_ref = :targetSourceRef, updated_at = :updatedAt
        WHERE managed_file_id = :sourceManagedFileId AND storage_mode = 'ref' AND source_type = 'upload'""")
    suspend fun remapUploadRefs(
        sourceManagedFileId: Long,
        targetManagedFileId: Long,
        targetSourceRef: String,
        updatedAt: Long,
    ): Int

    @Query("DELETE FROM image_hub_items WHERE id = :id")
    suspend fun deleteItemById(id: String): Int

    @Query("""SELECT managed_file_id FROM image_hub_items WHERE storage_mode = 'copy'
        AND state != 'removed' AND managed_file_id IS NOT NULL""")
    suspend fun listCopyManagedFileIds(): List<Long>

    @Upsert
    suspend fun upsertProvenance(provenance: ImageHubProvenanceEntity)

    @Query("SELECT * FROM image_hub_provenance WHERE file_name = :fileName")
    suspend fun getProvenance(fileName: String): ImageHubProvenanceEntity?

    @Query("SELECT * FROM image_hub_provenance")
    suspend fun getAllProvenance(): List<ImageHubProvenanceEntity>

    @Query("SELECT * FROM image_hub_provenance ORDER BY created_at DESC")
    fun observeAllProvenance(): Flow<List<ImageHubProvenanceEntity>>
}

private const val CODE_RESERVATION = "reserved_last_image_code"
