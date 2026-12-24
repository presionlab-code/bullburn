/*
 * Bullburn by PresionLAB - grabador de memorias USB
 * Copyright (C) 2026 PresionLAB
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */
package com.presionlab.grabador.android.usb

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.os.Build
import com.presionlab.grabador.scsi.BulkOnlyDevice
import com.presionlab.grabador.scsi.BulkTransport
import java.io.Closeable
import java.io.IOException

/** Una memoria USB conectada por OTG que habla Bulk-Only (clase 8, subclase 6, protocolo 0x50). */
class UsbStick(val device: UsbDevice, val iface: UsbInterface, private val inEp: UsbEndpoint, private val outEp: UsbEndpoint) {
    val inEndpoint: UsbEndpoint get() = inEp
    val outEndpoint: UsbEndpoint get() = outEp

    /** Abre la memoria y devuelve el disco listo. Necesita permiso de USB. */
    fun open(manager: UsbManager, context: android.content.Context? = null): OpenStick {
        val conn = manager.openDevice(device) ?: throw IOException("Android no dejó abrir la memoria. Desconéctala y vuelve a conectarla.")
        // force=true suelta la memoria del sistema si Android la tenía montada.
        if (!conn.claimInterface(iface, true)) {
            conn.close()
            throw IOException("No se pudo tomar la memoria. Cierra otras apps que la usen y vuelve a conectarla.")
        }
        val transport = AndroidBulkTransport(manager, device, conn, iface, inEp, outEp)
        transport.context = context?.applicationContext
        val disk = BulkOnlyDevice(transport)
        try {
            disk.init()
        } catch (e: Exception) {
            transport.close()
            throw e
        }
        return OpenStick(transport, disk)
    }

    companion object {
        /** Busca las memorias USB conectadas. */
        fun find(manager: UsbManager): List<UsbStick> {
            val out = ArrayList<UsbStick>()
            for (dev in manager.deviceList.values) {
                for (i in 0 until dev.interfaceCount) {
                    val itf = dev.getInterface(i)
                    if (itf.interfaceClass != UsbConstants.USB_CLASS_MASS_STORAGE) continue
                    if (itf.interfaceSubclass != 6 || itf.interfaceProtocol != 0x50) continue
                    var ein: UsbEndpoint? = null
                    var eout: UsbEndpoint? = null
                    for (e in 0 until itf.endpointCount) {
                        val ep = itf.getEndpoint(e)
                        if (ep.type != UsbConstants.USB_ENDPOINT_XFER_BULK) continue
                        if (ep.direction == UsbConstants.USB_DIR_IN) ein = ep else eout = ep
                    }
                    if (ein != null && eout != null) { out.add(UsbStick(dev, itf, ein, eout)); break }
                }
            }
            return out
        }
    }
}

class OpenStick(private val transport: AndroidBulkTransport, val disk: BulkOnlyDevice) : Closeable {
    override fun close() = transport.close()
}

