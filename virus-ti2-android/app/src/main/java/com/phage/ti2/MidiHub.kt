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
    val inputs = ArrayList<MidiInputPort>()     // we send to these
    val outputs = ArrayList<MidiOutputPort>()   // we listen to these
    var sentNotes = false                       // something played notes on it -> a controller
    var sentVirusSysex = false                  // it answered with Virus sysex -> the Virus
    val canSend get() = inputs.isNotEmpty()
    val canReceive get() = outputs.isNotEmpty()
    val looksLikeVirus get() = sentVirusSysex || name.contains("virus", true) || name.contains("access", true)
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
        get() = prefs.getString("virus", "") ?: ""
        set(v) { prefs.edit().putString("virus", v).apply(); listener.onDevicesChanged() }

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
                synchronized(ports) {
                    val p = ports.firstOrNull { it.info.id == device.id } ?: return
                    close(p)
                    ports.remove(p)
                }
                listener.onDevicesChanged()
            }
        }, handler)
    }

    /** Connect a Bluetooth LE MIDI device found by a scan. */
    fun openBluetooth(dev: android.bluetooth.BluetoothDevice) {
        val m = manager ?: return
        m.openBluetoothDevice(dev, { device -> if (device != null) attach(device.info, device) }, handler)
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
    fun virusPort(): Port? = synchronized(ports) {
        val chosen = virusName
        if (chosen.isNotEmpty()) ports.firstOrNull { it.name == chosen && it.canSend }?.let { return it }
        ports.firstOrNull { it.looksLikeVirus && it.canSend }
            ?: ports.firstOrNull { it.canSend && !it.sentNotes }
            ?: ports.firstOrNull { it.canSend }
    }

    /** True when we know [p] is the Virus: it sent Virus sysex, is named like one, or the user picked it. */
    fun isKnownVirus(p: Port): Boolean =
        p.looksLikeVirus || (virusName.isNotEmpty() && p.name == virusName)

    fun sendToVirus(msg: ByteArray, timestampNanos: Long = 0L) {
        val p = virusPort() ?: return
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
