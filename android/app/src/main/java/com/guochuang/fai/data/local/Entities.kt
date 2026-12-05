package com.guochuang.fai.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "templates")
data class TemplateEntity(
    @PrimaryKey val id: Int,
    val templateName: String,
    val productModel: String,
    val checkObject: String,
    val description: String,
    val refImagePath: String,
    val isActive: Boolean,
    val updatedBy: String,
    val updatedAt: String
)

@Entity(
    tableName = "template_fields",
    foreignKeys = [
        ForeignKey(
            entity = TemplateEntity::class,
            parentColumns = ["id"],
            childColumns = ["templateId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("templateId")]
)
data class TemplateFieldEntity(
    @PrimaryKey(autoGenerate = true) val localId: Long = 0,
    val templateId: Int,
    val fieldCode: String,
    val fieldName: String,
    val fieldType: String,
    val roiX: Double,
    val roiY: Double,
    val roiW: Double,
    val roiH: Double,
    val expectedText: String,
    val totalLength: Int,
    val qrConfigJson: String,
    val sortOrder: Int
)

@Entity(tableName = "inspection_records_v2")
data class RecordEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val clientUuid: String,
    val templateId: Int,
    val templateName: String,
    val productModel: String,
    val checkObject: String,
    val productionLine: String,
    val shift: String,
    val operatorName: String,
    val inspectTime: String,
    val inspectTimeMs: Long,
    val overallResult: String,
    val qrRawValues: String,
    val detailsJson: String,
    val localImagePath: String,
    val thumbnailPath: String,
    val syncStatus: String // PENDING | SYNCED
)
