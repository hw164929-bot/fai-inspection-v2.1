package com.guochuang.fai.ui

import android.content.Intent
import android.graphics.BitmapFactory
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.guochuang.fai.FaiApp
import com.guochuang.fai.R
import com.guochuang.fai.data.local.RecordEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

class HistoryActivity : AppCompatActivity() {

    private lateinit var rv: RecyclerView
    private var allRecords: List<RecordEntity> = emptyList()
    private var filtered: List<RecordEntity> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_history)
        title = "历史首件记录"

        rv = findViewById(R.id.rvRecords)
        rv.layoutManager = LinearLayoutManager(this)

        findViewById<EditText>(R.id.etFilterKeyword).addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                applyFilter(s?.toString() ?: "")
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        findViewById<Button>(R.id.btnExportLocalCsv).setOnClickListener { exportAndShareCsv() }
        loadRecords()
    }

    private fun loadRecords() {
        lifecycleScope.launch {
            allRecords = withContext(Dispatchers.IO) { FaiApp.instance.db.recordDao().getAll() }
            applyFilter("")
        }
    }

    private fun applyFilter(kw: String) {
        val k = kw.trim()
        filtered = if (k.isEmpty()) allRecords else allRecords.filter {
            it.templateName.contains(k, true) || it.checkObject.contains(k, true) ||
                it.productionLine.contains(k, true) || it.shift.contains(k, true)
        }
        rv.adapter = object : RecyclerView.Adapter<RecVH>() {
            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecVH {
                val v = LayoutInflater.from(parent.context).inflate(R.layout.item_record, parent, false)
                return RecVH(v)
            }
            override fun getItemCount() = filtered.size
            override fun onBindViewHolder(holder: RecVH, position: Int) {
                val r = filtered[position]
                holder.tvTitle.text = "[${r.checkObject}] ${r.templateName} · ${r.productionLine}/${r.shift}"
                holder.tvSub.text = "${r.inspectTime} ｜ ${r.operatorName}"
                holder.tvStatus.text = r.overallResult
                val isOk = r.overallResult == "OK"
                holder.tvStatus.setTextColor(ContextCompat.getColor(this@HistoryActivity, if (isOk) R.color.status_ok else R.color.status_ng))
                holder.tvStatus.setBackgroundColor(ContextCompat.getColor(this@HistoryActivity, if (isOk) R.color.status_ok_bg else R.color.status_ng_bg))
                holder.tvSync.text = if (r.syncStatus == "SYNCED") "已同步" else "待补传"
                holder.tvSync.setTextColor(ContextCompat.getColor(this@HistoryActivity, if (r.syncStatus == "SYNCED") R.color.status_ok else R.color.status_warn))

                val thumb = File(r.thumbnailPath)
                if (thumb.exists()) holder.ivThumb.setImageBitmap(BitmapFactory.decodeFile(thumb.absolutePath))
                else holder.ivThumb.setImageDrawable(null)

                holder.itemView.setOnClickListener {
                    startActivity(Intent(this@HistoryActivity, ResultDetailActivity::class.java).putExtra("record_id", r.id))
                }
            }
        }
    }

    private fun exportAndShareCsv() {
        if (filtered.isEmpty()) {
            Toast.makeText(this, "暂无记录可导出", Toast.LENGTH_SHORT).show()
            return
        }
        val dir = File(filesDir, "exports").apply { mkdirs() }
        val file = File(dir, "FAI_v2_Export_${System.currentTimeMillis()}.csv")
        FileOutputStream(file).use { fos ->
            fos.write(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()))
            val text = buildString {
                appendLine("检验时间,模板/产品,型号,检查对象,产线,班次,检验员,综合判定,同步状态")
                for (r in filtered) {
                    appendLine("${r.inspectTime},${r.templateName},${r.productModel},${r.checkObject},${r.productionLine},${r.shift},${r.operatorName},${r.overallResult},${r.syncStatus}")
                }
            }
            fos.write(text.toByteArray(Charsets.UTF_8))
        }
        val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/csv"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(intent, "分享首件检验 CSV"))
    }

    private class RecVH(v: View) : RecyclerView.ViewHolder(v) {
        val ivThumb: ImageView = v.findViewById(R.id.ivThumb)
        val tvTitle: TextView = v.findViewById(R.id.tvRecTitle)
        val tvSub: TextView = v.findViewById(R.id.tvRecSub)
        val tvStatus: TextView = v.findViewById(R.id.tvRecStatus)
        val tvSync: TextView = v.findViewById(R.id.tvRecSync)
    }
}
