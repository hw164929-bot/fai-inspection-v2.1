package com.guochuang.fai.ui

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.guochuang.fai.FaiApp
import com.guochuang.fai.R
import com.guochuang.fai.data.local.TemplateEntity
import com.guochuang.fai.data.local.TemplateFieldEntity
import com.guochuang.fai.data.remote.ApiClient
import com.guochuang.fai.sync.SyncWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : AppCompatActivity() {

    private lateinit var tvSyncStatus: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        title = "首件检验系统 v2.0"

        val prefs = FaiApp.instance.prefs
        val roleCn = when (prefs.role) {
            "admin" -> "管理员"
            "engineer" -> "工艺工程师"
            else -> "产线操作员"
        }
        findViewById<TextView>(R.id.tvUserInfo).text = "${prefs.displayName}（$roleCn）"
        tvSyncStatus = findViewById(R.id.tvSyncStatus)

        val btnTpl = findViewById<Button>(R.id.btnManageTemplates)
        btnTpl.visibility = if (prefs.canManageTemplates()) View.VISIBLE else View.GONE

        findViewById<Button>(R.id.btnStartInspect).setOnClickListener {
            startActivity(Intent(this, InspectActivity::class.java))
        }
        btnTpl.setOnClickListener {
            startActivity(Intent(this, TemplatesActivity::class.java))
        }
        findViewById<Button>(R.id.btnHistory).setOnClickListener {
            startActivity(Intent(this, HistoryActivity::class.java))
        }
        findViewById<Button>(R.id.btnSyncTemplates).setOnClickListener { syncTemplatesFromServer() }
        findViewById<Button>(R.id.btnSyncNow).setOnClickListener { uploadPendingNow() }
        findViewById<Button>(R.id.btnLogout).setOnClickListener {
            prefs.clearSession()
            startActivity(Intent(this, LoginActivity::class.java).putExtra("force_login", true))
            finish()
        }
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
    }

    private fun refreshStatus() {
        lifecycleScope.launch {
            val pending = withContext(Dispatchers.IO) { FaiApp.instance.db.recordDao().countPending() }
            val tplCount = withContext(Dispatchers.IO) { FaiApp.instance.db.templateDao().getActiveTemplates().size }
            tvSyncStatus.text = "本地已缓存启用模板：$tplCount 个 ｜ 待补传记录：$pending 条"
        }
    }

    private fun syncTemplatesFromServer() {
        lifecycleScope.launch {
            try {
                val list = withContext(Dispatchers.IO) { ApiClient.fetchTemplates() }
                withContext(Dispatchers.IO) {
                    val dao = FaiApp.instance.db.templateDao()
                    dao.clearFields()
                    dao.clearTemplates()
                    dao.insertTemplates(list.map {
                        TemplateEntity(it.id, it.templateName, it.productModel, it.checkObject, it.description, it.refImagePath, it.isActive, it.updatedBy, it.updatedAt)
                    })
                    val fields = list.flatMap { t ->
                        t.fields.map { f ->
                            TemplateFieldEntity(0, t.id, f.fieldCode, f.fieldName, f.fieldType, f.roiX, f.roiY, f.roiW, f.roiH, f.expectedText, f.totalLength, f.qrConfigJson, f.sortOrder)
                        }
                    }
                    dao.insertFields(fields)
                }
                Toast.makeText(this@MainActivity, "已同步 ${list.size} 个模板", Toast.LENGTH_SHORT).show()
                refreshStatus()
            } catch (e: Exception) {
                Toast.makeText(this@MainActivity, "同步失败(可能离线): ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun uploadPendingNow() {
        SyncWorker.triggerNow(this)
        lifecycleScope.launch {
            val dao = FaiApp.instance.db.recordDao()
            var ok = 0
            var fail = 0
            withContext(Dispatchers.IO) {
                for (rec in dao.getPending()) {
                    try {
                        ApiClient.uploadRecord(rec)
                        dao.markSynced(rec.id)
                        ok++
                    } catch (_: Exception) {
                        fail++
                    }
                }
                SyncWorker.cleanupSyncedOlderThan7Days()
            }
            Toast.makeText(this@MainActivity, "补传完成：成功 $ok 条，失败 $fail 条（已自动清理7天前已上传记录）", Toast.LENGTH_LONG).show()
            refreshStatus()
        }
    }
}
