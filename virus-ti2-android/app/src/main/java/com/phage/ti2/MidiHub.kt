package com.phage.ti2

import android.content.Context
import android.content.pm.PackageManager
import android.media.midi.MidiDevice
import android.media.midi.MidiDeviceInfo
import android.media.midi.MidiInputPort
import android.media.midi.MidiManager
import android.media.midi.MidiOutputPort
import android.media.midi.MidiReceiver
import android.os.Handler
import android.os.HandlerThread
import java.io.ByteArrayOutputStream

/** A MIDI device the app has opened. */
class Port(val info: MidiDeviceInfo, val device: MidiDevice) {
    val name: String = info.properties.getString(MidiDeviceInfo.PROPERTY_NAME)
        ?: info.properties.getString(MidiDeviceInfo.PROPERTY_PRODUCT) ?: "MIDI device ${info.id}"
    val isBluetooth = info.type == MidiDeviceInfo.TYPE_BLUETOOTH
    val btAddress: String? = if (isBluetooth) (info.properties.get(MidiDeviceInfo.PROPERTY_BLUETOOTH_DEVICE) as? android.bluetooth.BluetoothDevice)?.address else null
    val inputs = ArrayList<MidiInputPort>()     // we send to these
    val outputs = ArrayList<MidiOutputPort>()   // we listen to these
    var sentNotes = false                       // something played notes on it -> a controller
    var sentVirusSysex = false                  // it answered with Virus sysex -> the Virus
    val canSend get() = inputs.isNotEmpty()
    val canReceive get() = outputs.isNotEmpty()
    /** Named like the synth of the selected profile (or, for the Virus, it answered with Virus sysex). */
    val looksLikeVirus get() = looksLike(Profiles.current)
    fun looksLike(p: Profile) = (p.virus && sentVirusSysex) || p.portHints.any { name.contains(it, true) }
}

/**
 * Opens every MIDI device automatically, works out which one is the Virus
 * and which ones are controllers, and moves bytes between them.
 */
class MidiHub(private val ctx: Context, private val listener: Listener) {

    interface Listener {
        /** Called on the MIDI thread for every complete message from [from]. */
        fun onMidi(from: Port, msg: ByteArray)
        fun onDevicesChanged()
    }

    private val manager: MidiManager? =
        if (ctx.packageManager.hasSystemFeature(PackageManager.FEATURE_MIDI))
            ctx.getSystemService(Context.MIDI_SERVICE) as? MidiManager else null
    private val thread = HandlerThread("midi").apply { start() }
    val handler = Handler(thread.looper)
    val ports = ArrayList<Port>()
    private val prefs = ctx.getSharedPreferences("midi", Context.MODE_PRIVATE)

    /** Name of the device chosen by the user as the Virus ("" = automatic). */
    var virusName: String
        get() = portName(Profiles.current)
        set(v) = setPortName(Profiles.current, v)

    /** Each profile remembers its own synth port. */
    private fun synthKey(p: Profile = Profiles.current) = if (p.virus) "virus" else "synth_" + p.id
    fun portName(p: Profile): String = prefs.getString(synthKey(p), "") ?: ""
    fun setPortName(p: Profile, v: String) { prefs.edit().putString(synthKey(p), v).apply(); listener.onDevicesChanged() }

    fun onProfileChanged() { listener.onDevicesChanged() }

    /** Devices the user turned off as controllers. */
    fun isControllerEnabled(p: Port) = prefs.getBoolean("ctl_" + p.name, true)
    fun setControllerEnabled(p: Port, on: Boolean) { prefs.edit().putBoolean("ctl_" + p.name, on).apply() }

    val available get() = manager != null

    fun start() {
        val m = manager ?: return
        @Suppress("DEPRECATION")
        for (info in m.devices) open(info)
        @Suppress("DEPRECATION")
        m.registerDeviceCallback(object : MidiManager.DeviceCallback() {
            override fun onDeviceAdded(device: MidiDeviceInfo) { open(device) }
            override fun onDeviceRemoved(device: MidiDeviceInfo) {
                var addr: String? = null
                synchronized(ports) {
                    val p = ports.firstOrNull { it.info.id == device.id } ?: return
                    addr = p.btAddress
                    close(p)
                    ports.remove(p)
                }
                listener.onDevicesChanged()
                // A remembered Bluetooth device dropped out: keep trying to get it back.
                addr?.let { if (it in rememberedBluetooth()) scheduleReconnect(it, 3000) }
            }
        }, handler)
        reconnectRemembered()
    }

