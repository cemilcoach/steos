package com.example.gameinjector

import java.io.ByteArrayOutputStream

/** Root (su) ile tek bir kabuk komutu çalıştırır. */
object Su {
    class Result(val code: Int, val out: String, val err: String)

    fun run(script: String, input: ByteArray? = null, timeoutMs: Long = 20_000L): Result {
        val p = try {
            Runtime.getRuntime().exec(arrayOf("su", "-c", script))
        } catch (e: Exception) {
            return Result(-1, "", "su bulunamadı: ${e.message}")
        }
        val errBuf = ByteArrayOutputStream()
        val errT = Thread {
            try { p.errorStream.copyTo(errBuf) } catch (_: Exception) {}
        }
        errT.isDaemon = true
        errT.start()
        val killer = Thread {
            try {
                Thread.sleep(timeoutMs)
                p.destroy()
            } catch (_: InterruptedException) {}
        }
        killer.isDaemon = true
        killer.start()
        try {
            if (input != null) p.outputStream.write(input)
            p.outputStream.close()
        } catch (_: Exception) {}
        val out = try { p.inputStream.readBytes() } catch (_: Exception) { ByteArray(0) }
        val code = try { p.waitFor() } catch (_: Exception) { -1 }
        killer.interrupt()
        errT.join(1000)
        return Result(code, String(out, Charsets.UTF_8), String(errBuf.toByteArray(), Charsets.UTF_8))
    }
}
