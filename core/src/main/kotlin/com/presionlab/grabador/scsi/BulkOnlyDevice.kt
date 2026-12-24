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
package com.presionlab.grabador.scsi

import com.presionlab.grabador.io.BlockDevice
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Los dos extremos "bulk" de una memoria USB. En Android lo implementa
 * UsbDeviceConnection; en las pruebas, un USB simulado.
 */
interface BulkTransport {
    /** Envía datos al dispositivo. Devuelve los bytes enviados o un número negativo si falla. */
    fun bulkOut(buf: ByteArray, off: Int, len: Int, timeoutMs: Int): Int
    /** Recibe datos del dispositivo. Devuelve los bytes recibidos o un número negativo si falla. */
    fun bulkIn(buf: ByteArray, off: Int, len: Int, timeoutMs: Int): Int
    /** Reinicio de Bulk-Only (petición de clase 0xFF) y limpieza de los extremos detenidos. */
    fun resetRecovery() {}
    /** Limpia el "halt" de un extremo; true si funcionó. */
    fun clearHalt(inEndpoint: Boolean): Boolean = false
    /** false si el sistema ya no ve la memoria conectada. */
    fun isAttached(): Boolean = true
    /** Cierra y vuelve a abrir la conexión con la memoria; true si funcionó. */
    fun reopen(): Boolean = false
    /**
     * La memoria desapareció del sistema: espera hasta [waitMs] a que vuelva a aparecer
     * (la misma memoria, que se reinició) y se conecta de nuevo. true si lo logró.
     * Con [mustReplug], la memoria sigue conectada pero trabada: espera a que la persona
     * la desconecte y la vuelva a conectar.
     */
    fun reattach(waitMs: Long, mustReplug: Boolean = false): Boolean = false
    /**
     * Reinicio del puerto USB por software (como desconectar y conectar, sin tocarla).
     * Devuelve un texto con cómo se hizo, o null si el sistema no lo permite.
     */
    fun usbReset(): String? = null
    /** Datos técnicos de la conexión para el registro de diagnóstico. */
    fun describe(): String = ""
}

/** La memoria dejó de aparecer conectada (se soltó, o el teléfono le cortó la corriente). */
class StickGoneException(message: String) : IOException(message)

class ScsiException(message: String, val senseKey: Int = -1, val asc: Int = -1, val ascq: Int = -1) : IOException(message)

class InquiryInfo(val vendor: String, val product: String, val revision: String, val removable: Boolean) {
    val label: String get() = listOf(vendor, product).filter { it.isNotBlank() }.joinToString(" ").ifBlank { "Memoria USB" }
}

/**
 * Protocolo USB Mass Storage Bulk-Only (BOT) con comandos SCSI, como lo usan
 * EtchDroid y libaums. Así se escribe la memoria completa sin root.
 */
class BulkOnlyDevice(private val io: BulkTransport, private val lun: Int = 0) : BlockDevice {
    private var tag = 1
    private val cbw = ByteArray(31)
    private val csw = ByteArray(13)

    override var blockSize: Int = 512; private set
    override var blockCount: Long = 0; private set
    var inquiry: InquiryInfo = InquiryInfo("", "", "", true); private set

    /**
     * Límite por comando: 120 KiB como el valor seguro del kernel Linux (240 sectores).
     * Si la memoria se traba, se baja hasta 32 KiB para tratarla con más cuidado.
     */
    // 64 KiB desde el principio: con la Maxell, la grabación siguió estable después de bajar a 60 KiB.
    @Volatile var limitBytes = 64 * 1024; private set
    private var bytesSinceSync = 0L
    private var syncEvery = SYNC_EVERY
    var syncs = 0; private set
    override val maxTransferBytes: Int get() = limitBytes

    /** Avisos para la pantalla mientras se recupera la memoria (por ejemplo "Reconectando la memoria"). */
    @Volatile var onStatus: ((String) -> Unit)? = null

    /** Prepara la memoria: identificación, espera a que esté lista y lee la capacidad. */
    fun init() {
        inquiry = inquiry()
        waitReady()
        readCapacity()
    }

