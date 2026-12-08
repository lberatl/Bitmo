package com.bitmo

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/**
 * Hands the PC program to a computer straight from the phone: a tiny read-only web server (only while the user has it
 * switched on) that serves the files bundled in assets/pc. Works over Wi-Fi or a USB cable with USB tethering on.
 * Windows never runs anything from a connected phone by itself, so the user downloads and double-clicks the program once.
 */
class PcShare(private val listFiles: () -> List<String>, private val open: (String) -> InputStream, private val port: Int = PORT) {
    constructor(ctx: Context) : this({ ctx.assets.list(DIR)?.sorted() ?: emptyList() }, { ctx.assets.open("$DIR/$it") })

    val running = MutableStateFlow(false)
    @Volatile private var server: ServerSocket? = null

    /** Files bundled in this build (the CI build puts BitmoCompanion.exe here). */
    val files: List<String> by lazy { runCatching { listFiles() }.getOrDefault(emptyList()) }

    fun start(): Boolean {
        if (server != null) return true
        val ss = try { ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(port)) } } catch (e: IOException) { return false }
        server = ss; running.value = true
        thread(isDaemon = true, name = "pc-share") {
            while (!ss.isClosed) {
                val c = try { ss.accept() } catch (e: IOException) { break }
                thread(isDaemon = true, name = "pc-share-client") { runCatching { serve(c) }; runCatching { c.close() } }
            }
        }
        return true
    }

    fun stop() { runCatching { server?.close() }; server = null; running.value = false }

    /** http://<ip>:PORT for every active IPv4 interface (Wi-Fi, USB tethering, hotspot). */
    fun urls(): List<String> = runCatching {
        NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }.filterIsInstance<Inet4Address>().map { "http://${it.hostAddress}:$port" }
    }.getOrDefault(emptyList())

    private fun serve(s: Socket) {
        s.soTimeout = 8000
        val input = s.getInputStream().bufferedReader(Charsets.ISO_8859_1)
        val request = input.readLine() ?: return
        while (true) { val h = input.readLine() ?: break; if (h.isEmpty()) break }   // ignore headers
        val parts = request.split(' ')
        val path = parts.getOrNull(1)?.substringBefore('?') ?: "/"
        val out = s.getOutputStream()
        if (parts.firstOrNull() != "GET") return respond(out, 405, "text/plain", "Method not allowed".toByteArray())
        if (path == "/") return respond(out, 200, "text/html; charset=utf-8", page().toByteArray())
        val name = path.removePrefix("/")
        if (name !in files) return respond(out, 404, "text/plain", "Not found".toByteArray())   // only bundled files, no paths
        val bytes = open(name).use { it.readBytes() }
        respond(out, 200, "application/octet-stream", bytes, "Content-Disposition: attachment; filename=\"$name\"\r\n")
    }

    private fun respond(out: OutputStream, code: Int, type: String, body: ByteArray, extra: String = "") {
        val status = when (code) { 200 -> "OK"; 404 -> "Not Found"; else -> "Method Not Allowed" }
        out.write(("HTTP/1.1 $code $status\r\nContent-Type: $type\r\nContent-Length: ${body.size}\r\n$extra" +
            "Cache-Control: no-store\r\nConnection: close\r\n\r\n").toByteArray(Charsets.ISO_8859_1))
        out.write(body); out.flush()
    }

    private fun page(): String {
        val links = files.joinToString("") { "<li><a href=\"/$it\">$it</a></li>" }
        return """<!doctype html><html><head><meta charset="utf-8"><title>Bitmo PC program</title>
<style>body{font-family:Segoe UI,sans-serif;background:#071433;color:#fff;max-width:640px;margin:40px auto;line-height:1.6}
a{color:#9cc8ff;font-size:20px}li{margin:6px 0}small{opacity:.7}</style></head><body>
<h1>Bitmo PC program</h1><ol>
<li>Download: <ul>${links.ifEmpty { "<li>This build of the app has no PC program bundled.</li>" }}</ul></li>
<li>Run <b>BitmoCompanion.exe</b>. Windows may say it is from an unknown publisher: <i>More info → Run anyway</i>.</li>
<li>The first time it asks for the <b>ViGEmBus</b> driver (one-time install, needed for the virtual Xbox pad).</li>
<li>USB cable: run <b>open-firewall.bat</b> once as administrator, then on the phone pick <i>Wi-Fi or USB cable</i> and tap <i>Find PC</i>.</li>
</ol><small>Served by the Bitmo app on your phone. Switch sharing off in the app when you are done.</small></body></html>"""
    }

    companion object { const val PORT = 8080; private const val DIR = "pc" }
}
