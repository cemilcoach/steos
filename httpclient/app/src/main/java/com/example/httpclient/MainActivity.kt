package com.example.httpclient

import android.app.AlertDialog
import android.os.Bundle
import android.text.InputType
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.net.ssl.HttpsURLConnection

class MainActivity : ComponentActivity() {

    private lateinit var urlInput: EditText
    private lateinit var methodSpinner: Spinner
    private lateinit var headersInput: EditText
    private lateinit var bodyInput: EditText
    private lateinit var result: TextView

    private val methods = listOf("POST", "GET", "PUT", "PATCH", "DELETE")

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun label(t: String) = TextView(this).apply {
        text = t
        textSize = 13f
        setPadding(0, dp(12), 0, 0)
    }

    private fun edit(h: String, multiline: Boolean = false) = EditText(this).apply {
        hint = h
        if (multiline) {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 3
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(32), dp(20), dp(24))
        }

        urlInput = edit("https://ornek.com/api/kayit")
        methodSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, methods)
        }
        headersInput = edit("satır başına: Anahtar: Değer\nörn. Content-Type: application/json", true)
        bodyInput = edit("gönderilecek gövde (örn. JSON veya form verisi)", true)
        result = TextView(this).apply {
            textSize = 13f
            setTextIsSelectable(true)
            setPadding(0, dp(12), 0, 0)
            text = "URL ve gövdeyi yazıp Gönder'e bas."
        }

        root.addView(label("Adres (URL)"))
        root.addView(urlInput)
        root.addView(label("Yöntem"))
        root.addView(methodSpinner)
        root.addView(label("Başlıklar (isteğe bağlı)"))
        root.addView(headersInput)
        root.addView(label("Gövde"))
        root.addView(bodyInput)
        root.addView(Button(this).apply {
            text = "Gönder"
            setOnClickListener { send() }
        })
        root.addView(Button(this).apply {
            text = "Geçmiş"
            setOnClickListener { showHistory() }
        })
        root.addView(result)

        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun parseHeaders(raw: String): List<Pair<String, String>> =
        raw.lines().mapNotNull { line ->
            val s = line.trim()
            if (s.isEmpty()) return@mapNotNull null
            val i = s.indexOf(':')
            if (i <= 0) null else s.substring(0, i).trim() to s.substring(i + 1).trim()
        }

    private fun send() {
        val urlStr = urlInput.text.toString().trim()
        if (urlStr.isEmpty()) {
            result.text = "Adres boş olamaz."
            return
        }
        val method = methodSpinner.selectedItem as String
        val headers = parseHeaders(headersInput.text.toString())
        val body = bodyInput.text.toString()
        result.text = "Gönderiliyor…"
        lifecycleScope.launch {
            val out = withContext(Dispatchers.IO) { doRequest(urlStr, method, headers, body) }
            result.text = out
            if (!out.startsWith("Hata:")) addHistory(urlStr, method, headers, body)
        }
    }

    private fun doRequest(urlStr: String, method: String, headers: List<Pair<String, String>>, body: String): String {
        return try {
            val url = URL(urlStr)
            val conn = url.openConnection() as HttpURLConnection
            conn.requestMethod = method
            conn.connectTimeout = 15_000
            conn.readTimeout = 15_000
            if (conn is HttpsURLConnection) { /* sistem varsayılan SSL yeterli */ }
            val hasExplicitContentType = headers.any { it.first.equals("Content-Type", true) }
            headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
            val sendBody = method != "GET" && method != "DELETE" && body.isNotEmpty()
            if (sendBody) {
                if (!hasExplicitContentType) conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                conn.doOutput = true
                OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(body) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.let { BufferedReader(InputStreamReader(it, Charsets.UTF_8)).readText() } ?: ""
            val respHeaders = conn.headerFields.entries
                .filter { it.key != null }
                .joinToString("\n") { "${it.key}: ${it.value.joinToString(", ")}" }
            "Durum: $code ${conn.responseMessage ?: ""}\n\n$respHeaders\n\n$text".trim()
        } catch (e: Exception) {
            "Hata: ${e.javaClass.simpleName}: ${e.message}"
        }
    }

    private fun history(): JSONArray = try {
        JSONArray(getSharedPreferences("history", MODE_PRIVATE).getString("items", "[]"))
    } catch (_: Exception) {
        JSONArray()
    }

    private fun addHistory(url: String, method: String, headers: List<Pair<String, String>>, body: String) {
        val old = history()
        val n = JSONArray()
        n.put(
            JSONObject()
                .put("url", url).put("method", method)
                .put("headers", headers.joinToString("\n") { "${it.first}: ${it.second}" })
                .put("body", body).put("time", System.currentTimeMillis())
        )
        for (i in 0 until minOf(old.length(), 49)) n.put(old.get(i))
        getSharedPreferences("history", MODE_PRIVATE).edit().putString("items", n.toString()).apply()
    }

    private fun showHistory() {
        val h = history()
        if (h.length() == 0) {
            result.text = "Geçmiş boş."
            return
        }
        val fmt = SimpleDateFormat("dd.MM HH:mm", Locale.getDefault())
        val items = Array(h.length()) { i ->
            val o = h.getJSONObject(i)
            "${o.getString("method")} ${o.getString("url")}\n${fmt.format(Date(o.getLong("time")))}"
        }
        AlertDialog.Builder(this)
            .setTitle("Geçmiş")
            .setItems(items) { _, i ->
                val o = h.getJSONObject(i)
                urlInput.setText(o.getString("url"))
                headersInput.setText(o.getString("headers"))
                bodyInput.setText(o.getString("body"))
                val idx = methods.indexOf(o.getString("method")).coerceAtLeast(0)
                methodSpinner.setSelection(idx)
            }
            .show()
    }
}
