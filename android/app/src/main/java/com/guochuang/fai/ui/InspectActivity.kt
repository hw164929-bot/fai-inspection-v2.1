package com.guochuang.fai.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import com.google.gson.Gson
import com.guochuang.fai.FaiApp
import com.guochuang.fai.R
import com.guochuang.fai.data.local.RecordEntity
import com.guochuang.fai.data.local.TemplateEntity
import com.guochuang.fai.engine.ImageUtils
import com.guochuang.fai.engine.OcrQrProcessor
import com.guochuang.fai.engine.RuleMatcherV2
import com.guochuang.fai.sync.SyncWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

class InspectActivity : AppCompatActivity() {

    private lateinit var spCheckObject: Spinner
    private lateinit var spTemplate: Spinner
    private lateinit var etLine: EditText
    private lateinit var spShift: Spinner
    private lateinit var ivPreview: ImageView
    private lateinit var cropOverlay: CropOverlayView
    private lateinit var tvHint: TextView

    private var allTemplates: List<TemplateEntity> = emptyList()
    private var checkObjects: List<String> = emptyList()
    private var filteredTemplates: List<TemplateEntity> = emptyList()
    private var currentBitmap: Bitmap? = null
    private var cameraPhotoUri: Uri? = null
    private val shifts = listOf("白班", "夜班")

