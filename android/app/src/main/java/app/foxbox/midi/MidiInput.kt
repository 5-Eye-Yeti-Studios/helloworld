package app.foxbox.midi

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.media.midi.MidiDevice
import android.media.midi.MidiDeviceInfo
import android.media.midi.MidiManager
import android.media.midi.MidiOutputPort
import android.media.midi.MidiReceiver
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * USB and Bluetooth LE MIDI input via android.media.midi.
 * Parses the byte stream and hands musical events to a [Sink].
 */
class MidiInput(private val activity: Activity, private val sink: Sink) {

    enum class Role { KEYS, MPE, PADS }

    interface Sink {
        fun noteOn(dev: Dev, ch: Int, note: Int, vel: Float)
        fun noteOff(dev: Dev, ch: Int, note: Int)
        /** kind = Engine.BEND (semitones) / PRESSURE / SLIDE (0..1); note = -1 for the whole channel. */
        fun expr(dev: Dev, ch: Int, note: Int, kind: Int, v: Float)
        fun cc(dev: Dev, ch: Int, cc: Int, v: Float)
        fun devicesChanged()
        fun message(text: String)
        /** MIDI realtime Start (0xFA), Continue (0xFB) and Stop (0xFC). */
        fun realtime(status: Int) {}
    }

    class Dev(val id: Int, val name: String, val bluetooth: Boolean) {
        var role = autoRole(name)
        val bendRange get() = if (role == Role.MPE) 48f else 2f
        var running = 0; var data = IntArray(2); var count = 0; var sysex = false
    }

    private val main = Handler(Looper.getMainLooper())
    private val manager = if (activity.packageManager.hasSystemFeature(PackageManager.FEATURE_MIDI))
        activity.getSystemService(Context.MIDI_SERVICE) as? MidiManager else null

    private class Opened(val device: MidiDevice, val ports: List<MidiOutputPort>, val dev: Dev)
    private val opened = ConcurrentHashMap<Int, Opened>()
    private val pendingBt = ConcurrentHashMap.newKeySet<String>()
    val devices: List<Dev> get() = opened.values.map { it.dev }

    private val callback = object : MidiManager.DeviceCallback() {
        override fun onDeviceAdded(info: MidiDeviceInfo) { runCatching { if (!isPendingBt(info) && auto(info)) open(info) } }
        override fun onDeviceRemoved(info: MidiDeviceInfo) { runCatching { close(info.id) } }
    }

    /**
     * Only real controllers connect by themselves: USB and Bluetooth. MIDI ports that other apps or the phone itself
     * publish (virtual devices: some phones list several) wait in ☰ › MIDI until the player connects one, so the app
     * never opens something it doesn't need at start.
     */
    private fun auto(info: MidiDeviceInfo) = info.type == MidiDeviceInfo.TYPE_USB || info.type == MidiDeviceInfo.TYPE_BLUETOOTH

    /** Devices that can be connected from the MIDI menu: those with an output that aren't connected yet. */
    @Suppress("DEPRECATION")
    fun available(): List<Pair<Int, String>> = runCatching {
        manager?.devices.orEmpty().filter { it.outputPortCount > 0 && !opened.containsKey(it.id) }.map { it.id to nameOf(it) }
    }.getOrDefault(emptyList())

    /** Connect one of [available] (from the MIDI menu). */
    @Suppress("DEPRECATION")
    fun connect(id: Int) { runCatching { manager?.devices.orEmpty().firstOrNull { it.id == id }?.let { open(it) } } }

    /** Let go of a connected device (from the MIDI menu). */
    fun disconnect(id: Int) { runCatching { close(id) } }

    @Suppress("DEPRECATION")
    fun start() {
        val m = manager ?: return
        runCatching { m.registerDeviceCallback(callback, main) }
        runCatching { m.devices.filter { auto(it) }.forEach { open(it) } }
    }

