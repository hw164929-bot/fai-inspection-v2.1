package com.guochuang.fai.ui

import android.app.AlertDialog
import android.graphics.Bitmap
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.guochuang.fai.FaiApp
import com.guochuang.fai.R
import com.guochuang.fai.data.local.TemplateEntity
import com.guochuang.fai.data.model.TemplateDto
import com.guochuang.fai.data.model.TemplateFieldDto
import com.guochuang.fai.data.remote.ApiClient
import com.guochuang.fai.engine.ImageUtils
import com.guochuang.fai.engine.OcrBoxItem
import com.guochuang.fai.engine.OcrQrProcessor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class TemplatesActivity : AppCompatActivity() {

    private lateinit var rv: RecyclerView
    private var list: List<TemplateEntity> = emptyList()

    private val pickSampleLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@registerForActivityResult
        lifecycleScope.launch {
            val bmp = withContext(Dispatchers.IO) { ImageUtils.loadOrientedBitmap(this@TemplatesActivity, uri, 2000) }
            if (bmp == null) return@launch
            val out = OcrQrProcessor.process(bmp)
            if (out.boxes.isEmpty()) {
                Toast.makeText(this@TemplatesActivity, "未识别到样图文字或二维码", Toast.LENGTH_SHORT).show()
                return@launch
            }
            val labels = out.boxes.mapIndexed { idx, b ->
                val tag = if (b.isQr) "[二维码]" else "[位置${idx + 1}]"
                "$tag ${b.text}"
            }.toTypedArray()
            val checked = BooleanArray(out.boxes.size) { true }
            AlertDialog.Builder(this@TemplatesActivity)
                .setTitle("已自动识别 ${out.boxes.size} 处位置（默认全选，可取消不需要的项）")
                .setMultiChoiceItems(labels, checked) { _, which, isChecked ->
                    checked[which] = isChecked
                }
                .setPositiveButton("下一步") { _, _ ->
                    val selected = out.boxes.filterIndexed { idx, _ -> checked[idx] }
                    showCreateDialog(bmp, selected)
                }
                .setNegativeButton("取消", null)
                .show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_templates)
        title = "样图OCR自动标框建模板"

        rv = findViewById(R.id.rvTemplates)
        rv.layoutManager = LinearLayoutManager(this)
        findViewById<Button>(R.id.btnImportSample).setOnClickListener { pickSampleLauncher.launch("image/*") }
        loadList()
    }

    private fun loadList() {
        lifecycleScope.launch {
            list = withContext(Dispatchers.IO) { FaiApp.instance.db.templateDao().getAllTemplates() }
            rv.adapter = object : RecyclerView.Adapter<TplVH>() {
                override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): TplVH {
                    val v = LayoutInflater.from(parent.context).inflate(R.layout.item_template, parent, false)
                    return TplVH(v)
                }
                override fun getItemCount() = list.size
                override fun onBindViewHolder(holder: TplVH, position: Int) {
                    val t = list[position]
                    holder.tvTitle.text = "${t.templateName} (${t.productModel})"
                    holder.tvSub.text = "对象：${t.checkObject} ｜ 状态：${if (t.isActive) "启用" else "停用"} ｜ 更新：${t.updatedAt}"
                }
            }
        }
    }

    private fun showCreateDialog(sampleBmp: Bitmap, selected: List<OcrBoxItem>) {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 20, 40, 10)
        }
        val etName = EditText(this).apply { hint = "模板名称（如 TD122动力电池铭牌）" }
        val etModel = EditText(this).apply { hint = "产品型号（如 332.8V50Ah）" }
        val etObj = EditText(this).apply { hint = "检查对象（如 铭牌 / 条码 / 箱贴）"; setText("铭牌") }
        layout.addView(etName)
        layout.addView(etModel)
        layout.addView(etObj)

        AlertDialog.Builder(this)
            .setTitle("推送带标号模板到电脑端（共 ${selected.size} 个位置）")
            .setView(layout)
            .setPositiveButton("上传参考图与标框") { _, _ ->
                val name = etName.text.toString().trim()
                val model = etModel.text.toString().trim()
                val obj = etObj.text.toString().trim().ifEmpty { "铭牌" }
                if (name.isEmpty()) return@setPositiveButton
                val fields = selected.mapIndexed { idx, b ->
                    val code = "F" + String.format("%02d", idx + 1)
                    TemplateFieldDto(
                        fieldCode = code,
                        fieldName = if (b.isQr) "位置${idx + 1}(二维码)" else "位置${idx + 1}",
                        fieldType = if (b.isQr) "binding" else "fixed",
                        roiX = b.roiX,
                        roiY = b.roiY,
                        roiW = b.roiW,
                        roiH = b.roiH,
                        expectedText = b.text,
                        totalLength = b.text.length,
                        qrConfigJson = if (b.isQr) "{\"qr_category\":\"gb_24\"}" else "{}",
                        sortOrder = idx + 1
                    )
                }
                lifecycleScope.launch {
                    try {
                        withContext(Dispatchers.IO) {
                            val tmpPath = ImageUtils.saveCompressedImage(this@TemplatesActivity, sampleBmp, "ref_${System.currentTimeMillis()}.jpg", 1600, 82)
                            val refPath = ApiClient.uploadRefImage(File(tmpPath))
                            ApiClient.saveTemplate(TemplateDto(0, name, model, obj, "手机OCR自动标框导入", refPath, true, "", "", fields))
                        }
                        Toast.makeText(this@TemplatesActivity, "已带参考图和所有位置框上传！请到电脑网页端微调规则", Toast.LENGTH_LONG).show()
                    } catch (e: Exception) {
                        Toast.makeText(this@TemplatesActivity, "上传失败: ${e.message}", Toast.LENGTH_LONG).show()
                    }
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private class TplVH(v: View) : RecyclerView.ViewHolder(v) {
        val tvTitle: TextView = v.findViewById(R.id.tvTplTitle)
        val tvSub: TextView = v.findViewById(R.id.tvTplSub)
    }
}