    // ---- Registro de diagnóstico: los últimos sucesos raros, con tiempos ----
    private val started = System.nanoTime()
    private val events = ArrayDeque<String>()
    var commands = 0L; private set
    // Cuánto tarda cada comando: sirve para ver si la memoria se iba poniendo lenta antes de fallar.
    private val recent = ArrayDeque<String>()
    private var slow1s = 0
    private var slow5s = 0
    private var maxMs = 0L
    private var totalMs = 0L
    /**
     * Copia de lo último que se escribió (hasta [REPLAY_BYTES]). Algunas memorias confirman una
     * escritura y la pierden si se reinician enseguida, porque seguía en su caché. Después de
     * cualquier recuperación se vuelve a escribir todo esto antes de seguir.
     */
    private val replay = ArrayDeque<Pair<Long, ByteArray>>()
    private var replayBytes = 0L
    private var needReplay = false
    var replays = 0; private set

    private fun remember(lba: Long, buf: ByteArray, off: Int, len: Int) {
        val copy = ByteArray(len)
        System.arraycopy(buf, off, copy, 0, len)
        replay.addLast(lba to copy)
        replayBytes += len
        while (replayBytes > REPLAY_BYTES && replay.size > 1) replayBytes -= replay.removeFirst().second.size
    }

    /** Vuelve a escribir lo reciente después de que la memoria se reinició. */
    private fun replayRecent() {
        if (replay.isEmpty()) return
        val first = replay.first().first
        var bytes = 0L
        val step = maxOf(1, limitBytes / blockSize)
        for ((lba, data) in replay) {
            val count = data.size / blockSize
            var done = 0
            while (done < count) {
                val n = minOf(step, count - done)
                checked("WRITE", writeCdb(lba + done, n), data, done * blockSize, n * blockSize, false, 30000)
                done += n
            }
            bytes += data.size
        }
        replays++
        note("volví a escribir lo último antes del fallo: ${bytes / 1024} KiB desde el bloque $first")
    }

    private fun pause(ms: Long) { try { Thread.sleep(ms) } catch (_: InterruptedException) { Thread.currentThread().interrupt() } }

    /** Reinicio Bulk-Only. La memoria puede perder lo que tenía en su caché, así que luego se reescribe lo último. */
    private fun botReset() { io.resetRecovery(); needReplay = true }

    private fun writeCdb(lba: Long, count: Int): ByteArray = cdb(true, lba, count)

    private fun cdb(write: Boolean, lba: Long, count: Int): ByteArray {
        val cb: ByteArray
        if (lba + count <= 0xffffffffL && count <= 0xffff) {
            cb = ByteArray(10)
            cb[0] = (if (write) 0x2a else 0x28).toByte()
            putBe32(cb, 2, lba)
            cb[7] = (count shr 8).toByte(); cb[8] = count.toByte()
        } else {
            cb = ByteArray(16)
            cb[0] = (if (write) 0x8a else 0x88).toByte()
            putBe32(cb, 2, lba ushr 32); putBe32(cb, 6, lba)
            putBe32(cb, 10, count.toLong())
        }
        return cb
    }

    /** Qué paso de recuperación hizo volver a la memoria, y cuántas veces. */
    private val revived = LinkedHashMap<String, Int>()
    var retries = 0; private set
    private var lastLba = -1L

    private fun now() = (System.nanoTime() - started) / 1_000_000

    fun note(s: String) {
        synchronized(events) {
            events.addLast("[${now()} ms] $s")
            while (events.size > 120) events.removeFirst()
        }
    }

    /** Texto para el registro que la persona puede compartir. */
    fun diagnostics(): String {
        val sb = StringBuilder()
        sb.append("Memoria: ").append(inquiry.label).append(" rev ").append(inquiry.revision)
            .append(", ").append(blockCount).append(" bloques de ").append(blockSize).append(" bytes\n")
        val d = io.describe(); if (d.isNotEmpty()) sb.append("Conexión: ").append(d).append('\n')
        sb.append("Comandos: ").append(commands).append(", reintentos: ").append(retries).append(", último bloque: ").append(lastLba)
            .append(", envío actual: ").append(limitBytes / 1024).append(" KiB\n")
        sb.append("Tiempos: promedio ").append(if (commands > 0) totalMs / commands else 0).append(" ms, máximo ").append(maxMs)
            .append(" ms, más de 1 s: ").append(slow1s).append(", más de 5 s: ").append(slow5s).append('\n')
        if (syncs > 0) sb.append("Pausas para vaciar la caché: ").append(syncs).append('\n')
        if (replays > 0) sb.append("Reescrituras de lo último tras recuperar: ").append(replays).append('\n')
        if (revived.isNotEmpty()) sb.append("Recuperaciones: ").append(revived.entries.joinToString(", ") { "${it.key} ${it.value}" }).append('\n')
        synchronized(events) { if (recent.isNotEmpty()) { sb.append("Últimos comandos:\n"); for (r in recent) sb.append("  ").append(r).append('\n') } }
        synchronized(events) { for (e in events) sb.append(e).append('\n') }
        return sb.toString()
    }