/** Transferencias bulk por la API USB Host de Android (sin root). */
class AndroidBulkTransport(
    private val manager: UsbManager,
    @Volatile private var device: UsbDevice,
    @Volatile private var conn: UsbDeviceConnection,
    @Volatile private var iface: UsbInterface,
    @Volatile private var inEp: UsbEndpoint,
    @Volatile private var outEp: UsbEndpoint,
) : BulkTransport, Closeable {
    /** Para pedir permiso de nuevo si la memoria vuelve con otro nombre. */
    var context: android.content.Context? = null
    private companion object { const val USBDEVFS_RESET = 0x5514 } // _IO('U', 20)

    // Antes de Android 9 bulkTransfer acepta como máximo 16 KiB por llamada y no tiene offset.
    private val maxChunk = if (Build.VERSION.SDK_INT >= 28) 1 shl 20 else 16384

    override fun bulkOut(buf: ByteArray, off: Int, len: Int, timeoutMs: Int): Int {
        val n = minOf(len, maxChunk)
        return conn.bulkTransfer(outEp, buf, off, n, timeoutMs)
    }

    override fun bulkIn(buf: ByteArray, off: Int, len: Int, timeoutMs: Int): Int {
        val n = minOf(len, maxChunk)
        return conn.bulkTransfer(inEp, buf, off, n, timeoutMs)
    }

    override fun clearHalt(inEndpoint: Boolean): Boolean {
        val ep = if (inEndpoint) inEp else outEp
        // CLEAR_FEATURE(ENDPOINT_HALT)
        return conn.controlTransfer(0x02, 0x01, 0, ep.address, null, 0, 5000) >= 0
    }

    override fun isAttached(): Boolean = try {
        manager.deviceList.values.any { it.deviceName == device.deviceName }
    } catch (e: Exception) { true }

    override fun reopen(): Boolean {
        if (!isAttached()) return false
        try { conn.releaseInterface(iface) } catch (_: Exception) {}
        try { conn.close() } catch (_: Exception) {}
        val c = try { manager.openDevice(device) } catch (e: Exception) { null } ?: return false
        if (!c.claimInterface(iface, true)) { c.close(); return false }
        conn = c
        return true
    }

    override fun reattach(waitMs: Long, mustReplug: Boolean): Boolean {
        val vid = device.vendorId
        val pid = device.productId
        val oldName = device.deviceName
        try { conn.releaseInterface(iface) } catch (_: Exception) {}
        try { conn.close() } catch (_: Exception) {}
        val end = android.os.SystemClock.elapsedRealtime() + waitMs
        var asked = false
        // Si la memoria sigue conectada pero trabada, primero hay que verla desaparecer.
        var seenGone = !mustReplug
        while (android.os.SystemClock.elapsedRealtime() < end) {
            val again = try { UsbStick.find(manager) } catch (e: Exception) { emptyList() }
                .firstOrNull { it.device.vendorId == vid && it.device.productId == pid }
            if (again == null) seenGone = true
            else if (!seenGone && again.device.deviceName != oldName) seenGone = true
            if (again != null && seenGone) {
                if (!manager.hasPermission(again.device)) {
                    // Volvió como un dispositivo nuevo: Android pide permiso otra vez (una sola vez).
                    val ctx = context
                    if (!asked && ctx != null) { asked = true; try { UsbPermission.request(ctx, again.device) {} } catch (_: Exception) {} }
                } else {
                    val c = try { manager.openDevice(again.device) } catch (e: Exception) { null }
                    if (c != null && c.claimInterface(again.iface, true)) {
                        device = again.device; conn = c; iface = again.iface; inEp = again.inEndpoint; outEp = again.outEndpoint
                        return true
                    }
                    c?.close()
                }
            }
            try { Thread.sleep(500) } catch (_: InterruptedException) { return false }
        }
        return false
    }

    override fun usbReset(): String? {
        // 1) UsbDeviceConnection.resetDevice(): existe desde Android 10 pero no está en el SDK
        //    público; se intenta por reflexión y, si el sistema lo bloquea, se sigue.
        try {
            val m = UsbDeviceConnection::class.java.getMethod("resetDevice")
            if (m.invoke(conn) == true) return "resetDevice"
        } catch (_: Throwable) {}
        // 2) La misma orden del kernel (USBDEVFS_RESET) sobre la conexión que ya está abierta.
        try {
            val pfd = android.os.ParcelFileDescriptor.fromFd(conn.fileDescriptor)
            try {
                val m = Class.forName("android.system.Os").getMethod("ioctlInt", java.io.FileDescriptor::class.java, Int::class.javaPrimitiveType)
                m.invoke(null, pfd.fileDescriptor, USBDEVFS_RESET)
                return "USBDEVFS_RESET"
            } finally { pfd.close() }
        } catch (_: Throwable) {}
        return null
    }

    override fun describe(): String {
        val ver = com.presionlab.grabador.android.Compat.usbVersion(device)?.let { " USB $it" } ?: ""
        return String.format(java.util.Locale.US, "%04x:%04x%s, interfaz %d, paquete entrada %d / salida %d, bloque máximo por llamada %d",
            device.vendorId, device.productId, ver, iface.id, inEp.maxPacketSize, outEp.maxPacketSize, maxChunk)
    }

    override fun close() {
        try { conn.releaseInterface(iface) } catch (_: Exception) {}
        try { conn.close() } catch (_: Exception) {}
    }

    override fun resetRecovery() {
        // Bulk-Only Mass Storage Reset + limpiar ambos extremos (USB MSC BOT 5.3.4)
        conn.controlTransfer(0x21, 0xff, 0, iface.id, null, 0, 5000)
        clearHalt(true)
        clearHalt(false)
    }
}
