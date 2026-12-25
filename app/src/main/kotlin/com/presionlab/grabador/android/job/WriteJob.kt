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
package com.presionlab.grabador.android.job

import android.content.Context
import android.hardware.usb.UsbManager
import com.presionlab.grabador.android.io.UriImage
import com.presionlab.grabador.android.usb.UsbStick
import com.presionlab.grabador.io.CancelToken
import com.presionlab.grabador.io.ImageSource
import com.presionlab.grabador.io.ProgressListener
import com.presionlab.grabador.io.UserFacingException
import com.presionlab.grabador.mac.BootScanner
import com.presionlab.grabador.mac.DmgImage
import com.presionlab.grabador.windows.WindowsWriter
import com.presionlab.grabador.write.CapacityCheck
import com.presionlab.grabador.write.RawWriter
import java.io.InputStream
import java.security.MessageDigest

/** Hace la grabación completa. Corre en el hilo del servicio. */
object WriteJob {
    /** Registro de la memoria de la grabación en curso (se llena aunque falle). */
    @Volatile var lastDiskDiag: (() -> String)? = null

    fun run(ctx: Context, r: Request, cancel: CancelToken, progress: ProgressListener): List<Row> {
        val manager = ctx.getSystemService(Context.USB_SERVICE) as UsbManager
        val stick = UsbStick.find(manager).firstOrNull { it.device.deviceName == r.deviceName }
            ?: throw UserFacingException("La memoria ya no está conectada. Conéctala de nuevo y vuelve a intentarlo.")
        if (!manager.hasPermission(stick.device)) throw UserFacingException("Android no dio permiso para usar la memoria. Vuelve a elegirla y acepta el aviso.")
        val src = UriImage.open(ctx, r.uri)
        try {
            lastDiskDiag = null
            val open = stick.open(manager, ctx)
            try {
                val disk = open.disk
                lastDiskDiag = { disk.diagnostics() }
                disk.onStatus = { JobState.notice(it) }
                // Antes de grabar: ¿guarda de verdad lo que dice? (memorias de capacidad falsa)
                CapacityCheck.run(disk, cancel, progress)
                val rows = ArrayList<Row>()
                when (r.module) {
                    Module.WINDOWS -> {
                        val info = WindowsWriter.inspect(src)
                        // Tras formatear, "desmontar y montar" la memoria por software antes de copiar.
                        // Partición de arranque UEFI:NTFS de Rufus (GPLv3), guardada en la app.
                        val uefi = ctx.assets.open("uefi-ntfs.img").use { it.readBytes() }
                        val opts = r.windowsOptions
                        val notes = try {
                            WindowsWriter.write(info, disk, cancel, progress, r.verify, uefi, opts) {
                                progress.onProgress(com.presionlab.grabador.io.Phase.PREPARING, 0, 1, "Reiniciando la memoria")
                                disk.softRemount()
                            }
                        } finally { opts?.forgetSecrets() }
                        rows.add(check(r.verify))
                        rows.add(capacityRow)
                        rows.add(Row("Formato", "NTFS, install.wim entero"))
                        rows.add(if (info.hasUefi) Row("Arranque", "UEFI, con UEFI:NTFS") else Row("Arranque", "Sin UEFI: puede no arrancar", Row.BAD))
                        if (info.label.isNotBlank()) rows.add(Row("Nombre de la memoria", info.label.take(32)))
                        if (opts != null) {
                            if (opts.skipMicrosoftAccount) rows.add(Row("Cuenta de Microsoft", "Se puede saltar"))
                            opts.user?.let { u -> rows.add(Row("Usuario local", "${u.name}, para ${u.installs} ${if (u.installs == 1) "equipo" else "equipos"}")) }
                            if (opts.bypassRequirements) rows.add(Row("Equipos no compatibles", "Sin requisitos de TPM, RAM ni procesador"))
                        }
                        for (n in notes) rows.add(Row("Nota", n))
                    }
                    Module.LINUX -> {
                        val sha = MessageDigest.getInstance("SHA-256")
                        RawWriter.write(SourceInput(src), src.size, disk, cancel, progress, r.verify) { b, n -> sha.update(b, 0, n) }
                        rows.add(check(r.verify))
                        rows.add(capacityRow)
                        rows.add(Row("Grabado", Fmt.size(src.size)))
                        rows.add(Row("SHA-256 de la imagen", hex(sha.digest())))
                    }
                    Module.MAC -> {
                        val dmg = DmgImage.open(src)
                        val scan = BootScanner()
                        dmg.open().use { input ->
                            RawWriter.write(input, dmg.outputSize, disk, cancel, progress, r.verify) { b, n -> scan.feed(b, n) }
                        }
                        rows.add(check(r.verify))
                        rows.add(capacityRow)
                        rows.add(when {
                            scan.foundBootEfi -> Row("Arranque", "Tiene boot.efi", Row.GOOD)
                            scan.foundPkgName -> Row("Arranque", "Solo trae un .pkg: no arranca", Row.BAD)
                            else -> Row("Arranque", "No encontré boot.efi: puede no arrancar", Row.BAD)
                        })
                    }
                }
                return rows
            } catch (e: Throwable) {
                // Se guarda el registro antes de cerrar la conexión.
                val d = disk0(open)
                lastDiskDiag = { d }
                throw e
            } finally {
                open.close()
            }
        } finally {
            src.close()
        }
    }

    private fun disk0(o: com.presionlab.grabador.android.usb.OpenStick): String = try { o.disk.diagnostics() } catch (e: Exception) { "" }

    private fun check(verify: Boolean) = if (verify) Row("Comprobación", "Todo coincide", Row.GOOD) else Row("Comprobación", "No se comprobó")

    /** Fila que dice que la capacidad de la memoria es real. */
    val capacityRow get() = Row("Capacidad", "Es real", Row.GOOD)

    private fun hex(b: ByteArray): String {
        val sb = StringBuilder(b.size * 2)
        for (x in b) { val v = x.toInt() and 0xff; sb.append("0123456789abcdef"[v shr 4]).append("0123456789abcdef"[v and 15]) }
        return sb.toString()
    }
}

/** Lee una imagen de principio a fin. */
class SourceInput(private val src: ImageSource) : InputStream() {
    private var pos = 0L
    override fun read(): Int { val b = ByteArray(1); return if (read(b, 0, 1) <= 0) -1 else b[0].toInt() and 0xff }
    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (pos >= src.size) return -1
        val n = src.read(pos, b, off, minOf(len.toLong(), src.size - pos).toInt())
        if (n > 0) pos += n
        return n
    }
}
