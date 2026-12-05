package com.guochuang.fai.data.model

import com.google.gson.annotations.SerializedName

data class LoginResponse(
    val token: String,
    @SerializedName("user_id") val userId: Int,
    val username: String,
    @SerializedName("display_name") val displayName: String,
    val role: String
)

data class TemplateFieldDto(
    val id: Int = 0,
    @SerializedName("field_code") val fieldCode: String = "",
    @SerializedName("field_name") val fieldName: String = "",
    @SerializedName("field_type") val fieldType: String = "fixed",
    @SerializedName("roi_x") val roiX: Double = 0.0,
    @SerializedName("roi_y") val roiY: Double = 0.0,
    @SerializedName("roi_w") val roiW: Double = 0.0,
    @SerializedName("roi_h") val roiH: Double = 0.0,
    @SerializedName("expected_text") val expectedText: String = "",
    @SerializedName("total_length") val totalLength: Int = 0,
    @SerializedName("qr_config_json") val qrConfigJson: String = "{}",
    @SerializedName("sort_order") val sortOrder: Int = 0
)

data class TemplateDto(
    val id: Int = 0,
    @SerializedName("template_name") val templateName: String,
    @SerializedName("product_model") val productModel: String = "",
    @SerializedName("check_object") val checkObject: String = "铭牌",
    val description: String = "",
    @SerializedName("ref_image_path") val refImagePath: String = "",
    @SerializedName("is_active") val isActive: Boolean = true,
    @SerializedName("updated_by") val updatedBy: String = "",
    @SerializedName("updated_at") val updatedAt: String = "",
    val fields: List<TemplateFieldDto> = emptyList()
)

data class QrRuleConfig(
    @SerializedName("qr_category") val qrCategory: String = "gb_24",
    @SerializedName("bind_target_code") val bindTargetCode: String = "",
    @SerializedName("match_plain_exact") val matchPlainExact: Boolean = false,
    @SerializedName("serial_date_start") val serialDateStart: Int = 1,
    @SerializedName("serial_date_len") val serialDateLen: Int = 8,
    @SerializedName("serial_seq_start") val serialSeqStart: Int = 9,
    @SerializedName("serial_seq_len") val serialSeqLen: Int = 4,
    @SerializedName("custom_date_format") val customDateFormat: String = "",
    @SerializedName("custom_date_start") val customDateStart: Int = 0,
    @SerializedName("custom_seq_start") val customSeqStart: Int = 0,
    @SerializedName("custom_seq_len") val customSeqLen: Int = 0
)

data class CheckItemResult(
    @SerializedName("field_code") val fieldCode: String,
    @SerializedName("field_name") val fieldName: String,
    @SerializedName("field_type") val fieldType: String,
    @SerializedName("expected_text") val expectedText: String,
    @SerializedName("expected_length") val expectedLength: Int,
    @SerializedName("matched_text") val matchedText: String,
    val passed: Boolean,
    val reason: String
)

data class MatchSummary(
    val overallResult: String,
    val details: List<CheckItemResult>
)