    private fun nextTag(): Int { tag = if (tag == Int.MAX_VALUE) 1 else tag + 1; return tag }

    /**
     * Ejecuta un comando. [dataIn] true si el dispositivo envía datos.
     * Devuelve el estado del CSW (0 = bien, 1 = falló).
     */
    fun command(cb: ByteArray, data: ByteArray?, dataOff: Int, dataLen: Int, dataIn: Boolean, timeoutMs: Int = 20000): Int {
        commands++
        val t = nextTag()
        val bb = ByteBuffer.wrap(cbw).order(ByteOrder.LITTLE_ENDIAN)
        java.util.Arrays.fill(cbw, 0)
        bb.putInt(0, CBW_SIGNATURE)
        bb.putInt(4, t)
        bb.putInt(8, dataLen)
        cbw[12] = if (dataIn) 0x80.toByte() else 0
        cbw[13] = lun.toByte()
        cbw[14] = cb.size.toByte()
        System.arraycopy(cb, 0, cbw, 15, cb.size)
        sendCbw(timeoutMs)

        var sentAll = true
        if (dataLen > 0 && data != null) {
            if (dataIn) {
                val n = transferIn(data, dataOff, dataLen, timeoutMs, allowShort = true)
                if (n < 0) {
                    // El extremo se detuvo: se limpia y se lee el CSW igual.
                    io.clearHalt(true)
                }
            } else {
                sentAll = sendData(data, dataOff, dataLen, timeoutMs)
            }
        }
        // Tras un STALL la memoria ya debería tener listo el estado: no hace falta esperar tanto.
        val st = readCsw(t, if (sentAll) timeoutMs else minOf(timeoutMs, 5000))
        // Si la memoria cortó los datos pero dice que todo bien, igual se trata como fallo.
        return if (!sentAll && st == 0) 1 else st
    }

    private fun readCsw(expectedTag: Int, timeoutMs: Int): Int {
        var n = io.bulkIn(csw, 0, 13, timeoutMs)
        if (n < 0) {
            io.clearHalt(true)
            n = io.bulkIn(csw, 0, 13, minOf(timeoutMs, 5000))
        }
        if (n != 13) {
            botReset()
            throw IOException("La memoria no respondió al comando (CSW $n bytes)")
        }
        val bb = ByteBuffer.wrap(csw).order(ByteOrder.LITTLE_ENDIAN)
        if (bb.getInt(0) != CSW_SIGNATURE || bb.getInt(4) != expectedTag) {
            botReset()
            throw IOException("Respuesta USB inválida")
        }
        val status = csw[12].toInt() and 0xff
        if (status == 2) {
            botReset()
            throw IOException("Error de fase USB; la memoria se reinició")
        }
        return status
    }

    /** Envía el CBW. Si el extremo está detenido, hace el reinicio de Bulk-Only y prueba una vez más. */
    private fun sendCbw(timeoutMs: Int) {
        for (attempt in 0 until 2) {
            val t0 = now()
            val n = io.bulkOut(cbw, 0, 31, timeoutMs)
            if (n == 31) return
            val took = now() - t0
            note("envío CBW devolvió $n tras $took ms")
            botReset()
            if (took >= timeoutMs - 500) throw IOException("Falló el envío por USB (CBW, la memoria no respondió en ${took / 1000} s)")
        }
        throw IOException("Falló el envío por USB (CBW, error inmediato)")
    }

    /**
     * Envía los datos de un comando. Si la memoria detiene el extremo (STALL), la norma
     * Bulk-Only (6.7.3) dice: limpiar el halt y leer el CSW, sin volver a mandar los datos.
     * Devuelve false en ese caso; el CSW dirá que el comando falló y por qué.
     */
    private fun sendData(buf: ByteArray, off: Int, len: Int, timeoutMs: Int): Boolean {
        var done = 0
        while (done < len) {
            val t0 = now()
            val n = io.bulkOut(buf, off + done, len - done, timeoutMs)
            if (n <= 0) {
                val took = now() - t0
                note("envío datos devolvió $n tras $took ms ($done de $len bytes enviados)")
                if (took >= timeoutMs - 500) {
                    botReset()
                    throw IOException("Falló el envío por USB (datos, la memoria no respondió en ${took / 1000} s)")
                }
                note("limpiar halt de salida: ${io.clearHalt(false)}; leer el estado del comando")
                return false
            }
            done += n
        }
        return true
    }

