package com.bitmo

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHidDevice
import android.bluetooth.BluetoothHidDeviceAppSdpSettings
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat

/**
 * The phone as a Bluetooth HID gamepad (Android 9+). Other devices list it as a normal game controller.
 *
 * CONNECTION STATE RULES (one source of truth, `host`):
 *  - `host` is set only when Android reports STATE_CONNECTED for a device, or when `verify()` sees that
 *    getConnectionState() == STATE_CONNECTED. Nothing else may set it.
 *  - "pluggedDevice" in onAppStatusChanged is only a virtual cable (a paired host), NOT a live connection.
 *  - `host` is cleared on DISCONNECTING/DISCONNECTED, on lost registration, on service loss, and by verify()
 *    when Android no longer reports the link as connected. The UI shows "Connected" only while `host != null`.
 *
 * Android may also drop the registration on its own when the app goes to the background, so registration is
 * redone on demand (resume, Connect, Re-register) and automatically a few times while the app is in the foreground.
 */
@SuppressLint("MissingPermission")
class HidGamepad(
    private val ctx: Context,
    private val onState: (connected: Boolean, text: String, address: String?) -> Unit,
    private val onHost: (String) -> Unit = {},          // a device really connected: remember it for auto-reconnect
) {
    private var hid: BluetoothHidDevice? = null
    @Volatile private var host: BluetoothDevice? = null     // CONFIRMED connected device, or null
    private val exec = ContextCompat.getMainExecutor(ctx)     // never shut down: the system may still call back after unregisterApp
    private val main = Handler(Looper.getMainLooper())
    private fun emit(connected: Boolean, text: String, address: String? = null) { Log.i("Bitmo", "HID: $text"); onState(connected, text, address) }

    @Volatile private var last = ByteArray(9)
    @Volatile private var registered = false
    @Volatile private var registering = false
    @Volatile private var pending: String? = null     // connect request that arrived before registration finished
    @Volatile private var stopped = false
    @Volatile var foreground = true
    private var retries = 0

    private fun markConnected(dev: BluetoothDevice) {
        val already = host?.address == dev.address
        host = dev; pending = null
        if (!already) onHost(dev.address)
        emit(true, "Connected to ${dev.name ?: dev.address}", dev.address)
    }

    private fun markDisconnected(text: String) {
        host = null
        emit(false, text, null)
    }

    private val cb = object : BluetoothHidDevice.Callback() {
        override fun onAppStatusChanged(pluggedDevice: BluetoothDevice?, registered: Boolean) {
            this@HidGamepad.registered = registered; registering = false
            Log.i("Bitmo", "HID: onAppStatusChanged registered=$registered pairedHost=${pluggedDevice?.address}")
            if (!registered) {
                markDisconnected("NOT REGISTERED · Android dropped the gamepad (it does this when the app is in the background)")
                if (!stopped && foreground && retries < 3) { retries++; main.postDelayed({ ensureRegistered() }, 800) }
                return
            }
            retries = 0
            val p = pending
            if (p != null) doConnect(p)
            else {
                host = null
                emit(false, "REGISTERED · pair from the other device now, keep this app open", null)
                verify()      // a paired host is not a live connection: ask Android whether the link is really up
            }
        }

        override fun onConnectionStateChanged(device: BluetoothDevice, state: Int) {
            Log.i("Bitmo", "HID: connection state=$state device=${device.address}")
            when (state) {
                BluetoothProfile.STATE_CONNECTED -> markConnected(device)
                BluetoothProfile.STATE_CONNECTING -> if (host == null) emit(false, "Connecting to ${device.name ?: device.address}…", null)
                BluetoothProfile.STATE_DISCONNECTING, BluetoothProfile.STATE_DISCONNECTED -> {
                    if (host == null || host?.address == device.address)
                        markDisconnected("NOT CONNECTED · on the other device forget this phone, keep this app open, then pair again")
                }
            }
        }

        override fun onGetReport(device: BluetoothDevice, type: Byte, id: Byte, bufferSize: Int) { hid?.replyReport(device, type, id, last) }
        override fun onSetReport(device: BluetoothDevice, type: Byte, id: Byte, data: ByteArray) { hid?.reportError(device, BluetoothHidDevice.ERROR_RSP_UNSUPPORTED_REQ) }
    }

    fun start() {
        stopped = false
        val adapter = (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
        if (adapter == null || !adapter.isEnabled) { markDisconnected("Bluetooth is off or unavailable"); return }
        val ok = adapter.getProfileProxy(ctx, object : BluetoothProfile.ServiceListener {
            override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                if (profile != BluetoothProfile.HID_DEVICE) return
                hid = proxy as BluetoothHidDevice
                register()
            }
            override fun onServiceDisconnected(profile: Int) {
                if (profile != BluetoothProfile.HID_DEVICE) return
                hid = null; registered = false; registering = false
                markDisconnected("Bluetooth service stopped")
            }
        }, BluetoothProfile.HID_DEVICE)
        if (!ok) markDisconnected("This phone has no Bluetooth gamepad (HID device) support")
    }

    private fun register() {
        val h = hid ?: return
        if (registered || registering) return
        registering = true
        val sdp = BluetoothHidDeviceAppSdpSettings("Bitmo", "Phone gamepad", "Bitmo", BluetoothHidDevice.SUBCLASS2_GAMEPAD, Hid.DESCRIPTOR)
        val ok = runCatching { h.registerApp(sdp, null, null, exec, cb) }.getOrDefault(false)
        Log.i("Bitmo", "HID: registerApp -> $ok")
        if (!ok) { registering = false; markDisconnected("The phone refused to register the Bluetooth gamepad") }
    }

    /** Safe to call any time: does nothing if already registered, restarts the proxy if it is gone. */
    fun ensureRegistered() {
        if (stopped || registered || registering) return
        if (hid != null) register() else start()
    }

    /**
     * Asks Android whether the link is really up. Called every second by the link loop and after (re)registration.
     * Clears a stale "connected" and recovers a connection whose callback was missed.
     */
    fun verify() {
        val h = hid ?: return
        if (!registered) { if (host != null) markDisconnected("NOT REGISTERED · registration lost"); return }
        val cur = host
        if (cur != null) {
            val up = runCatching { h.getConnectionState(cur) == BluetoothProfile.STATE_CONNECTED }.getOrDefault(false)
            if (!up) markDisconnected("NOT CONNECTED · the other device went away")
        } else {
            val dev = runCatching { h.connectedDevices.firstOrNull() }.getOrNull() ?: return
            val up = runCatching { h.getConnectionState(dev) == BluetoothProfile.STATE_CONNECTED }.getOrDefault(false)
            if (up) markConnected(dev)
        }
    }

    fun stop() {
        stopped = true
        val h = hid
        runCatching { h?.unregisterApp() }
        runCatching { (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter?.closeProfileProxy(BluetoothProfile.HID_DEVICE, h) }
        hid = null; host = null; registered = false; registering = false
    }

    /** Connect to a paired device. If registration is not up yet the request is queued and registration is started. */
    fun connect(address: String) {
        if (host?.address == address) return
        pending = address
        if (registered) doConnect(address) else { emit(false, "Registering the Bluetooth gamepad…", null); ensureRegistered() }
    }

    private fun doConnect(address: String) {
        val adapter = (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter ?: return
        val dev = runCatching { adapter.getRemoteDevice(address) }.getOrNull() ?: return
        emit(false, "Connecting to ${dev.name ?: address}…", null)
        val ok = runCatching { hid?.connect(dev) }.getOrNull()
        Log.i("Bitmo", "HID: connect(${dev.address}) -> $ok")
        if (ok != true) markDisconnected("The phone could not start the connection · on the other device forget this phone, keep this app open, pair again")
    }

    fun disconnect() { val d = host; if (d != null) runCatching { hid?.disconnect(d) } }

    /** 0 = sent, 1 = no confirmed connection, 2 = the system refused the report. */
    fun send(report: ByteArray): Int {
        last = report
        val h = hid ?: return 1
        val dev = host ?: return 1
        return if (runCatching { h.sendReport(dev, 1, report) }.getOrDefault(false)) 0 else 2
    }

    companion object {
        fun supported() = Build.VERSION.SDK_INT >= 28
        /** Bluetooth name other devices will see for this phone. */
        fun adapterName(ctx: Context): String = try { (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter?.name ?: "" } catch (e: SecurityException) { "" }
        /** (name, address) of already paired devices. */
        fun paired(ctx: Context): List<Pair<String, String>> = try {
            (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter?.bondedDevices
                ?.map { (it.name ?: it.address) to it.address } ?: emptyList()
        } catch (e: SecurityException) { emptyList() }
    }
}
