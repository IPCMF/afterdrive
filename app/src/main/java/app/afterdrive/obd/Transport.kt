package app.afterdrive.obd

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.os.SystemClock
import java.io.IOException
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** A byte pipe to the ELM327 adapter. All calls are blocking — run them off the main thread. */
interface ObdTransport {
    fun connect()
    fun write(text: String)
    /** Reads until the ELM '>' prompt or timeout. Returns everything before the prompt. */
    fun readUntilPrompt(timeoutMs: Long): String
    fun close()
}

fun bluetoothAdapter(ctx: Context): BluetoothAdapter? =
    (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

/** Classic Bluetooth (SPP / RFCOMM) — the iCar Pro "Bluetooth 3.0" version. */
@SuppressLint("MissingPermission")
class ClassicTransport(private val ctx: Context, private val address: String) : ObdTransport {
    private var socket: BluetoothSocket? = null
    private val buf = StringBuilder()

    override fun connect() {
        val adapter = bluetoothAdapter(ctx) ?: throw IOException("No Bluetooth")
        if (!adapter.isEnabled) throw IOException("Bluetooth is off")
        val dev = adapter.getRemoteDevice(address)
        try { adapter.cancelDiscovery() } catch (_: Exception) {}
        val s = try {
            dev.createRfcommSocketToServiceRecord(SPP).also { it.connect() }
        } catch (e: IOException) {
            // Some ELM327 firmwares only answer on channel 1 directly.
            try {
                val m = dev.javaClass.getMethod("createRfcommSocket", Int::class.javaPrimitiveType)
                (m.invoke(dev, 1) as BluetoothSocket).also { it.connect() }
            } catch (e2: Exception) {
                throw IOException("Adapter not reachable (${e.message})")
            }
        }
        socket = s
    }

    override fun write(text: String) {
        val s = socket ?: throw IOException("Not connected")
        s.outputStream.write(text.toByteArray(Charsets.US_ASCII))
        s.outputStream.flush()
    }

    override fun readUntilPrompt(timeoutMs: Long): String {
        val input = socket?.inputStream ?: throw IOException("Not connected")
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        val tmp = ByteArray(256)
        while (SystemClock.elapsedRealtime() < deadline) {
            val p = buf.indexOf(">")
            if (p >= 0) {
                val out = buf.substring(0, p); buf.delete(0, p + 1); return out
            }
            if (input.available() > 0) {
                val n = input.read(tmp)
                if (n < 0) throw IOException("Stream closed")
                buf.append(String(tmp, 0, n, Charsets.US_ASCII))
            } else SystemClock.sleep(8)
        }
        val out = buf.toString(); buf.clear()
        throw TimeoutIOException(out)
    }

    override fun close() {
        try { socket?.close() } catch (_: Exception) {}
        socket = null
    }

    companion object {
        val SPP: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    }
}

class TimeoutIOException(val partial: String) : IOException("Adapter timeout")

/** Bluetooth Low Energy — the iCar Pro "Bluetooth 4.0" version. */
@SuppressLint("MissingPermission")
@Suppress("DEPRECATION")
class BleTransport(private val ctx: Context, private val address: String) : ObdTransport {
    private var gatt: BluetoothGatt? = null
    private var writeChar: BluetoothGattCharacteristic? = null
    private val buf = StringBuilder()
    private val lock = Object()
    @Volatile private var connected = false
    @Volatile private var lastStatus = 0
    private var connectLatch = CountDownLatch(1)
    private var servicesLatch = CountDownLatch(1)
    private var writeLatch = CountDownLatch(1)

    private val cb = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            lastStatus = status
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                connected = true; connectLatch.countDown()
            } else {
                connected = false; connectLatch.countDown(); servicesLatch.countDown(); writeLatch.countDown()
            }
        }
        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) { servicesLatch.countDown() }
        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            writeLatch.countDown()
        }
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            val v = c.value ?: return
            synchronized(lock) { buf.append(String(v, Charsets.US_ASCII)); lock.notifyAll() }
        }
        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
            writeLatch.countDown()
        }
    }

    override fun connect() {
        val adapter = bluetoothAdapter(ctx) ?: throw IOException("No Bluetooth")
        if (!adapter.isEnabled) throw IOException("Bluetooth is off")
        val dev = adapter.getRemoteDevice(address)
        connectLatch = CountDownLatch(1); servicesLatch = CountDownLatch(1)
        val g = dev.connectGatt(ctx, false, cb, BluetoothDevice.TRANSPORT_LE)
        gatt = g
        if (!connectLatch.await(12, TimeUnit.SECONDS)) { close(); throw IOException("Adapter not reachable (timeout)") }
        if (!connected) { close(); throw IOException("Adapter refused connection (GATT status $lastStatus)") }
        g.discoverServices()
        if (!servicesLatch.await(10, TimeUnit.SECONDS) || !connected) { close(); throw IOException("No services") }

        val chars = g.services.flatMap { it.characteristics }
        fun canNotify(c: BluetoothGattCharacteristic) =
            c.properties and (BluetoothGattCharacteristic.PROPERTY_NOTIFY or BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0
        fun canWrite(c: BluetoothGattCharacteristic) =
            c.properties and (BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0
        // Known ELM327 BLE layouts first (FFF1/FFF2 and FFE1), then anything that fits.
        val notify = chars.firstOrNull { it.uuid.toString().startsWith("0000fff1") && canNotify(it) }
            ?: chars.firstOrNull { it.uuid.toString().startsWith("0000ffe1") && canNotify(it) }
            ?: chars.firstOrNull { canNotify(it) && !it.uuid.toString().startsWith("00002a") }
            ?: run { close(); throw IOException("Not an OBD adapter") }
        val write = chars.firstOrNull { it.uuid.toString().startsWith("0000fff2") && canWrite(it) }
            ?: if (canWrite(notify)) notify else chars.firstOrNull { canWrite(it) && !it.uuid.toString().startsWith("00002a") }
            ?: run { close(); throw IOException("Not an OBD adapter") }
        writeChar = write

        g.setCharacteristicNotification(notify, true)
        notify.getDescriptor(CCCD)?.let { d ->
            d.value = if (notify.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0)
                BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE else BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
            writeLatch = CountDownLatch(1)
            g.writeDescriptor(d)
            writeLatch.await(3, TimeUnit.SECONDS)
        }
    }

    override fun write(text: String) {
        val g = gatt ?: throw IOException("Not connected")
        val c = writeChar ?: throw IOException("Not connected")
        if (!connected) throw IOException("Disconnected")
        // BLE packets are small: send in 20-byte chunks.
        text.toByteArray(Charsets.US_ASCII).toList().chunked(20).forEach { chunk ->
            c.value = chunk.toByteArray()
            writeLatch = CountDownLatch(1)
            if (!g.writeCharacteristic(c)) throw IOException("Write failed")
            writeLatch.await(2, TimeUnit.SECONDS)
        }
    }

    override fun readUntilPrompt(timeoutMs: Long): String {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        synchronized(lock) {
            while (true) {
                val p = buf.indexOf(">")
                if (p >= 0) { val out = buf.substring(0, p); buf.delete(0, p + 1); return out }
                if (!connected) throw IOException("Disconnected")
                val left = deadline - SystemClock.elapsedRealtime()
                if (left <= 0) { val out = buf.toString(); buf.clear(); throw TimeoutIOException(out) }
                lock.wait(left)
            }
        }
    }

    override fun close() {
        connected = false
        try { gatt?.disconnect(); gatt?.close() } catch (_: Exception) {}
        gatt = null
    }

    companion object {
        val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }
}