    private fun transferIn(buf: ByteArray, off: Int, len: Int, timeoutMs: Int, allowShort: Boolean): Int {
        var done = 0
        while (done < len) {
            val n = io.bulkIn(buf, off + done, len - done, timeoutMs)
            if (n < 0) return if (done > 0) done else -1
            done += n
            if (n == 0 || (allowShort && n % 512 != 0)) break
        }
        return done
    }

    /** Ejecuta y, si falla, pide el "sense" para explicar el error. */
    private fun checked(name: String, cb: ByteArray, data: ByteArray?, off: Int, len: Int, dataIn: Boolean, timeoutMs: Int = 20000) {
        val st = command(cb, data, off, len, dataIn, timeoutMs)
        if (st != 0) {
            val s = requestSense()
            throw ScsiException("$name falló (sense ${hex(s[0])}/${hex(s[1])}/${hex(s[2])})", s[0], s[1], s[2])
        }
    }

    /** Devuelve [senseKey, asc, ascq]. */
    fun requestSense(): IntArray {
        val data = ByteArray(18)
        val cb = byteArrayOf(0x03, 0, 0, 0, 18, 0)
        val st = command(cb, data, 0, 18, true)
        if (st != 0) return intArrayOf(-1, -1, -1)
        return intArrayOf(data[2].toInt() and 0x0f, data[12].toInt() and 0xff, data[13].toInt() and 0xff)
    }

    fun inquiry(): InquiryInfo {
        val data = ByteArray(36)
        checked("INQUIRY", byteArrayOf(0x12, 0, 0, 0, 36, 0), data, 0, 36, true)
        fun s(a: Int, b: Int) = String(data, a, b - a, Charsets.US_ASCII).trim { it <= ' ' }
        return InquiryInfo(s(8, 16), s(16, 32), s(32, 36), (data[1].toInt() and 0x80) != 0)
    }

    fun testUnitReady(timeoutMs: Int = 20000): Boolean = command(ByteArray(6), null, 0, 0, false, timeoutMs) == 0

    private fun waitReady() {
        for (i in 0 until 20) {
            if (testUnitReady()) return
            val s = requestSense()
            // 2/3A = sin medio (lector de tarjetas vacío)
            if (s[0] == 2 && s[1] == 0x3a) throw ScsiException("No hay tarjeta o medio en el lector", s[0], s[1], s[2])
            try { Thread.sleep(250) } catch (_: InterruptedException) { Thread.currentThread().interrupt(); break }
        }
    }

    fun readCapacity() {
        val d = ByteArray(8)
        checked("READ CAPACITY", byteArrayOf(0x25, 0, 0, 0, 0, 0, 0, 0, 0, 0), d, 0, 8, true)
        val bb = ByteBuffer.wrap(d).order(ByteOrder.BIG_ENDIAN)
        val last = bb.getInt(0).toLong() and 0xffffffffL
        var bs = bb.getInt(4)
        var count = last + 1
        if (last == 0xffffffffL) {
            val d16 = ByteArray(32)
            val cb = ByteArray(16); cb[0] = 0x9e.toByte(); cb[1] = 0x10; cb[13] = 32
            checked("READ CAPACITY(16)", cb, d16, 0, 32, true)
            val b16 = ByteBuffer.wrap(d16).order(ByteOrder.BIG_ENDIAN)
            count = b16.getLong(0) + 1
            bs = b16.getInt(8)
        }
        if (bs <= 0 || bs > 65536 || bs % 512 != 0) throw IOException("Tamaño de bloque raro: $bs")
        blockSize = bs
        blockCount = count
    }

    override fun read(lba: Long, buf: ByteArray, off: Int, count: Int) {
        rw(false, lba, buf, off, count)
    }

    override fun write(lba: Long, buf: ByteArray, off: Int, count: Int) {
        rw(true, lba, buf, off, count)
    }