    // ---- Bluetooth LE MIDI ----

    /** Bluetooth MIDI devices opened before, as "address|name". They reconnect on start. */
    fun rememberedBluetoothEntries(): List<Pair<String, String>> =
        (prefs.getStringSet("ble", emptySet()) ?: emptySet()).map { it.substringBefore('|') to it.substringAfter('|', it) }.sortedBy { it.second.lowercase() }
    fun rememberedBluetooth(): Set<String> = rememberedBluetoothEntries().map { it.first }.toSet()

    private fun remember(addr: String, name: String) {
        val set = (prefs.getStringSet("ble", emptySet()) ?: emptySet()).filterNot { it.startsWith("$addr|") }.toMutableSet()
        set.add("$addr|$name")
        prefs.edit().putStringSet("ble", set).apply()
    }

    fun forgetBluetooth(addr: String) {
        val set = (prefs.getStringSet("ble", emptySet()) ?: emptySet()).filterNot { it.startsWith("$addr|") }.toSet()
        prefs.edit().putStringSet("ble", set).apply()
        pendingBt.remove(addr)
        synchronized(ports) { ports.filter { it.btAddress == addr }.forEach { close(it); ports.remove(it) } }
        listener.onDevicesChanged()
    }

    /** Bluetooth devices we are connecting to right now (address -> name). */
    val pendingBt = java.util.concurrent.ConcurrentHashMap<String, String>()

    fun bluetoothAllowed(): Boolean =
        android.os.Build.VERSION.SDK_INT < 31 ||
            ctx.checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    private fun adapter(): android.bluetooth.BluetoothAdapter? =
        (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? android.bluetooth.BluetoothManager)?.adapter

    /** Reconnect every remembered Bluetooth MIDI device that isn't open yet. */
    fun reconnectRemembered() {
        if (manager == null || !bluetoothAllowed()) return
        for ((addr, _) in rememberedBluetoothEntries()) connectAddress(addr)
    }

    private fun isOpen(addr: String) = synchronized(ports) { ports.any { it.btAddress == addr } }

    private fun connectAddress(addr: String) {
        if (isOpen(addr) || pendingBt.containsKey(addr)) return
        val a = adapter() ?: return
        if (!a.isEnabled) return
        val dev = try { a.getRemoteDevice(addr) } catch (_: Exception) { return }
        openBluetooth(dev)
    }

    private fun scheduleReconnect(addr: String, delayMs: Long) {
        handler.postDelayed({
            if (addr in rememberedBluetooth() && !isOpen(addr)) {
                connectAddress(addr)
                // Out of range? Try again later (backs off to once a minute).
                scheduleReconnect(addr, (delayMs * 2).coerceAtMost(60_000))
            }
        }, delayMs)
    }

    /** Connect a Bluetooth LE MIDI device (found by a scan, or remembered). */
    @android.annotation.SuppressLint("MissingPermission")
    fun openBluetooth(dev: android.bluetooth.BluetoothDevice) {
        val m = manager ?: return
        if (!bluetoothAllowed()) return
        val addr = dev.address
        if (isOpen(addr)) return
        val name = try { dev.name } catch (_: SecurityException) { null } ?: rememberedBluetoothEntries().firstOrNull { it.first == addr }?.second ?: addr
        pendingBt[addr] = name
        listener.onDevicesChanged()
        try {
            m.openBluetoothDevice(dev, { device ->
                pendingBt.remove(addr)
                if (device != null) { remember(addr, name); attach(device.info, device) }
                else { listener.onDevicesChanged(); if (addr in rememberedBluetooth()) scheduleReconnect(addr, 5000) }
            }, handler)
        } catch (e: Exception) { pendingBt.remove(addr); listener.onDevicesChanged() }
        // The system can hang on a device that is off: give up after 15 s and let the retry loop handle it.
        handler.postDelayed({ if (pendingBt.remove(addr) != null) listener.onDevicesChanged() }, 15_000)
    }

    private fun attach(info: MidiDeviceInfo, device: MidiDevice) {
        synchronized(ports) { if (ports.any { it.info.id == info.id }) return }
        val port = Port(info, device)
        for (i in 0 until info.inputPortCount) device.openInputPort(i)?.let { port.inputs.add(it) }
        for (o in 0 until info.outputPortCount) {
            val out = device.openOutputPort(o) ?: continue
            out.connect(Parser(port))
            port.outputs.add(out)
        }
        synchronized(ports) { ports.add(port) }
        listener.onDevicesChanged()
    }

