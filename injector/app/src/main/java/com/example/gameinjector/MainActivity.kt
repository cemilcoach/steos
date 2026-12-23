package com.example.gameinjector

import android.app.AlertDialog
import android.content.pm.ApplicationInfo
import android.os.Bundle
import android.text.InputType
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {

    private lateinit var pkgInput: EditText
    private lateinit var fileInput: EditText
    private lateinit var keyInput: EditText
    private lateinit var typeSpinner: Spinner
    private lateinit var valueInput: EditText
    private lateinit var extraInput: EditText
    private lateinit var killCheck: CheckBox
    private lateinit var result: TextView

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun label(t: String) = TextView(this).apply {
        text = t
        textSize = 13f
        setPadding(0, dp(12), 0, 0)
    }

    private fun edit(h: String, t: String = "") = EditText(this).apply {
        hint = h
        setText(t)
        inputType = InputType.TYPE_CLASS_TEXT
    }

    private fun button(t: String, onClick: () -> Unit) = Button(this).apply {
        text = t
        setOnClickListener { onClick() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(32), dp(20), dp(24))
        }

        pkgInput = edit("com.examplegame.dt")
        fileInput = edit("boş = <paket>_preferences")
        keyInput = edit("anahtar", "last_step_count")
        typeSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_dropdown_item,
                PrefsEditor.TYPES
            )
        }
        valueInput = edit("örn. 150000")
        extraInput = EditText(this).apply {
            hint = "satır başına: anahtar=tür:değer\nörn. coins=int:5000"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 3
        }
        killCheck = CheckBox(this).apply {
            text = "Önce oyunu kapat (force-stop)"
            isChecked = true
        }
        result = TextView(this).apply {
            textSize = 14f
            setTextIsSelectable(true)
            setPadding(0, dp(12), 0, 0)
            text = "Root gerekir. Önce paket adını seç, 'Anahtarları göster' ile oyunun gerçek anahtarını bul."
        }

        root.addView(label("Paket adı"))
        root.addView(pkgInput)
        root.addView(button("Uygulama seç") { pickApp() })
        root.addView(label("Tercih dosyası (.xml olmadan)"))
        root.addView(fileInput)
        root.addView(button("Dosyaları listele") { pickFile() })
        root.addView(button("Anahtarları göster") { showKeys() })
        root.addView(label("Anahtar"))
        root.addView(keyInput)
        root.addView(label("Tür"))
        root.addView(typeSpinner)
        root.addView(label("Değer"))
        root.addView(valueInput)
        root.addView(label("Ek çiftler (isteğe bağlı)"))
        root.addView(extraInput)
        root.addView(killCheck)
        root.addView(button("Inject") { inject() })
        root.addView(button("Geçmiş") { showHistory() })
        root.addView(button("Son yedeği geri yükle") { restore() })
        root.addView(result)

        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun runBg(work: () -> String) {
        result.text = "Çalışıyor…"
        lifecycleScope.launch {
            val msg = withContext(Dispatchers.IO) {
                try { work() } catch (e: Exception) { "Hata: ${e.message}" }
            }
            result.text = msg
        }
    }

    private fun target(): Pair<String, String>? {
        val pkg = pkgInput.text.toString().trim()
        val file = PrefsEditor.cleanFile(pkg, fileInput.text.toString())
        val bad = PrefsEditor.validate(pkg, file)
        if (bad != null) {
            result.text = bad
            return null
        }
        return pkg to file
    }

    private fun pickApp() {
        val pm = packageManager
        val apps = pm.getInstalledApplications(0)
            .filter { (it.flags and ApplicationInfo.FLAG_SYSTEM) == 0 && it.packageName != packageName }
            .map { pm.getApplicationLabel(it).toString() to it.packageName }
            .sortedBy { it.first.lowercase() }
        if (apps.isEmpty()) {
            result.text = "Yüklü uygulama listesi alınamadı. Paket adını elle yaz."
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Uygulama seç")
            .setItems(apps.map { "${it.first}\n${it.second}" }.toTypedArray()) { _, i ->
                pkgInput.setText(apps[i].second)
            }
            .show()
    }

    private fun pickFile() {
        val pkg = pkgInput.text.toString().trim()
        val bad = PrefsEditor.validate(pkg, "x")
        if (bad != null) {
            result.text = bad
            return
        }
        result.text = "Çalışıyor…"
        lifecycleScope.launch {
            val res = withContext(Dispatchers.IO) {
                val e = PrefsEditor.checkRoot()
                if (e != null) e to null else null to PrefsEditor.listFiles(pkg)
            }
            val err = res.first
            val files = res.second
            when {
                err != null -> result.text = err
                files == null -> result.text = "shared_prefs klasörü okunamadı. Paket adı doğru mu?"
                files.isEmpty() -> result.text = "Klasörde .xml dosyası yok."
                else -> {
                    result.text = "${files.size} dosya bulundu."
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("Dosya seç")
                        .setItems(files.toTypedArray()) { _, i -> fileInput.setText(files[i]) }
                        .show()
                }
            }
        }
    }

    private fun showKeys() {
        val (pkg, file) = target() ?: return
        runBg { PrefsEditor.show(pkg, file) }
    }

    private fun inject() {
        val (pkg, file) = target() ?: return
        val key = keyInput.text.toString().trim()
        val type = typeSpinner.selectedItem as String
        val value = valueInput.text.toString().trim()
        if (key.isEmpty() || value.isEmpty()) {
            result.text = "Anahtar ve değer boş olamaz."
            return
        }
        val pairs = ArrayList<Pair3>()
        pairs.add(Pair3(key, type, value))
        for (line in extraInput.text.toString().lines()) {
            val s = line.trim()
            if (s.isEmpty()) continue
            val eq = s.indexOf('=')
            val colon = if (eq > 0) s.indexOf(':', eq + 1) else -1
            if (eq <= 0 || colon < 0) {
                result.text = "Hatalı satır: $s\nBiçim: anahtar=tür:değer"
                return
            }
            val t = s.substring(eq + 1, colon).trim()
            if (t !in PrefsEditor.TYPES) {
                result.text = "Bilinmeyen tür '$t' (${PrefsEditor.TYPES.joinToString()}): $s"
                return
            }
            pairs.add(Pair3(s.substring(0, eq).trim(), t, s.substring(colon + 1).trim()))
        }
        val kill = killCheck.isChecked
        runBg {
            val msg = PrefsEditor.inject(this, pkg, file, pairs, kill)
            if (msg.startsWith("✓")) pairs.forEach { addHistory(pkg, file, it) }
            msg
        }
    }

    private fun restore() {
        val (pkg, file) = target() ?: return
        val kill = killCheck.isChecked
        runBg { PrefsEditor.restore(this, pkg, file, kill) }
    }

    private fun history(): JSONArray = try {
        JSONArray(getSharedPreferences("history", MODE_PRIVATE).getString("items", "[]"))
    } catch (_: Exception) {
        JSONArray()
    }

    private fun addHistory(pkg: String, file: String, p: Pair3) {
        val old = history()
        val n = JSONArray()
        n.put(
            JSONObject().put("pkg", pkg).put("file", file).put("key", p.key)
                .put("type", p.type).put("value", p.value).put("time", System.currentTimeMillis())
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
            "${o.getString("key")} = ${o.getString("value")} (${o.getString("type")})\n" +
                "${o.getString("pkg")} · ${fmt.format(Date(o.getLong("time")))}"
        }
        AlertDialog.Builder(this)
            .setTitle("Geçmiş")
            .setItems(items) { _, i ->
                val o = h.getJSONObject(i)
                pkgInput.setText(o.getString("pkg"))
                fileInput.setText(o.getString("file"))
                keyInput.setText(o.getString("key"))
                valueInput.setText(o.getString("value"))
                typeSpinner.setSelection(PrefsEditor.TYPES.indexOf(o.getString("type")).coerceAtLeast(0))
            }
            .show()
    }
}