    fun stop() {
        runCatching { manager?.unregisterDeviceCallback(callback) }
        opened.keys.toList().forEach { close(it) }
    }

    private fun nameOf(info: MidiDeviceInfo) = runCatching { info.properties.getString(MidiDeviceInfo.PROPERTY_NAME)
        ?: info.properties.getString(MidiDeviceInfo.PROPERTY_PRODUCT) }.getOrNull() ?: "MIDI device"

    @Suppress("DEPRECATION")
    private fun isPendingBt(info: MidiDeviceInfo): Boolean {
        if (info.type != MidiDeviceInfo.TYPE_BLUETOOTH) return false
        val bt = if (Build.VERSION.SDK_INT >= 33) info.properties.getParcelable(MidiDeviceInfo.PROPERTY_BLUETOOTH_DEVICE, BluetoothDevice::class.java)
        else info.properties.getParcelable(MidiDeviceInfo.PROPERTY_BLUETOOTH_DEVICE)
        return bt != null && bt.address in pendingBt
    }

    // every call into the MIDI service is guarded: a device that misbehaves is skipped, never a crash
    private fun open(info: MidiDeviceInfo) {
        if (info.outputPortCount == 0 || opened.containsKey(info.id)) return
        runCatching { manager?.openDevice(info, { d -> if (d != null) attach(d, info) }, main) }
    }

    /**
     * [known]: the info the device was opened with. Android 17 can hand back an opened device whose own info is null
     * (reading it crashed the app at start on Galaxy phones), so the info we already have is used first.
     */
    private fun attach(device: MidiDevice, known: MidiDeviceInfo? = null) {
        try { attachDevice(device, known) } catch (e: Exception) { runCatching { device.close() } }
    }

    private fun attachDevice(device: MidiDevice, known: MidiDeviceInfo?) {
        val info: MidiDeviceInfo = known ?: device.info ?: run { runCatching { device.close() }; return }
        val dev = Dev(info.id, nameOf(info), info.type == MidiDeviceInfo.TYPE_BLUETOOTH)
        val ports = (0 until info.outputPortCount).mapNotNull { i ->
            runCatching { device.openOutputPort(i)?.also { it.connect(object : MidiReceiver() {
                override fun onSend(msg: ByteArray, offset: Int, count: Int, timestamp: Long) {
                    // (on the MIDI thread: a bad message is dropped rather than taking the app down)
                    try { parse(dev, msg, offset, count) } catch (e: Exception) { d0(dev) }
                }
            }) } }.getOrNull()
        }
        if (ports.isEmpty()) { runCatching { device.close() }; return }
        opened.put(info.id, Opened(device, ports, dev))?.let { closeQuietly(it) }
        sink.message("Connected ${dev.name} (${dev.role.name.lowercase()})")
        sink.devicesChanged()
    }

    private fun close(id: Int) { opened.remove(id)?.let { closeQuietly(it); sink.devicesChanged() } }
    private fun closeQuietly(o: Opened) { o.ports.forEach { runCatching { it.close() } }; runCatching { o.device.close() } }

    // ------------------------------------------------------------------ parsing

    /** Forget a half-read message after an error. */
    private fun d0(d: Dev) { d.running = 0; d.count = 0; d.sysex = false }

    private fun parse(d: Dev, msg: ByteArray, off: Int, count: Int) {
        for (i in off until minOf(off + count, msg.size)) {
            val b = msg[i].toInt() and 0xFF
            if (b >= 0xF8) { if (b == 0xFA || b == 0xFB || b == 0xFC) sink.realtime(b); continue }
            if (d.sysex) { if (b == 0xF7) d.sysex = false; continue }
            if (b and 0x80 != 0) {
                if (b == 0xF0) { d.sysex = true; continue }
                d.running = if (b >= 0xF0) 0 else b; d.count = 0; continue
            }
            if (d.running == 0) continue
            d.data[d.count++] = b
            val need = if ((d.running and 0xF0) == 0xC0 || (d.running and 0xF0) == 0xD0) 1 else 2
            if (d.count >= need) { dispatch(d, d.running, d.data[0], if (need > 1) d.data[1] else 0); d.count = 0 }
        }
    }

