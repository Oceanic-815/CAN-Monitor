package com.canmonitor.app.data

import android.app.PendingIntent
import android.content.*
import android.hardware.usb.*
import androidx.core.content.ContextCompat
import com.hoho.android.usbserial.driver.*

data class Device(val id: Int, val model: String, val label: String, val serial: Boolean, val dfu: Boolean)

class Usb(private val context: Context, private val event: (String, Int) -> Unit) {
    private val manager = context.getSystemService(UsbManager::class.java)
    val permission = context.packageName + ".USB_PERMISSION"
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, intent: Intent) {
            val id = androidx.core.content.IntentCompat.getParcelableExtra(
                intent, UsbManager.EXTRA_DEVICE, UsbDevice::class.java)?.deviceId
            event(intent.action.orEmpty(), id ?: intent.getIntExtra("id",-1))
        }
    }
    fun register() {
        ContextCompat.registerReceiver(context,receiver,IntentFilter(permission).apply {
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }, ContextCompat.RECEIVER_NOT_EXPORTED)
    }
    fun release() = context.unregisterReceiver(receiver)
    private fun find(id: Int) = manager?.deviceList?.values?.find { it.deviceId == id }
    private fun driver(d: UsbDevice) = UsbSerialProber.getDefaultProber().probeDevice(d)
    fun devices() = manager?.deviceList?.values.orEmpty().map(::describe)
    private fun describe(d: UsbDevice): Device {
        val model = "%04X:%04X".format(d.vendorId,d.productId)
        val dfu = model == "0483:DF11" || (0 until d.interfaceCount).any {
            val intf = d.getInterface(it)
            intf.interfaceClass == 254 && intf.interfaceSubclass == 1 && intf.interfaceProtocol == 2
        }
        return Device(d.deviceId,model,listOfNotNull(d.manufacturerName,d.productName,model,d.deviceName)
            .joinToString("  "), runCatching { driver(d)?.ports?.size == 1 }.getOrDefault(false),dfu)
    }
    fun allowed(id: Int) = find(id)?.let { manager?.hasPermission(it) } == true
    fun request(id: Int) {
        val intent = Intent(permission).setPackage(context.packageName)
        // The immutable intent carries the device ID. Recheck the OS grant on receipt.
        intent.putExtra("id",id)
        manager!!.requestPermission(requireNotNull(find(id)), PendingIntent.getBroadcast(context,id,
            intent,PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
    }
    fun open(target: Device): AdapterPort {
        val d = requireNotNull(find(target.id))
        check(target.serial && !target.dfu && describe(d) == target && manager?.hasPermission(d) == true)
        val port = requireNotNull(driver(d)).ports.single()
        val connection = requireNotNull(manager!!.openDevice(d))
        try {
            port.open(connection)
            port.setParameters(115200,8,UsbSerialPort.STOPBITS_1,UsbSerialPort.PARITY_NONE)
            port.dtr = true
        } catch (e: Exception) {
            runCatching { port.close() }
            connection.close()
            throw e
        }
        return object : AdapterPort {
            override fun command(token: Control) = port.write((token.name+"\r").toByteArray(),500)
            override fun read(buffer: ByteArray) = port.read(buffer,100)
            override fun close() = port.close()
        }
    }
}