    private val cameraPermLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) launchCamera() else Toast.makeText(this, "需要相机权限", Toast.LENGTH_SHORT).show()
    }
    private val takePictureLauncher = registerForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val uri = cameraPhotoUri
        if (ok && uri != null) loadImageFromUri(uri)
    }
    private val pickImageLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) loadImageFromUri(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_inspect)
        title = "现场首件检验"

        spCheckObject = findViewById(R.id.spCheckObject)
        spTemplate = findViewById(R.id.spTemplate)
        etLine = findViewById(R.id.etProductionLine)
        spShift = findViewById(R.id.spShift)
        ivPreview = findViewById(R.id.ivPreview)
        cropOverlay = findViewById(R.id.cropOverlay)
        tvHint = findViewById(R.id.tvInspectHint)

        val prefs = FaiApp.instance.prefs
        etLine.setText(prefs.lastProductionLine)
        spShift.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, shifts)
        spShift.setSelection(shifts.indexOf(prefs.lastShift).coerceAtLeast(0))

        findViewById<Button>(R.id.btnTakePhoto).setOnClickListener {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                launchCamera()
            } else {
                cameraPermLauncher.launch(Manifest.permission.CAMERA)
            }
        }
        findViewById<Button>(R.id.btnPickPhoto).setOnClickListener { pickImageLauncher.launch("image/*") }
        findViewById<Button>(R.id.btnClearCrop).setOnClickListener { cropOverlay.clearSelection() }
        findViewById<Button>(R.id.btnRunInspect).setOnClickListener { runInspection() }

        loadTemplates()
    }

    private fun loadTemplates() {
        lifecycleScope.launch {
            allTemplates = withContext(Dispatchers.IO) { FaiApp.instance.db.templateDao().getActiveTemplates() }
            if (allTemplates.isEmpty()) {
                tvHint.text = "本地暂无启用模板，请先返回首页点击“同步最新模板”"
                return@launch
            }
            checkObjects = allTemplates.map { it.checkObject }.distinct()
            spCheckObject.adapter = ArrayAdapter(this@InspectActivity, android.R.layout.simple_spinner_dropdown_item, checkObjects)
            spCheckObject.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                    val obj = checkObjects[position]
                    filteredTemplates = allTemplates.filter { it.checkObject == obj }
                    spTemplate.adapter = ArrayAdapter(
                        this@InspectActivity,
                        android.R.layout.simple_spinner_dropdown_item,
                        filteredTemplates.map { "${it.templateName} (${it.productModel})" }
                    )
                }
                override fun onNothingSelected(parent: AdapterView<*>?) {}
            }
        }
    }

    private fun launchCamera() {
        val file = File(cacheDir, "capture_${System.currentTimeMillis()}.jpg")
        val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
        cameraPhotoUri = uri
        takePictureLauncher.launch(uri)
    }

    private fun loadImageFromUri(uri: Uri) {
        lifecycleScope.launch {
            val bmp = withContext(Dispatchers.IO) { ImageUtils.loadOrientedBitmap(this@InspectActivity, uri, 2000) }
            if (bmp == null) {
                Toast.makeText(this@InspectActivity, "加载图片失败", Toast.LENGTH_SHORT).show()
                return@launch
            }
            currentBitmap = bmp
            ivPreview.setImageBitmap(bmp)
            cropOverlay.clearSelection()
            tvHint.text = "图片已就绪，请点击“开始离线识别与首件校验”"
        }
    }

    private fun runInspection() {
        val bmp = currentBitmap
        if (bmp == null) {
            Toast.makeText(this, "请先拍照或选图", Toast.LENGTH_SHORT).show()
            return
        }
        if (filteredTemplates.isEmpty()) {
            Toast.makeText(this, "请先同步模板", Toast.LENGTH_SHORT).show()
            return
        }
        val tpl = filteredTemplates[spTemplate.selectedItemPosition]
        val line = etLine.text.toString().trim()
        val shift = shifts[spShift.selectedItemPosition]
        val prefs = FaiApp.instance.prefs
        prefs.lastProductionLine = line
        prefs.lastShift = shift

        tvHint.text = "正在离线识别文字与二维码并执行校验..."
        lifecycleScope.launch {
            try {
                val fields = withContext(Dispatchers.IO) {
                    FaiApp.instance.db.templateDao().getFieldsForTemplate(tpl.id)
                }
                val cropRect = cropOverlay.getNormalizedRect()
                val targetBmp = withContext(Dispatchers.Default) { ImageUtils.cropNormalized(bmp, cropRect) }
                val output = OcrQrProcessor.process(targetBmp)
                if (output.ocrLines.isEmpty() && output.qrCodes.isEmpty()) {
                    tvHint.text = "未识别到任何文字或二维码，请调整光照重新拍摄"
                    return@launch
                }

                val summary = RuleMatcherV2.evaluate(fields, output.ocrLines, output.qrCodes)
                val uuid = UUID.randomUUID().toString()
                val nowMs = System.currentTimeMillis()
                val nowStr = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(nowMs))

                val (imgPath, thumbPath) = withContext(Dispatchers.IO) {
                    val p1 = ImageUtils.saveCompressedImage(this@InspectActivity, bmp, "fai_${uuid.take(8)}.jpg", 1280, 75)
                    val p2 = ImageUtils.saveCompressedImage(this@InspectActivity, bmp, "thumb_${uuid.take(8)}.jpg", 200, 70)
                    p1 to p2
                }

                val gson = Gson()
                val rec = RecordEntity(
                    clientUuid = uuid,
                    templateId = tpl.id,
                    templateName = tpl.templateName,
                    productModel = tpl.productModel,
                    checkObject = tpl.checkObject,
                    productionLine = line,
                    shift = shift,
                    operatorName = prefs.displayName.ifBlank { prefs.username },
                    inspectTime = nowStr,
                    inspectTimeMs = nowMs,
                    overallResult = summary.overallResult,
                    qrRawValues = gson.toJson(output.qrCodes),
                    detailsJson = gson.toJson(summary.details),
                    localImagePath = imgPath,
                    thumbnailPath = thumbPath,
                    syncStatus = "PENDING"
                )
                val newId = withContext(Dispatchers.IO) { FaiApp.instance.db.recordDao().insert(rec) }
                SyncWorker.triggerNow(this@InspectActivity)

                startActivity(Intent(this@InspectActivity, ResultDetailActivity::class.java).putExtra("record_id", newId))
                tvHint.text = "校验完成：${summary.overallResult}（已存档并加入自动补传）"
            } catch (e: Exception) {
                tvHint.text = "识别出错: ${e.message}"
            }
        }
    }
}