    private fun dispatch(d: Dev, status: Int, a: Int, b: Int) {
        val ch = status and 15
        when (status and 0xF0) {
            0x90 -> if (b > 0) sink.noteOn(d, ch, a, b / 127f) else sink.noteOff(d, ch, a)
            0x80 -> sink.noteOff(d, ch, a)
            0xA0 -> sink.expr(d, ch, a, 1, b / 127f)
            0xD0 -> sink.expr(d, ch, -1, 1, a / 127f)
            0xE0 -> {
                val range = if (d.role == Role.MPE && ch == 0) 2f else d.bendRange
                sink.expr(d, ch, -1, 0, (((b shl 7) or a) - 8192) / 8192f * range)
            }
            0xB0 -> if (a == 74 && d.role == Role.MPE) sink.expr(d, ch, -1, 2, b / 127f) else sink.cc(d, ch, a, b / 127f)
        }
    }

    // ------------------------------------------------------------------ Bluetooth LE MIDI

    private var scanCb: ScanCallback? = null

    fun bluetoothPermissions(): Array<String> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
        arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)

    fun hasBluetoothPermission() = bluetoothPermissions().all { activity.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    /** Scan for BLE MIDI devices and let the player choose one. Call after permissions are granted. */
    @SuppressLint("MissingPermission")
    fun pairBluetooth() {
        val m = manager ?: return sink.message("This device has no MIDI support")
        val adapter = (activity.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
            ?: return sink.message("This device has no Bluetooth")
        if (!adapter.isEnabled) return sink.message("Turn Bluetooth on first")
        val scanner = adapter.bluetoothLeScanner ?: return sink.message("Bluetooth LE is not available")
        val found = LinkedHashMap<String, BluetoothDevice>()
        val stopScan = { scanCb?.let { runCatching { scanner.stopScan(it) } }; scanCb = null }
        val dlg = app.foxbox.ui.SnesDialog(activity, "Searching for Bluetooth MIDI…")
            .message("Controllers appear here as they're found.")
            .key("Cancel", app.foxbox.ui.Snes.RED, then = null)
            .onDismiss { stopScan() }
            .show()
        val cb = object : ScanCallback() {
            override fun onScanResult(type: Int, r: ScanResult) {
                if (found.containsKey(r.device.address)) return
                val dev = r.device
                found[dev.address] = dev
                val name = dev.name ?: r.scanRecord?.deviceName ?: dev.address
                main.post {
                    dlg.item(name, app.foxbox.ui.Snes.accent(found.size - 1)) {
                        stopScan()
                        pendingBt += dev.address
                        sink.message("Connecting to $name…")
                        m.openBluetoothDevice(dev, { d ->
                            if (d == null) sink.message("Couldn't connect. Is it connected to another app?") else attach(d)
                            pendingBt -= dev.address
                        }, main)
                    }
                }
            }
        }
        scanCb = cb
        scanner.startScan(listOf(ScanFilter.Builder().setServiceUuid(ParcelUuid(BLE_MIDI)).build()),
            ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), cb)
        main.postDelayed({ stopScan() }, 20_000)
    }

    companion object {
        private val BLE_MIDI: UUID = UUID.fromString("03b80e5a-ede8-4b33-a751-6ce34ec4c700")
        fun autoRole(name: String): Role {
            val n = name.lowercase()
            return when {
                Regex("seaboard|roli|lumi|mpe|osmose|linnstrument").containsMatchIn(n) -> Role.MPE
                Regex("tempopad|c16|synido|pad").containsMatchIn(n) -> Role.PADS
                else -> Role.KEYS
            }
        }
    }
}
