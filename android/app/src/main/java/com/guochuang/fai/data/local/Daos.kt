package com.guochuang.fai.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface TemplateDao {
    @Query("SELECT * FROM templates WHERE isActive = 1 ORDER BY id DESC")
    suspend fun getActiveTemplates(): List<TemplateEntity>

    @Query("SELECT * FROM templates ORDER BY id DESC")
    suspend fun getAllTemplates(): List<TemplateEntity>

    @Query("SELECT * FROM template_fields WHERE templateId = :templateId ORDER BY sortOrder ASC, localId ASC")
    suspend fun getFieldsForTemplate(templateId: Int): List<TemplateFieldEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTemplates(list: List<TemplateEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertFields(list: List<TemplateFieldEntity>)

    @Query("DELETE FROM template_fields")
    suspend fun clearFields()

    @Query("DELETE FROM templates")
    suspend fun clearTemplates()
}

@Dao
interface RecordDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(record: RecordEntity): Long

    @Query("SELECT * FROM inspection_records_v2 ORDER BY id DESC")
    suspend fun getAll(): List<RecordEntity>

    @Query("SELECT * FROM inspection_records_v2 WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): RecordEntity?

    @Query("SELECT * FROM inspection_records_v2 WHERE syncStatus = 'PENDING' ORDER BY id ASC")
    suspend fun getPending(): List<RecordEntity>

    @Query("SELECT COUNT(*) FROM inspection_records_v2 WHERE syncStatus = 'PENDING'")
    suspend fun countPending(): Int

    @Query("UPDATE inspection_records_v2 SET syncStatus = 'SYNCED' WHERE id = :id")
    suspend fun markSynced(id: Long)

    @Query("SELECT * FROM inspection_records_v2 WHERE syncStatus = 'SYNCED' AND inspectTimeMs < :cutoffMs")
    suspend fun getSyncedOlderThan(cutoffMs: Long): List<RecordEntity>

    @Query("DELETE FROM inspection_records_v2 WHERE id = :id")
    suspend fun deleteById(id: Long)
}
