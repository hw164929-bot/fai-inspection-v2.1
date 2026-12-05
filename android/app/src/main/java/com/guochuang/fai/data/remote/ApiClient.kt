package com.guochuang.fai.data.remote

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.guochuang.fai.FaiApp
import com.guochuang.fai.data.local.RecordEntity
import com.guochuang.fai.data.model.LoginResponse
import com.guochuang.fai.data.model.TemplateDto
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

object ApiClient {
    private val gson = Gson()
    private val jsonType = "application/json; charset=utf-8".toMediaType()
    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .build()

    private fun baseUrl(): String = FaiApp.instance.prefs.serverUrl.trimEnd('/')
    private fun authHeader(): String = "Bearer " + FaiApp.instance.prefs.token

    fun login(serverUrl: String, username: String, password: String): LoginResponse {
        val body = gson.toJson(mapOf("username" to username, "password" to password)).toRequestBody(jsonType)
        val req = Request.Builder().url(serverUrl.trimEnd('/') + "/api/login").post(body).build()
        client.newCall(req).execute().use { resp ->
            val text = resp.body?.string() ?: ""
            if (!resp.isSuccessful) throw IOException("登录失败(${resp.code}): $text")
            return gson.fromJson(text, LoginResponse::class.java)
        }
    }

    fun fetchTemplates(): List<TemplateDto> {
        val req = Request.Builder()
            .url(baseUrl() + "/api/templates")
            .header("Authorization", authHeader())
            .get().build()
        client.newCall(req).execute().use { resp ->
            val text = resp.body?.string() ?: "[]"
            if (!resp.isSuccessful) throw IOException("拉取模板失败(${resp.code}): $text")
            val type = object : TypeToken<List<TemplateDto>>() {}.type
            return gson.fromJson(text, type)
        }
    }

    fun uploadRefImage(imgFile: File): String {
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("image", imgFile.name, imgFile.asRequestBody("image/jpeg".toMediaType()))
            .build()
        val req = Request.Builder()
            .url(baseUrl() + "/api/templates/upload-ref")
            .header("Authorization", authHeader())
            .post(body).build()
        client.newCall(req).execute().use { resp ->
            val text = resp.body?.string() ?: "{}"
            if (!resp.isSuccessful) throw IOException("上传参考图失败(${resp.code}): $text")
            val mapType = object : TypeToken<Map<String, String>>() {}.type
            val map: Map<String, String> = gson.fromJson(text, mapType)
            return map["ref_image_path"] ?: ""
        }
    }

    fun saveTemplate(tpl: TemplateDto) {
        val body = gson.toJson(tpl).toRequestBody(jsonType)
        val req = Request.Builder()
            .url(baseUrl() + "/api/templates")
            .header("Authorization", authHeader())
            .post(body).build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("保存模板失败(${resp.code}): ${resp.body?.string()}")
        }
    }

    fun uploadRecord(record: RecordEntity) {
        val builder = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("client_uuid", record.clientUuid)
            .addFormDataPart("template_id", record.templateId.toString())
            .addFormDataPart("template_name", record.templateName)
            .addFormDataPart("product_model", record.productModel)
            .addFormDataPart("check_object", record.checkObject)
            .addFormDataPart("production_line", record.productionLine)
            .addFormDataPart("shift", record.shift)
            .addFormDataPart("operator_name", record.operatorName)
            .addFormDataPart("inspect_time", record.inspectTime)
            .addFormDataPart("overall_result", record.overallResult)
            .addFormDataPart("qr_raw_values", record.qrRawValues)
            .addFormDataPart("details_json", record.detailsJson)

        val imgFile = File(record.localImagePath)
        if (imgFile.exists()) {
            builder.addFormDataPart("image", imgFile.name, imgFile.asRequestBody("image/jpeg".toMediaType()))
        }
        val req = Request.Builder()
            .url(baseUrl() + "/api/records")
            .header("Authorization", authHeader())
            .post(builder.build()).build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("上传失败(${resp.code}): ${resp.body?.string()}")
        }
    }
}
