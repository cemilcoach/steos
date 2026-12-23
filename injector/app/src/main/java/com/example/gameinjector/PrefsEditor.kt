package com.example.gameinjector

import android.content.Context
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import java.io.File
import java.io.StringReader
import java.io.StringWriter
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult

class Pair3(val key: String, val type: String, val value: String)
class Entry(val type: String, val key: String, val value: String)

/** Başka bir uygulamanın shared_prefs XML dosyasını root ile okur ve düzenler. */
object PrefsEditor {
    val TYPES = listOf("int", "long", "float", "boolean", "string")
    private val pkgRe = Regex("^[A-Za-z0-9._]+$")
    private val fileRe = Regex("^[A-Za-z0-9._-]+$")

    private fun dir(pkg: String) = "/data/data/$pkg/shared_prefs"

    fun cleanFile(pkg: String, raw: String): String {
        val s = raw.trim().removeSuffix(".xml")
        return if (s.isEmpty()) "${pkg}_preferences" else s
    }

    fun validate(pkg: String, file: String): String? {
        if (!pkgRe.matches(pkg)) return "Geçersiz paket adı."
        if (!fileRe.matches(file)) return "Geçersiz dosya adı."
        return null
    }

    fun checkRoot(): String? {
        val r = Su.run("id")
        return if (r.code == 0 && r.out.contains("uid=0")) null
        else "Root yok ya da reddedildi. ${r.err.trim()}".trim()
    }

    fun listFiles(pkg: String): List<String>? {
        val r = Su.run("ls '${dir(pkg)}'")
        if (r.code != 0) return null
        return r.out.lines().map { it.trim() }.filter { it.endsWith(".xml") }.map { it.removeSuffix(".xml") }
    }

    private fun newDoc(): Document {
        val d = DocumentBuilderFactory.newInstance().newDocumentBuilder().newDocument()
        d.appendChild(d.createElement("map"))
        return d
    }

    private fun parse(xml: String): Document? = try {
        val d = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(InputSource(StringReader(xml)))
        if (d.documentElement.tagName == "map") d else null
    } catch (_: Exception) {
        null
    }

    private fun serialize(doc: Document): String {
        doc.xmlStandalone = true
        val t = TransformerFactory.newInstance().newTransformer()
        t.setOutputProperty("encoding", "utf-8")
        val w = StringWriter()
        t.transform(DOMSource(doc), StreamResult(w))
        return w.toString()
    }

    class Loaded(val doc: Document?, val raw: String?, val error: String?)

    fun load(pkg: String, file: String): Loaded {
        val d = Su.run("[ -d '${dir(pkg)}' ] && echo D")
        if (!d.out.contains("D")) {
            return Loaded(null, null, "shared_prefs klasörü yok: ${dir(pkg)}\nPaket adı doğru mu, oyunu en az bir kez açtın mı?")
        }
        val e = Su.run("[ -f '${dir(pkg)}/$file.xml' ] && echo F")
        if (!e.out.contains("F")) return Loaded(newDoc(), null, null)
        val r = Su.run("cat '${dir(pkg)}/$file.xml'")
        if (r.code != 0) return Loaded(null, null, "Dosya okunamadı: ${r.err.trim()}")
        val doc = parse(r.out)
            ?: return Loaded(null, r.out, "Bu dosya geçerli bir SharedPreferences XML'i değil (DataStore/protobuf olabilir).")
        return Loaded(doc, r.out, null)
    }

    fun entries(doc: Document): List<Entry> {
        val out = ArrayList<Entry>()
        val kids = doc.documentElement.childNodes
        for (i in 0 until kids.length) {
            val n = kids.item(i)
            if (n !is Element) continue
            val v = if (n.hasAttribute("value")) n.getAttribute("value") else n.textContent
            out.add(Entry(n.tagName, n.getAttribute("name"), v))
        }
        return out
    }

    fun normalize(type: String, raw: String): String = when (type) {
        "int" -> raw.toInt().toString()
        "long" -> raw.toLong().toString()
        "float" -> raw.toFloat().toString()
        "boolean" -> {
            val s = raw.lowercase()
            if (s != "true" && s != "false") throw IllegalArgumentException("boolean için true/false yaz.")
            s
        }
        "string" -> raw
        else -> throw IllegalArgumentException("Bilinmeyen tür: $type")
    }