    private fun rw(write: Boolean, lba: Long, buf: ByteArray, off: Int, count: Int) {
        require(count > 0)
        if (lba < 0 || lba + count > blockCount) throw IOException("Fuera de la memoria: bloque $lba + $count de $blockCount")
        val len = count * blockSize
        val cb = cdb(write, lba, count)
        lastLba = lba
        var attempt = 0
        var reattached = 0
        while (true) {
            try {
                if (needReplay) {
                    needReplay = false
                    try { replayRecent() } catch (x: IOException) { needReplay = true; throw x }
                }
                val t0 = now()
                checked(if (write) "WRITE" else "READ", cb, buf, off, len, !write, 30000)
                track(write, lba, count, now() - t0)
                if (write) {
                    remember(lba, buf, off, len)
                    bytesSinceSync += len
                    if (bytesSinceSync >= syncEvery) {
                        // Pausa breve para que la memoria vacíe su caché antes de que se llene y se trabe.
                        bytesSinceSync = 0
                        flush(); syncs++
                        pause(SYNC_PAUSE_MS)
                    }
                }
                if (attempt > 0) onStatus?.invoke("")
                return
            } catch (e: IOException) {
                if (e is StickGoneException) throw e
                attempt++
                retries++
                note("${if (write) "WRITE" else "READ"} bloque $lba x$count falló (intento $attempt): ${e.message}")
                onStatus?.invoke("La memoria dejó de responder; reintentando")
                if (!io.isAttached()) {
                    note("la memoria ya no aparece conectada; esperando a que vuelva")
                    onStatus?.invoke("La memoria se desconectó: vuelve a conectarla para seguir")
                    if (reattached < 4 && io.reattach(180_000)) {
                        reattached++
                        note("la memoria volvió a conectarse")
                        try { reinitAfterReattach() } catch (x: IOException) { note("no se pudo preparar de nuevo: ${x.message}"); throw gone() }
                        needReplay = true
                    } else {
                        throw gone()
                    }
                } else if (attempt >= STUCK_ATTEMPTS) {
                    // Sigue conectada pero no responde a nada: está trabada. Android no deja reiniciar
                    // el puerto USB (la computadora sí lo hace sola), así que se le pide a la persona.
                    note("la memoria está trabada; se pide desconectarla y volver a conectarla")
                    onStatus?.invoke("La memoria se trabó: desconéctala y vuelve a conectarla para seguir")
                    if (reattached < 4 && io.reattach(180_000, mustReplug = true)) {
                        reattached++
                        attempt = 0
                        note("la memoria volvió a conectarse")
                        revived["desconectar y conectar a mano"] = (revived["desconectar y conectar a mano"] ?: 0) + 1
                        onStatus?.invoke("Siguiendo donde iba")
                        try { reinitAfterReattach() } catch (x: IOException) { note("no se pudo preparar de nuevo: ${x.message}"); throw gone() }
                        needReplay = true
                    } else {
                        throw IOException("La memoria se trabó y no se volvió a conectar a tiempo", e)
                    }
                } else {
                    // Error pasajero: se prueba de lo más suave a lo más fuerte, sin tocar la memoria.
                    try { Thread.sleep(BACKOFF_MS[minOf(attempt - 1, BACKOFF_MS.size - 1)]) } catch (_: InterruptedException) { throw e }
                    val step = when (attempt) {
                        1 -> { botReset(); "reinicio de la memoria (Bulk-Only)" }
                        2 -> { note("reabrir la conexión: ${io.reopen()}"); "cerrar y abrir la conexión" }
                        else -> {
                            onStatus?.invoke("Reiniciando la conexión USB")
                            val how = io.usbReset()
                            note("reinicio del puerto USB: ${how ?: "Android no lo permite"}")
                            if (how != null) { try { Thread.sleep(1500) } catch (_: InterruptedException) {}; note("reabrir tras el reinicio: ${io.reopen()}") }
                            if (how != null) "reinicio del puerto USB ($how)" else "cerrar y abrir la conexión otra vez"
                        }
                    }
                    if (recoverReady()) { revived[step] = (revived[step] ?: 0) + 1; note("volvió con: $step") }
                    needReplay = true
                }
                // Después de un tropiezo se va más despacio: pausa y vaciado de caché más seguido.
                if (syncEvery > SYNC_EVERY_CAREFUL) { syncEvery = SYNC_EVERY_CAREFUL; note("desde ahora, una pausa cada ${syncEvery shr 20} MB") }
                pause(1000)
                // A partir de ahora, pedazos más chicos: algunas memorias se traban con envíos grandes.
                if (limitBytes > 32 * 1024) {
                    limitBytes = maxOf(32 * 1024, limitBytes / 2 / blockSize * blockSize)
                    note("bajo el tamaño de cada envío a ${limitBytes / 1024} KiB")
                }
                if (len > limitBytes) {
                    val step = limitBytes / blockSize
                    var done = 0
                    while (done < count) {
                        val n = minOf(step, count - done)
                        rw(write, lba + done, buf, off + done * blockSize, n)
                        done += n
                    }
                    onStatus?.invoke("")
                    return
                }
            }
        }
    }

