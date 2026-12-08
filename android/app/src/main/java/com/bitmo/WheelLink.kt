package com.bitmo

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.os.SystemClock
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

/**
 * Link to the PC companion, two transports, same frames (see companion-rs/src/protocol.rs):
 *  - NETWORK: UDP. Works over Wi-Fi and over USB tethering (the cable just becomes a network).
 *  - BLUETOOTH: RFCOMM/SPP server on the phone; the PC opens the phone's outgoing COM port.
 *    Phone->PC [len u8][packet], PC->phone [len u16 LE][json].
 */
class WheelLink(
    private val scope: CoroutineScope, private val ctx: Context,
    private val onHidHost: (String) -> Unit = {},
    private val onTelemetry: (Telemetry) -> Unit,
) {
    @Volatile var hidMap = HidMap.ANDROID; @Volatile var swapXY = false; @Volatile var swapAB = false     // Bluetooth gamepad button order
    val rumble = PhoneRumble(ctx)          // game vibration sent back by the PC program (Wi-Fi / USB cable / Bluetooth serial)
    @Volatile var autoHost = ""            // last device the Bluetooth gamepad was connected to: reconnect to it automatically
    val status = MutableStateFlow(LinkStatus())
    @Volatile private var frame = InputFrame()
    @Volatile private var pad: PadFrame? = null
    private var cfgKey = ""
    private var job: Job? = null
    private var socket: DatagramSocket? = null
    private var btServer: BluetoothServerSocket? = null
    private var btSock: BluetoothSocket? = null
    @Volatile private var hidPad: HidGamepad? = null
    private var seq = 0
    private var lastHost = ""; private var lastPort = 0

    fun setWheel(f: InputFrame) { frame = f; pad = null }
    fun setPad(p: PadFrame) { pad = p }

    fun start(host: String, port: Int, hz: Int, transport: Transport) {
        val key = "$transport:$host:$port:$hz"
        if (job?.isActive == true && key == cfgKey) return
        stop(sendBye = false)
        cfgKey = key; lastHost = host; lastPort = port
        job = scope.launch(Dispatchers.IO) {
            try {
                when (transport) {
                    Transport.BT_HID -> runHid(hz)
                    Transport.BLUETOOTH -> runBluetooth(hz)
                    Transport.NETWORK -> runUdp(host, port, hz)
                }
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) { status.value = LinkStatus(error = e.message ?: "link error") }
        }
    }

    /** Sends neutral + BYE so the PC releases the virtual pad immediately instead of waiting for its watchdog. */
    fun stop(sendBye: Boolean = true) {
        val s = socket; val j = job; val bs = btServer; val bk = btSock
        val h = lastHost; val p = lastPort
        job = null; socket = null; btServer = null; btSock = null; cfgKey = ""
        j?.cancel()
        rumble.stop()
        if (s != null || bs != null || bk != null) scope.launch(Dispatchers.IO) {   // sockets must not be touched on the main thread
            if (sendBye) runCatching {
                val bye = wheelBytes(3, InputFrame())
                if (s != null) { val a = InetAddress.getByName(h); repeat(3) { s.send(DatagramPacket(bye, bye.size, a, p)) } }
                if (bk != null) { bk.outputStream.write(byteArrayOf(bye.size.toByte()) + bye); bk.outputStream.flush() }
            }
            runCatching { s?.close() }; runCatching { bk?.close() }; runCatching { bs?.close() }
        }
        status.value = LinkStatus()
    }

    // ---------- frames ----------
    private fun header(b: ByteBuffer, type: Int) {
        b.put(byteArrayOf('F'.code.toByte(), '1'.code.toByte(), 'W'.code.toByte(), '1'.code.toByte()))
        b.put(type.toByte()); b.putShort((seq++ and 0xFFFF).toShort()); b.putInt(SystemClock.elapsedRealtime().toInt())
    }

    private fun wheelBytes(type: Int, f: InputFrame): ByteArray {
        val b = ByteBuffer.allocate(27).order(ByteOrder.LITTLE_ENDIAN); header(b, type)
        b.putFloat(f.steer); b.putFloat(f.throttle); b.putFloat(f.brake); b.putInt(f.buttons)
        return b.array()
    }

    private fun padBytes(p: PadFrame): ByteArray {
        val b = ByteBuffer.allocate(39).order(ByteOrder.LITTLE_ENDIAN); header(b, 4)
        b.putFloat(p.lx); b.putFloat(p.ly); b.putFloat(p.rx); b.putFloat(p.ry); b.putFloat(p.lt); b.putFloat(p.rt); b.putInt(p.buttons)
        return b.array()
    }

    private fun nextFrame(): ByteArray { val p = pad; return if (p != null) padBytes(p) else wheelBytes(2, frame) }

    /** Smoothed RTT (now - echo - hold), packet rate and stale detection, shared by both transports. */
    private inner class Rx {
        var rtt = 0f; var samples = 0; var count = 0; var rate = 0
        var winStart = SystemClock.elapsedRealtime(); var lastRx = 0L
        fun onJson(j: JSONObject) {
            val l = j.optJSONObject("link"); val now = SystemClock.elapsedRealtime(); lastRx = now
            if (l != null) {
                l.optJSONArray("rumble")?.let { r -> rumble.onGame(r.optInt(0), r.optInt(1), now) }
                val sample = (now.toInt() - l.optLong("echo").toInt() - l.optInt("hold")).coerceAtLeast(0).toFloat()
                rtt = if (samples++ == 0) sample else rtt + 0.1f * (sample - rtt)   // includes up to one telemetry interval
            }
            count++
            if (now - winStart >= 1000) { rate = count; count = 0; winStart = now }
            onTelemetry(Telemetry.fromJson(j))
            status.value = LinkStatus(true, rtt.toInt(), l?.optDouble("loss")?.toFloat(), l?.optBoolean("gameLive") ?: false, rate)
        }
        fun checkStale() {
            if (SystemClock.elapsedRealtime() - lastRx > 300) rumble.stop()      // pulses end by themselves too; this is just quicker
            if (status.value.connected && SystemClock.elapsedRealtime() - lastRx > 1500) status.value = status.value.copy(connected = false, gameLive = false)
        }
    }

    // ---------- UDP (Wi-Fi / USB tethering) ----------
    private suspend fun runUdp(host: String, port: Int, hz: Int) = coroutineScope {
        val addr = InetAddress.getByName(host)
        val s = DatagramSocket().also { it.soTimeout = 100; socket = it }
        status.value = LinkStatus()
        val rx = Rx()
        launch { udpReceive(s, rx) }
        val period = 1000L / hz
        val t0 = SystemClock.elapsedRealtime()
        while (isActive) {
            val b = nextFrame(); s.send(DatagramPacket(b, b.size, addr, port))
            if (!status.value.connected && status.value.error == null && SystemClock.elapsedRealtime() - t0 > 6000)
                status.value = LinkStatus(error = "NO REPLY · start the PC program, run open-firewall.bat")
            delay(period)
        }
    }

    private fun CoroutineScope.udpReceive(s: DatagramSocket, rx: Rx) {
        val buf = ByteArray(2048)
        while (isActive) {
            try {
                val p = DatagramPacket(buf, buf.size); s.receive(p)
                rx.onJson(JSONObject(String(p.data, 0, p.length)))
            } catch (e: SocketTimeoutException) { rx.checkStale()
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) { if (!isActive) break }
        }
    }

    /** Broadcast hello on every interface (Wi-Fi, USB tethering); the companion answers, we take its IP. */
    suspend fun discover(port: Int): String? = withContext(Dispatchers.IO) {
        runCatching {
            DatagramSocket().use { s ->
                s.broadcast = true; s.soTimeout = 300
                val hello = wheelBytes(1, InputFrame())
                val targets = mutableSetOf(InetAddress.getByName("255.255.255.255"))
                NetworkInterface.getNetworkInterfaces()?.toList()?.forEach { ni ->
                    if (ni.isUp && !ni.isLoopback) ni.interfaceAddresses.forEach { ia -> ia.broadcast?.let { targets += it } }
                }
                val buf = ByteArray(2048)
                repeat(8) {
                    targets.forEach { t -> runCatching { s.send(DatagramPacket(hello, hello.size, t, port)) } }
                    try { val p = DatagramPacket(buf, buf.size); s.receive(p); return@runCatching p.address.hostAddress } catch (e: SocketTimeoutException) {}
                }
                null
            }
        }.getOrNull()
    }

    // ---------- Bluetooth gamepad (HID): nothing on the PC ----------
    fun pairedDevices() = HidGamepad.paired(ctx)
    private var pendingHid: String? = null
    fun hidConnect(address: String) { pendingHid = address; hidPad?.connect(address) }
    fun hidEnsure() { hidPad?.ensureRegistered() }
    fun hidDisconnect() { pendingHid = null; hidPad?.disconnect() }
    fun hidForeground(on: Boolean) { hidPad?.foreground = on }

    private suspend fun runHid(hz: Int) = coroutineScope {
        if (!HidGamepad.supported()) { status.value = LinkStatus(error = "Bluetooth gamepad needs Android 9 or newer", hid = true); return@coroutineScope }
        val g = HidGamepad(ctx, { connected, text, address ->
            status.value = LinkStatus(connected = connected, error = if (connected) null else text, hid = true,
                hidName = if (connected) text.removePrefix("Connected to ") else null, hidAddress = if (connected) address else null)
        }, onHidHost)
        hidPad = g
        status.value = LinkStatus(error = "Starting Bluetooth gamepad…", hid = true)
        g.start()
        val target = pendingHid ?: autoHost.ifEmpty { null }
        pendingHid = null
        target?.let { g.connect(it) }
        val period = 1000L / hz.coerceIn(20, 125)
        var lastReport = ByteArray(0); var lastSent = 0L
        var ok = 0; var noHost = 0; var failed = 0; var win = SystemClock.elapsedRealtime()
        try {
            while (isActive) {
                val r = Hid.report(pad ?: wheelToPad(frame), hidMap, swapXY, swapAB)
                val now = SystemClock.elapsedRealtime()
                if (!r.contentEquals(lastReport) || now - lastSent > 100) {
                    when (g.send(r)) { 0 -> ok++; 1 -> noHost++; else -> failed++ }
                    lastReport = r; lastSent = now
                }
                if (now - win >= 1000) {
                    g.verify()                    // ask Android whether the link is really up: clears a stale "connected"
                    val info = if (ok == 0 && noHost > 0) "PC not connected yet" else "$ok reports/s" + (if (failed > 0) " · $failed refused" else "")
                    if (status.value.connected) status.value = status.value.copy(hidInfo = info)
                    ok = 0; noHost = 0; failed = 0; win = now
                }
                delay(period)
            }
        } finally { g.stop(); hidPad = null }
    }

    // ---------- Bluetooth (RFCOMM / SPP, phone is the server) ----------
    @SuppressLint("MissingPermission")
    private suspend fun runBluetooth(hz: Int) = coroutineScope {
        val waiting = "Waiting for the PC on the Bluetooth COM port…"
        val adapter = (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
        if (adapter == null || !adapter.isEnabled) { status.value = LinkStatus(error = "Bluetooth is off or unavailable"); return@coroutineScope }
        val server = try { adapter.listenUsingRfcommWithServiceRecord("Bitmo", SPP) }
        catch (e: SecurityException) { status.value = LinkStatus(error = "Allow the Bluetooth permission, then enter the mode again"); return@coroutineScope }
        btServer = server
        status.value = LinkStatus(error = waiting)
        try {
            while (isActive) {
                val sock = try { server.accept() } catch (e: IOException) { if (!isActive) break; delay(500); continue }
                btSock = sock; status.value = LinkStatus()
                try { serveBluetooth(sock, hz) } catch (e: IOException) { /* PC closed the port or the link dropped */ }
                finally { runCatching { sock.close() }; btSock = null; status.value = LinkStatus(error = waiting) }
            }
        } finally { runCatching { server.close() }; btServer = null }
    }

    private suspend fun serveBluetooth(sock: BluetoothSocket, hz: Int) = coroutineScope {
        val out = sock.outputStream; val inp = sock.inputStream
        val rx = Rx()
        val reader = launch(Dispatchers.IO) {
            val buf = ByteArray(4096); var len = 0
            while (true) {
                val n = inp.read(buf, len, buf.size - len)
                if (n < 0) throw IOException("closed")
                len += n
                var off = 0
                while (len - off >= 2) {
                    val m = (buf[off].toInt() and 0xFF) or ((buf[off + 1].toInt() and 0xFF) shl 8)
                    if (m > 3000) { off = len; break }                     // corrupt stream: drop what we have
                    if (len - off < 2 + m) break
                    runCatching { rx.onJson(JSONObject(String(buf, off + 2, m))) }
                    off += 2 + m
                }
                if (off > 0) { System.arraycopy(buf, off, buf, 0, len - off); len -= off }
                if (len == buf.size) len = 0
            }
        }
        val period = 1000L / hz
        try {
            while (isActive) {
                if (!sock.isConnected) throw IOException("socket not connected")          // never keep a dead socket as 'connected'
                val b = nextFrame(); val msg = ByteArray(b.size + 1); msg[0] = b.size.toByte(); System.arraycopy(b, 0, msg, 1, b.size)
                out.write(msg); out.flush(); rx.checkStale()
                delay(period)
            }
        } finally { runCatching { sock.close() }; reader.cancel() }          // closing unblocks the pending read
    }

    companion object { private val SPP: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB") }
}
