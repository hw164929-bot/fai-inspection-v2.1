package com.guochuang.fai.ui

import android.graphics.BitmapFactory
import android.os.Bundle
import android.view.LayoutInflater
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.guochuang.fai.FaiApp
import com.guochuang.fai.R
import com.guochuang.fai.data.model.CheckItemResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class ResultDetailActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_result_detail)
        title = "首件检验详情"

        val id = intent.getLongExtra("record_id", -1L)
        if (id <= 0L) return

        lifecycleScope.launch {
            val rec = withContext(Dispatchers.IO) { FaiApp.instance.db.recordDao().getById(id) } ?: return@launch
            val tvBanner = findViewById<TextView>(R.id.tvOverallBanner)
            val isOk = rec.overallResult == "OK"
            tvBanner.text = if (isOk) "首件合格 · OK" else "首件异常 · NG"
            tvBanner.setTextColor(ContextCompat.getColor(this@ResultDetailActivity, if (isOk) R.color.status_ok else R.color.status_ng))
            tvBanner.setBackgroundColor(ContextCompat.getColor(this@ResultDetailActivity, if (isOk) R.color.status_ok_bg else R.color.status_ng_bg))

            val syncText = if (rec.syncStatus == "SYNCED") "已同步至服务器(本地保留7天)" else "待联网自动补传"
            findViewById<TextView>(R.id.tvMetaInfo).text = buildString {
                appendLine("模板/产品：${rec.templateName} (${rec.productModel})")
                appendLine("检查对象：${rec.checkObject}   产线/班次：${rec.productionLine} / ${rec.shift}")
                appendLine("检验员：${rec.operatorName}   时间：${rec.inspectTime}")
                appendLine("识别二维码：${rec.qrRawValues}")
                append("同步状态：$syncText")
            }

            val imgFile = File(rec.localImagePath)
            if (imgFile.exists()) {
                findViewById<ImageView>(R.id.ivResultPhoto).setImageBitmap(BitmapFactory.decodeFile(imgFile.absolutePath))
            }

            val container = findViewById<LinearLayout>(R.id.llCheckDetails)
            container.removeAllViews()
            val listType = object : TypeToken<List<CheckItemResult>>() {}.type
            val items: List<CheckItemResult> = try {
                Gson().fromJson(rec.detailsJson, listType)
            } catch (_: Exception) {
                emptyList()
            }
            val inflater = LayoutInflater.from(this@ResultDetailActivity)
            for (item in items) {
                val card = inflater.inflate(R.layout.item_check_detail, container, false)
                val header = card.findViewById<TextView>(R.id.tvDetailHeader)
                val body = card.findViewById<TextView>(R.id.tvDetailBody)
                val tag = if (item.passed) "OK" else "NG"
                header.text = "[$tag] ${item.fieldCode} ${item.fieldName} (${item.fieldType})"
                header.setTextColor(ContextCompat.getColor(this@ResultDetailActivity, if (item.passed) R.color.status_ok else R.color.status_ng))
                val matchedVal = item.matchedText.ifEmpty { "无" }
                body.text = buildString {
                    appendLine("预期: ${item.expectedText} (长度:${item.expectedLength}) ｜ 实测: $matchedVal")
                    append("结论: ${item.reason}")
                }
                container.addView(card)
            }
        }
    }
}
