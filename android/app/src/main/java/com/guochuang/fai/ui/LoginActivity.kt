package com.guochuang.fai.ui

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.guochuang.fai.FaiApp
import com.guochuang.fai.R
import com.guochuang.fai.data.remote.ApiClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class LoginActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = FaiApp.instance.prefs
        if (prefs.isLoggedIn() && !intent.getBooleanExtra("force_login", false)) {
            startActivity(Intent(this, MainActivity::class.java))
            finish()
            return
        }
        setContentView(R.layout.activity_login)
        title = "首件检验 v2.0 登录"

        val etUrl = findViewById<EditText>(R.id.etServerUrl)
        val etUser = findViewById<EditText>(R.id.etUsername)
        val etPass = findViewById<EditText>(R.id.etPassword)
        val btnLogin = findViewById<Button>(R.id.btnLogin)
        val btnOffline = findViewById<Button>(R.id.btnOfflineEnter)
        val tvStatus = findViewById<TextView>(R.id.tvLoginStatus)

        etUrl.setText(prefs.serverUrl)
        etUser.setText(prefs.username)
        btnOffline.visibility = if (prefs.isLoggedIn()) View.VISIBLE else View.GONE

        btnOffline.setOnClickListener {
            startActivity(Intent(this, MainActivity::class.java))
            finish()
        }

        btnLogin.setOnClickListener {
            val url = etUrl.text.toString().trim()
            val u = etUser.text.toString().trim()
            val p = etPass.text.toString()
            if (url.isEmpty() || u.isEmpty() || p.isEmpty()) {
                tvStatus.text = "请填写服务器地址、用户名和密码"
                return@setOnClickListener
            }
            tvStatus.text = "正在连接局域网服务器..."
            btnLogin.isEnabled = false
            lifecycleScope.launch {
                try {
                    val res = withContext(Dispatchers.IO) { ApiClient.login(url, u, p) }
                    prefs.serverUrl = url
                    prefs.token = res.token
                    prefs.username = res.username
                    prefs.displayName = res.displayName
                    prefs.role = res.role
                    startActivity(Intent(this@LoginActivity, MainActivity::class.java))
                    finish()
                } catch (e: Exception) {
                    tvStatus.text = e.message ?: "连接失败，请检查车间 Wi-Fi 与服务器地址"
                } finally {
                    btnLogin.isEnabled = true
                }
            }
        }
    }
}