    private fun open(info: MidiDeviceInfo) {
        val m = manager ?: return
        // Don't open our own virtual ports (none exist) and skip devices with no ports.
        if (info.inputPortCount == 0 && info.outputPortCount == 0) return
        synchronized(ports) { if (ports.any { it.info.id == info.id }) return }
        m.openDevice(info, { device ->
            if (device != null) attach(info, device)
        }, handler)
    }

    private fun close(p: Port) {
        try {
            p.inputs.forEach { it.close() }
            p.outputs.forEach { it.close() }
            p.device.close()
        } catch (_: Exception) {}
    }

    fun stop() {
        synchronized(ports) { ports.forEach { close(it) }; ports.clear() }
        thread.quitSafely()
    }

    /** The port messages for the Virus go to. */
    fun virusPort(): Port? = portFor(Profiles.current)

    /** The port instrument [p] is played on: the one picked for it, one named like it, or the first that isn't a controller. */
    fun portFor(p: Profile): Port? = synchronized(ports) {
        val chosen = portName(p)
        if (chosen.isNotEmpty()) ports.firstOrNull { it.name == chosen && it.canSend }?.let { return it }
        ports.firstOrNull { it.looksLike(p) && it.canSend }
            ?: ports.firstOrNull { it.canSend && !it.sentNotes }
            ?: ports.firstOrNull { it.canSend }
    }

    fun sendTo(p: Profile, msg: ByteArray, timestampNanos: Long = 0L) = sendPort(portFor(p), msg, timestampNanos)

    /** True when we know [p] is the Virus: it sent Virus sysex, is named like one, or the user picked it. */
    fun isKnownVirus(p: Port): Boolean =
        p.looksLikeVirus || (virusName.isNotEmpty() && p.name == virusName)

    fun sendToVirus(msg: ByteArray, timestampNanos: Long = 0L) = sendPort(virusPort(), msg, timestampNanos)

    fun sendPort(p: Port?, msg: ByteArray, timestampNanos: Long = 0L) {
        if (p == null) return
        val port = p.inputs.firstOrNull() ?: return
        try {
            synchronized(port) {
                if (timestampNanos > 0) port.send(msg, 0, msg.size, timestampNanos)
                else port.send(msg, 0, msg.size)
            }
        } catch (_: Exception) {}
    }

    /** Splits a byte stream into complete MIDI messages (handles running status and sysex). */
    private inner class Parser(val port: Port) : MidiReceiver() {
        private val sysex = ByteArrayOutputStream()
        private var inSysex = false
        private var status = 0
        private val buf = ByteArray(3)
        private var have = 0
        private var need = 0

        override fun onSend(data: ByteArray, offset: Int, count: Int, timestamp: Long) {
            for (i in offset until offset + count) feed(data[i].toInt() and 0xff)
        }

        private fun feed(b: Int) {
            if (b >= 0xF8) { emit(byteArrayOf(b.toByte())); return } // realtime
            if (b == 0xF0) { inSysex = true; sysex.reset(); sysex.write(b); return }
            if (inSysex) {
                if (b == 0xF7) {
                    sysex.write(b); inSysex = false
                    emit(sysex.toByteArray())
                } else if (b >= 0x80) {
                    inSysex = false // aborted sysex, treat as new status
                } else { sysex.write(b); return }
                if (b == 0xF7) return
            }
            if (b >= 0x80) {
                status = b; have = 0
                need = when (b and 0xF0) {
                    0xC0, 0xD0 -> 1
                    0xF0 -> when (b) { 0xF1, 0xF3 -> 1; 0xF2 -> 2; else -> 0 }
                    else -> 2
                }
                if (need == 0) { emit(byteArrayOf(b.toByte())); status = 0 }
                return
            }
            if (status == 0) return
            buf[have++] = b.toByte()
            if (have == need) {
                val m = ByteArray(need + 1)
                m[0] = status.toByte()
                System.arraycopy(buf, 0, m, 1, need)
                emit(m)
                have = 0
                if (status >= 0xF0) status = 0
            }
        }

        private fun emit(m: ByteArray) {
            val s = m[0].toInt() and 0xF0
            if (s == 0x90 && m.size >= 3 && m[2].toInt() != 0) {
                if (!port.sentNotes) { port.sentNotes = true; listener.onDevicesChanged() }
            }
            if (Patch.isVirusSysex(m) && !port.sentVirusSysex) { port.sentVirusSysex = true; listener.onDevicesChanged() }
            listener.onMidi(port, m)
        }
    }
}