    private fun track(write: Boolean, lba: Long, count: Int, ms: Long) {
        totalMs += ms
        if (ms > maxMs) maxMs = ms
        if (ms > 1000) slow1s++
        if (ms > 5000) slow5s++
        synchronized(events) {
            recent.addLast("[${now()} ms] ${if (write) "W" else "R"} $lba x$count ${ms} ms")
            while (recent.size > 20) recent.removeFirst()
        }
        if (ms > 1000) note("${if (write) "WRITE" else "READ"} bloque $lba tardó $ms ms")
    }

    /**
     * "Desmontar y volver a montar" sin tocar la memoria: vaciar su caché, reinicio de
     * Bulk-Only, cerrar y abrir la conexión, reinicio del puerto USB si Android lo deja,
     * y preparar la memoria de nuevo. Devuelve lo que se hizo, para el registro.
     */
    fun softRemount(): String {
        val done = ArrayList<String>()
        flush(); done.add("caché vaciada")
        botReset(); done.add("reinicio Bulk-Only")
        if (io.reopen()) done.add("conexión reabierta")
        val how = io.usbReset()
        if (how != null) {
            done.add("reinicio del puerto USB ($how)")
            try { Thread.sleep(1500) } catch (_: InterruptedException) {}
            if (io.reopen()) done.add("conexión reabierta otra vez")
        } else done.add("reinicio del puerto USB no permitido")
        try {
            if (!io.isAttached() && io.reattach(30_000)) done.add("volvió a conectarse")
            reinitAfterReattach(); done.add("lista")
        } catch (e: IOException) {
            done.add("no respondió al preparar: ${e.message}")
        }
        // Si la memoria perdió algo de su caché al reiniciarse, se vuelve a escribir lo último.
        needReplay = true
        val r = done.joinToString(", ")
        note("desmontar y montar tras formatear: $r")
        return r
    }

    private fun gone() = StickGoneException("La memoria dejó de responder y se apagó a mitad de la grabación, y no volvió a conectarse. Pasa con memorias defectuosas, que se calientan o que piden más corriente de la que da el teléfono. Prueba con otra memoria de una marca conocida.")

    /** La memoria volvió tras desaparecer: identificarla de nuevo y revisar que sea la misma. */
    private fun reinitAfterReattach() {
        val before = blockCount
        inquiry = inquiry()
        waitReady()
        readCapacity()
        if (blockCount != before) throw IOException("volvió con otro tamaño ($blockCount en vez de $before bloques)")
    }

    /** Tras un error, espera a que la memoria vuelva a responder. Si no responde, el siguiente intento lo dirá. */
    private fun recoverReady(): Boolean {
        for (i in 0 until 10) {
            try {
                if (testUnitReady(3000)) { note("la memoria volvió a responder"); return true }
                requestSense()
            } catch (e: IOException) {
                note("todavía no responde: ${e.message}")
                botReset()
            }
            try { Thread.sleep(500) } catch (_: InterruptedException) { return false }
        }
        return false
    }

    override fun flush() {
        // No todas las memorias lo aceptan; si falla, no es grave.
        try { command(byteArrayOf(0x35, 0, 0, 0, 0, 0, 0, 0, 0, 0), null, 0, 0, false, 60000) } catch (_: IOException) {}
    }

    override fun close() {}

    companion object {
        private const val STUCK_ATTEMPTS = 4
        private const val REPLAY_BYTES = 16L shl 20
        private const val SYNC_EVERY = 64L shl 20
        private const val SYNC_EVERY_CAREFUL = 16L shl 20
        private const val SYNC_PAUSE_MS = 150L
        private val BACKOFF_MS = longArrayOf(1000, 2000, 3000, 5000, 8000)
        const val CBW_SIGNATURE = 0x43425355
        const val CSW_SIGNATURE = 0x53425355
        private fun hex(v: Int) = if (v < 0) "?" else Integer.toHexString(v)
        private fun putBe32(b: ByteArray, at: Int, v: Long) {
            b[at] = (v ushr 24).toByte(); b[at + 1] = (v ushr 16).toByte(); b[at + 2] = (v ushr 8).toByte(); b[at + 3] = v.toByte()
        }
    }
}