    private fun put(doc: Document, p: Pair3) {
        val root = doc.documentElement
        val kids = root.childNodes
        val rm = ArrayList<Node>()
        for (i in 0 until kids.length) {
            val n = kids.item(i)
            if (n is Element && n.getAttribute("name") == p.key) rm.add(n)
        }
        rm.forEach { root.removeChild(it) }
        val el = doc.createElement(p.type)
        el.setAttribute("name", p.key)
        if (p.type == "string") el.appendChild(doc.createTextNode(p.value)) else el.setAttribute("value", p.value)
        root.appendChild(el)
    }

    private fun backup(ctx: Context, pkg: String, file: String, raw: String) {
        val d = File(ctx.filesDir, "backups")
        d.mkdirs()
        File(d, "${pkg}__${file}__${System.currentTimeMillis()}.xml").writeText(raw, Charsets.UTF_8)
    }

    /** Metni hedef dosyaya yazar. Dosyanın sahibi/izni korunur, yoksa uygulamanın UID'i verilir. */
    private fun write(pkg: String, file: String, text: String, kill: Boolean): String? {
        val f = "${dir(pkg)}/$file.xml"
        val sb = StringBuilder()
        if (kill) sb.append("am force-stop $pkg; ")
        sb.append("U=\$(stat -c %u /data/data/$pkg 2>/dev/null); ")
        sb.append("cat > '$f' || exit 3; ")
        sb.append("if [ -n \"\$U\" ]; then chown \$U:\$U '$f'; fi; ")
        sb.append("chmod 660 '$f'; restorecon '$f' 2>/dev/null; echo OK")
        val r = Su.run(sb.toString(), text.toByteArray(Charsets.UTF_8))
        return if (r.code == 0 && r.out.contains("OK")) null else "Yazılamadı: ${r.err.trim()} (kod ${r.code})"
    }

    fun inject(ctx: Context, pkg: String, file: String, pairs: List<Pair3>, kill: Boolean): String {
        val norm = try {
            pairs.map { Pair3(it.key, it.type, normalize(it.type, it.value)) }
        } catch (e: Exception) {
            return "Değer türle uyuşmuyor: ${e.message}"
        }
        checkRoot()?.let { return it }
        val l = load(pkg, file)
        if (l.error != null) return l.error
        val doc = l.doc!!
        if (l.raw != null) backup(ctx, pkg, file, l.raw)
        norm.forEach { put(doc, it) }
        write(pkg, file, serialize(doc), kill)?.let { return it }
        val back = load(pkg, file)
        val ok = back.doc != null && norm.all { p ->
            entries(back.doc).any { it.key == p.key && it.type == p.type && it.value == p.value }
        }
        val note = if (l.raw == null) "\nNot: dosya yoktu, yeni oluşturuldu. Oyun farklı bir dosya kullanıyor olabilir." else ""
        return if (ok) "✓ Yazıldı ve doğrulandı (${norm.size} değer). Oyunu kapatıp yeniden aç.$note"
        else "Yazıldı ama doğrulanamadı. Dosyayı 'Anahtarları göster' ile kontrol et."
    }

    fun show(pkg: String, file: String): String {
        checkRoot()?.let { return it }
        val l = load(pkg, file)
        if (l.error != null) return l.error
        if (l.raw == null) return "Bu dosya henüz yok. Inject yaparsan yeni oluşturulur."
        val list = entries(l.doc!!)
        if (list.isEmpty()) return "Dosya boş."
        return list.take(300).joinToString("\n") { "[${it.type}] ${it.key} = ${it.value}" }
    }

    fun restore(ctx: Context, pkg: String, file: String, kill: Boolean): String {
        checkRoot()?.let { return it }
        val prefix = "${pkg}__${file}__"
        val last = File(ctx.filesDir, "backups").listFiles()
            ?.filter { it.name.startsWith(prefix) }?.maxByOrNull { it.name }
            ?: return "Bu uygulama/dosya için yedek yok."
        return write(pkg, file, last.readText(Charsets.UTF_8), kill) ?: "✓ Son yedek geri yüklendi."
    }
}
