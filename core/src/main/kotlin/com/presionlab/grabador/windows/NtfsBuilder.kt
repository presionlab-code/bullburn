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
package com.presionlab.grabador.windows

import com.presionlab.grabador.io.BlockDevice
import com.presionlab.grabador.io.BlockIo
import com.presionlab.grabador.io.CancelToken
import com.presionlab.grabador.io.UserFacingException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Crea desde cero una memoria como la que hace Rufus para Windows en modo NTFS:
 * una tabla MBR con una partición NTFS (todos los archivos de la ISO, sin partir
 * install.wim) y al final una partición pequeña con el cargador UEFI:NTFS, que
 * permite arrancar desde NTFS en una PC con UEFI.
 *
 * El NTFS sigue lo que hace mkntfs (ntfs-3g): los registros del sistema salen de
 * una plantilla de mkntfs y los archivos se guardan como los guarda ntfs-3g. Todo
 * se acomoda de forma contigua, así que cada parte del disco se escribe una vez.
 */
class NtfsBuilder(private val dev: BlockDevice, private val label: String, private val uefiImage: ByteArray?) {
    private val tpl = NtfsTemplate.instance
    private val bps = dev.blockSize
    private val cs = 4096
    private val recSize = 1024
    private val indexBlock = 4096

    private val partStart: Long = (1L shl 20) / bps
    private val uefiSectors: Long = if (uefiImage == null) 0 else (uefiImage.size.toLong() + bps - 1) / bps
    private val uefiStart: Long
    private val partSectors: Long
    /** Clústeres del volumen NTFS (sin contar el sector de arranque de respaldo). */
    private val nrClusters: Long
    private val now = ntTime(System.currentTimeMillis())
    private val serial = System.nanoTime() xor 0x4255_4c4c_4255_524eL

    init {
        if (dev.sizeBytes < 256L shl 20) throw UserFacingException("La memoria es demasiado pequeña.")
        if (bps > cs || cs % bps != 0) throw UserFacingException("Esta memoria usa sectores de $bps bytes, que no puedo formatear en NTFS.")
        val end = dev.blockCount
        uefiStart = if (uefiImage == null) end else (end - uefiSectors) / ((1L shl 20) / bps) * ((1L shl 20) / bps)
        partSectors = uefiStart - partStart
        nrClusters = (partSectors - 1) * bps / cs
        if (dev.blockCount > 0xffffffffL) throw UserFacingException("La memoria es demasiado grande para una tabla MBR.")
    }

    /** Bytes disponibles para archivos (aproximado: descuenta lo fijo del sistema). */
    val capacityBytes: Long get() = (nrClusters - 64L * 1024 * 1024 / cs - 2048) * cs

    // ---------- árbol ----------

    private inner class Node(val src: FatNode, val parent: Node?) {
        var number = 0L
        val isDir get() = src is FatNode.Dir
        val size get() = (src as? FatNode.File)?.size ?: 0L
        var children = ArrayList<Node>()
        var lcn = 0L                 // archivos: primer clúster
        var clusters = 0L
        // carpetas
        var indexBlocks = ArrayList<IndexNodeOut>()
        var rootEntries: ByteArray? = null
        var rootIsLarge = false
        var indexLcn = 0L
        val allocBytes get() = clusters * cs
    }

    /** Una entrada de índice ($I30) ya armada. */
    private class Entry(val ref: Long, val key: ByteArray, val name: String) {
        var child: IndexNodeOut? = null
        fun size(internal: Boolean) = NtfsAttr.align8(16 + key.size) + if (internal) 8 else 0
    }

    private class IndexNodeOut(val entries: List<Entry>, val endChild: IndexNodeOut?) {
        var vcn = -1L
        val internal get() = endChild != null
        fun bytes(): Int = entries.sumOf { it.size(internal) } + if (internal) 24 else 16
    }

    // ---------- armado ----------

    fun build(root: FatNode.Dir, cancel: CancelToken, onData: (Long) -> Unit, onFormatted: (() -> Unit)? = null) {
        // 1) Números de registro: los del usuario empiezan en 64, como en ntfs-3g.
        val rootNode = Node(root, null); rootNode.number = 5
        val all = ArrayList<Node>()
        val queue = ArrayDeque<Node>(); queue.add(rootNode)
        var nextRec = 64L
        while (queue.isNotEmpty()) {
            val d = queue.removeFirst()
            for (c in (d.src as FatNode.Dir).children) {
                val n = Node(c, d); n.number = nextRec++
                d.children.add(n); all.add(n)
                if (c is FatNode.Dir) queue.add(n)
            }
        }
        val dirs = ArrayList<Node>(); dirs.add(rootNode); all.filterTo(dirs) { it.isDir }
        val totalRecords = ((nextRec + 15) / 16) * 16        // un poco de holgura
        val mftBytes = totalRecords * recSize
        val mftClusters = (mftBytes + cs - 1) / cs
        val mftBitmapBytes = (totalRecords + 63) / 64 * 8
        val mftBitmapClusters = (mftBitmapBytes + cs - 1) / cs

        // 2) Lugar de cada cosa en el disco
        var next = 2L
        val mftBitmapLcn = next; next += mftBitmapClusters
        next = maxOf(next, 4L)
        val mftLcn = next; next += mftClusters
        val mirrLcn = next; next += 1
        val logBytes = logFileSize(nrClusters * cs)
        val logLcn = next; next += logBytes / cs
        val attrDefLcn = next; next += (tpl.attrDef.size + cs - 1) / cs
        val rootSdLcn = next; next += (tpl.rootSd.size + cs - 1) / cs
        val sdsLcn = next; next += (tpl.sds.size + cs - 1) / cs
        val upcaseLcn = next; next += (tpl.upcaseBytes.size + cs - 1) / cs
        val bitmapBytes = (nrClusters + 63) / 64 * 8
        val bitmapLcn = next; next += (bitmapBytes + cs - 1) / cs

        // Archivos: tamaños conocidos; las carpetas se arman después (dependen de los nombres).
        // Primero se arman los índices para saber cuántos bloques ocupan.
        val systemFn = HashMap<Int, NtfsRecord>()
        val sysRecords = buildSystemRecords(systemFn)
        for (d in dirs) buildIndex(d, if (d === rootNode) sysRecords else emptyList())
        for (d in dirs) if (d.indexBlocks.isNotEmpty()) { d.indexLcn = next; next += d.indexBlocks.size.toLong() * indexBlock / cs }
        val dataStart = next
        for (n in all) if (!n.isDir && n.size > 0) {
            n.lcn = next; n.clusters = (n.size + cs - 1) / cs; next += n.clusters
        }
        val used = next
        if (used > nrClusters) throw UserFacingException("Los archivos no caben en la memoria: hacen falta ${used * cs / 1_000_000} MB.")
        // Las entradas de las carpetas guardan el tamaño ocupado de cada archivo: se arman de nuevo con el lugar ya asignado.
        for (d in dirs) buildIndex(d, if (d === rootNode) sysRecords else emptyList())

        // 3) Registros del sistema con sus tramos
        val recs = HashMap<Long, NtfsRecord>()
        fun put(r: NtfsRecord) { recs[r.number] = r }
        sysRecords.forEach { put(it) }
        recs[0]!!.let { r ->
            r.attr(0x80).setNonResident(listOf(NtfsRun(mftLcn, mftClusters)), mftBytes, cs)
            r.attr(0xb0).setNonResident(listOf(NtfsRun(mftBitmapLcn, mftBitmapClusters)), mftBitmapBytes, cs)
        }
        recs[1]!!.attr(0x80).setNonResident(listOf(NtfsRun(mirrLcn, 1)), 4L * recSize, cs)
        recs[2]!!.attr(0x80).setNonResident(listOf(NtfsRun(logLcn, logBytes / cs)), logBytes, cs)
        recs[3]!!.attr(0x60).value = volumeName()
        recs[4]!!.attr(0x80).setNonResident(listOf(NtfsRun(attrDefLcn, (tpl.attrDef.size + cs - 1L) / cs)), tpl.attrDef.size.toLong(), cs)
        recs[6]!!.attr(0x80).setNonResident(listOf(NtfsRun(bitmapLcn, (bitmapBytes + cs - 1) / cs)), bitmapBytes, cs)
        recs[8]!!.attr(0x80, "\$Bad").setNonResident(listOf(NtfsRun(-1, nrClusters)), nrClusters * cs, cs, 0)
        recs[9]!!.attr(0x80, "\$SDS").setNonResident(listOf(NtfsRun(sdsLcn, (tpl.sds.size + cs - 1L) / cs)), tpl.sds.size.toLong(), cs)
        recs[10]!!.attr(0x80).setNonResident(listOf(NtfsRun(upcaseLcn, (tpl.upcaseBytes.size + cs - 1L) / cs)), tpl.upcaseBytes.size.toLong(), cs)
        for (r in sysRecords) syncFileNameSizes(r)
        // ahora que los tamaños del sistema están, se rearma el índice de la raíz
        buildIndex(rootNode, sysRecords)
        val rootRec = recs[5]!!
        rootRec.attr(0x50).setNonResident(listOf(NtfsRun(rootSdLcn, (tpl.rootSd.size + cs - 1L) / cs)), tpl.rootSd.size.toLong(), cs)
        setIndexAttrs(rootRec, rootNode)

        // 4) Registros del usuario
        for (n in all) put(userRecord(n))

        // ---------- escribir ----------
        cancel.check()
        val partOff = partStart * bps
        fun clusterOff(lcn: Long) = partOff + lcn * cs

        // MBR y hueco hasta la partición
        val head = ByteArray((partStart * bps).toInt())
        writeMbr(head)
        BlockIo.writeBytes(dev, 0, head, 0, head.size)

        // $Boot (y su copia al final del volumen)
        val boot = tpl.boot.clone()
        patchBootSector(boot, mftLcn, mirrLcn)
        BlockIo.writeBytes(dev, clusterOff(0), boot, 0, boot.size)
        BlockIo.writeBytes(dev, partOff + (partSectors - 1) * bps, boot, 0, bps)

        // Mapa de bits de la MFT
        val mftBitmap = ByteArray((mftBitmapClusters * cs).toInt())
        // como mkntfs: 0 a 15 y 24 a 26 en uso; 16 a 23 quedan reservados pero libres
        for (i in 0 until 16) setBit(mftBitmap, i.toLong())
        for (i in 24 until 27) setBit(mftBitmap, i.toLong())
        for (i in 64 until nextRec) setBit(mftBitmap, i)
        BlockIo.writeBytes(dev, clusterOff(mftBitmapLcn), mftBitmap, 0, mftBitmap.size)

        // La MFT completa
        val mft = ByteArray((mftClusters * cs).toInt())
        for (i in 0 until totalRecords) {
            val r = recs[i] ?: if (i in 12..26) templateRecord(i.toInt()) else freeRecord(i)
            r.encode(recSize, bps).copyInto(mft, (i * recSize).toInt())
        }
        cancel.check()
        BlockIo.writeBytes(dev, clusterOff(mftLcn), mft, 0, mft.size)
        val mirr = ByteArray(cs); mft.copyInto(mirr, 0, 0, 4 * recSize)
        BlockIo.writeBytes(dev, clusterOff(mirrLcn), mirr, 0, mirr.size)

        // $LogFile lleno de 0xFF, como mkntfs: Windows lo inicia al montar.
        val ff = ByteArray(1 shl 20) { 0xff.toByte() }
        var p = 0L
        while (p < logBytes) {
            cancel.check()
            val n = minOf(ff.size.toLong(), logBytes - p).toInt()
            BlockIo.writeBytes(dev, clusterOff(logLcn) + p, ff, 0, n); p += n
        }
        writePadded(clusterOff(attrDefLcn), tpl.attrDef)
        writePadded(clusterOff(rootSdLcn), tpl.rootSd)
        writePadded(clusterOff(sdsLcn), tpl.sds)
        writePadded(clusterOff(upcaseLcn), tpl.upcaseBytes)

        // $Bitmap: todo lo usado es contiguo desde el clúster 0; los bits de más allá del final van en 1.
        writeBitmap(clusterOff(bitmapLcn), bitmapBytes, used, cancel)

        // Bloques de índice de las carpetas
        for (d in dirs) {
            var lcn = d.indexLcn
            for (blk in d.indexBlocks) {
                val b = encodeIndexBlock(blk)
                BlockIo.writeBytes(dev, clusterOff(lcn), b, 0, b.size)
                lcn += indexBlock / cs
            }
        }

        // Partición UEFI:NTFS al final, y la zona libre del NTFS sin rastros de tablas viejas
        if (uefiImage != null) {
            val img = ByteArray((uefiSectors * bps).toInt()); uefiImage.copyInto(img)
            BlockIo.writeBytes(dev, uefiStart * bps, img, 0, img.size)
        }
        val tailFrom = uefiStart + uefiSectors
        if (tailFrom < dev.blockCount) BlockIo.zero(dev, tailFrom * bps, (dev.blockCount - tailFrom) * bps)

        // Punto para "desmontar y montar": la memoria ya tiene todo menos los datos.
        dev.flush()
        onFormatted?.invoke()

        // 5) Datos de los archivos, en orden, sin saltos
        val chunk = ByteArray(1 shl 20)
        for (f in all.filter { !it.isDir && it.size > 0 }.sortedBy { it.lcn }) {
            val node = f.src as FatNode.File
            var pos = clusterOff(f.lcn)
            var fill = 0
            var written = 0L
            node.writer { b, off, len ->
                var o = off; var left = len
                while (left > 0) {
                    cancel.check()
                    val n = minOf(left, chunk.size - fill)
                    System.arraycopy(b, o, chunk, fill, n)
                    fill += n; o += n; left -= n
                    if (fill == chunk.size) {
                        BlockIo.writeBytes(dev, pos, chunk, 0, fill); pos += fill; written += fill; onData(fill.toLong()); fill = 0
                    }
                }
            }
            if (fill > 0) {
                val aligned = (fill + cs - 1) / cs * cs
                java.util.Arrays.fill(chunk, fill, aligned, 0)
                BlockIo.writeBytes(dev, pos, chunk, 0, aligned); written += fill; onData(fill.toLong())
            }
            if (written != node.size) throw IllegalStateException("${node.name}: se escribieron $written de ${node.size} bytes")
        }
        dev.flush()
    }

    // ---------- registros del sistema ----------

    private fun buildSystemRecords(fns: MutableMap<Int, NtfsRecord>): List<NtfsRecord> {
        val list = ArrayList<NtfsRecord>()
        for (i in 0..11) { val r = tpl.record(i); list.add(r); fns[i] = r }
        return list
    }

    private fun templateRecord(i: Int): NtfsRecord = tpl.record(i)

    private fun freeRecord(i: Long): NtfsRecord = NtfsRecord(i, 1, 0, 0, ArrayList(), 0)

    /** El $FILE_NAME de cada archivo del sistema repite los tamaños de su $DATA. */
    private fun syncFileNameSizes(r: NtfsRecord) {
        val fn = r.attrs.firstOrNull { it.type == 0x30 } ?: return
        val data = r.attrs.firstOrNull { it.type == 0x80 && it.name.isEmpty() } ?: return
        val bb = ByteBuffer.wrap(fn.value!!).order(ByteOrder.LITTLE_ENDIAN)
        if (data.resident) { bb.putLong(0x28, 0); bb.putLong(0x30, data.value!!.size.toLong()) }
        else { bb.putLong(0x28, data.allocSize); bb.putLong(0x30, data.dataSize) }
    }

    private fun volumeName(): ByteArray {
        val clean = label.filter { it.code >= 0x20 && it !in "\"*/:<>?\\|" }.take(32).ifBlank { "WINDOWS" }
        val b = ByteArray(clean.length * 2)
        for (i in clean.indices) { b[2 * i] = clean[i].code.toByte(); b[2 * i + 1] = (clean[i].code shr 8).toByte() }
        return b
    }

    // ---------- registros del usuario (como los crea ntfs-3g) ----------

    private fun fileNameValue(n: Node): ByteArray {
        val name = n.src.name
        val b = ByteArray(66 + 2 * name.length)
        val bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        val parent = n.parent!!
        bb.putLong(0, parent.number or (if (parent.number == 5L) 5L shl 48 else 1L shl 48))
        for (k in 0 until 4) bb.putLong(8 + 8 * k, now)
        if (!n.isDir) { bb.putLong(0x28, n.allocBytes); bb.putLong(0x30, n.size) }
        bb.putInt(0x38, if (n.isDir) 0x10000020 else 0x20)
        b[0x40] = name.length.toByte()
        b[0x41] = 0                                         // espacio de nombres POSIX, como ntfs-3g
        for (i in name.indices) bb.putChar(0x42 + 2 * i, name[i])
        return b
    }

    private fun userRecord(n: Node): NtfsRecord {
        val attrs = ArrayList<NtfsAttr>()
        val si = NtfsAttr(0x10, instance = 0)
        si.value = ByteArray(48).also { v ->
            val bb = ByteBuffer.wrap(v).order(ByteOrder.LITTLE_ENDIAN)
            for (k in 0 until 4) bb.putLong(8 * k, now)
            bb.putInt(32, 0x20)
        }
        attrs.add(si)
        val fn = NtfsAttr(0x30, instance = 1); fn.value = fileNameValue(n); fn.residentFlags = 1
        attrs.add(fn)
        val sd = NtfsAttr(0x50, instance = 2); sd.value = tpl.fileSd.clone()
        attrs.add(sd)
        val rec = NtfsRecord(n.number, 1, 1, if (n.isDir) 3 else 1, attrs, 4)
        if (n.isDir) {
            setIndexAttrs(rec, n)
        } else {
            val data = NtfsAttr(0x80, instance = 3)
            if (n.size == 0L) data.value = ByteArray(0)
            else data.setNonResident(listOf(NtfsRun(n.lcn, n.clusters)), n.size, cs)
            attrs.add(data)
        }
        return rec
    }

    // ---------- índices de carpeta ----------

    private fun compareNames(a: String, b: String): Int {
        val up = tpl.upcase
        val n = minOf(a.length, b.length)
        for (i in 0 until n) {
            val x = up[a[i].code]; val y = up[b[i].code]
            if (x != y) return x.compareTo(y)
        }
        if (a.length != b.length) return a.length - b.length
        for (i in 0 until n) if (a[i] != b[i]) return a[i].compareTo(b[i])
        return 0
    }

    private fun buildIndex(d: Node, system: List<NtfsRecord>) {
        val entries = ArrayList<Entry>()
        for (r in system) {
            val fn = r.attrs.first { it.type == 0x30 }.value!!
            val nl = fn[0x40].toInt() and 0xff
            val name = String(CharArray(nl) { i -> ((fn[0x42 + 2 * i].toInt() and 0xff) or ((fn[0x43 + 2 * i].toInt() and 0xff) shl 8)).toChar() })
            entries.add(Entry(r.ref, fn, name))
        }
        for (c in d.children) {
            entries.add(Entry(c.number or (1L shl 48), fileNameValue(c), c.src.name))
        }
        entries.sortWith { a, b -> compareNames(a.name, b.name) }
        for (i in 1 until entries.size) {
            if (compareNames(entries[i - 1].name, entries[i].name) == 0 || entries[i - 1].name.equals(entries[i].name, ignoreCase = true)) {
                throw UserFacingException("La ISO tiene dos archivos con el mismo nombre: ${entries[i].name}")
            }
        }
        d.indexBlocks = ArrayList()
        val rootLimit = rootIndexBudget(d)
        val leafBytes = entries.sumOf { it.size(false) } + 16
        if (leafBytes <= rootLimit) {
            d.rootIsLarge = false
            d.rootEntries = encodeEntries(entries, null)
            return
        }
        d.rootIsLarge = true
        val capacity = indexBlock - 0x40
        var level: List<Entry> = entries
        var finalEnd: IndexNodeOut? = null
        while (true) {
            val (nodes, seps) = pack(level, finalEnd, capacity)
            for (nd in nodes) { nd.vcn = d.indexBlocks.size.toLong() * indexBlock / cs; d.indexBlocks.add(nd) }
            val top = nodes.last()
            if (seps.isEmpty()) {
                d.rootEntries = encodeEntries(emptyList(), top)
                return
            }
            val rootBytes = seps.sumOf { it.size(true) } + 24
            if (rootBytes <= rootLimit) {
                d.rootEntries = encodeEntries(seps, top)
                return
            }
            level = seps; finalEnd = top
        }
    }

    /**
     * Reparte las entradas en bloques. Cada separador sube al nivel de arriba y
     * apunta al bloque de su izquierda; el último bloque queda para el final del padre.
     */
    private fun pack(level: List<Entry>, finalEnd: IndexNodeOut?, capacity: Int): Pair<List<IndexNodeOut>, List<Entry>> {
        val internal = finalEnd != null
        val nodes = ArrayList<IndexNodeOut>()
        val seps = ArrayList<Entry>()
        var cur = ArrayList<Entry>()
        val empty = if (internal) 24 else 16
        var curBytes2 = empty
        for (idx in level.indices) {
            val e = level[idx]
            val sz = e.size(internal)
            if (curBytes2 + sz <= capacity || cur.isEmpty()) { cur.add(e); curBytes2 += sz; continue }
            if (idx < level.size - 1) {
                // e sube: el bloque de la izquierda termina apuntando a lo que e tenía debajo
                val left = IndexNodeOut(cur, if (internal) e.child else null)
                nodes.add(left)
                val up = Entry(e.ref, e.key, e.name); up.child = left
                seps.add(up)
                cur = ArrayList(); curBytes2 = empty
            } else {
                // la última no cabe: sube la anterior y la última abre el bloque final
                val last = cur.removeAt(cur.size - 1)
                val left = IndexNodeOut(cur, if (internal) last.child else null)
                nodes.add(left)
                val up = Entry(last.ref, last.key, last.name); up.child = left
                seps.add(up)
                cur = arrayListOf(e); curBytes2 = empty + sz
            }
        }
        nodes.add(IndexNodeOut(cur, finalEnd))
        return nodes to seps
    }

    private fun encodeEntries(entries: List<Entry>, endChild: IndexNodeOut?): ByteArray {
        val internal = endChild != null
        val size = entries.sumOf { it.size(internal) } + if (internal) 24 else 16
        val b = ByteArray(size)
        val bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        var p = 0
        for (e in entries) {
            val len = e.size(internal)
            bb.putLong(p, e.ref)
            bb.putShort(p + 8, len.toShort()); bb.putShort(p + 10, e.key.size.toShort())
            bb.putInt(p + 12, if (internal) 1 else 0)
            e.key.copyInto(b, p + 16)
            if (internal) bb.putLong(p + len - 8, e.child!!.vcn)
            p += len
        }
        val endLen = if (internal) 24 else 16
        bb.putShort(p + 8, endLen.toShort())
        bb.putInt(p + 12, if (internal) 3 else 2)
        if (internal) bb.putLong(p + 16, endChild!!.vcn)
        return b
    }

    private fun encodeIndexBlock(n: IndexNodeOut): ByteArray {
        val b = ByteArray(indexBlock)
        val bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        val usaCount = indexBlock / 512 + 1
        "INDX".toByteArray(Charsets.US_ASCII).copyInto(b)
        bb.putShort(4, 0x28); bb.putShort(6, usaCount.toShort())
        bb.putLong(0x10, n.vcn)
        val entries = encodeEntries(n.entries, n.endChild)
        val entriesOff = 0x40 - 0x18
        bb.putInt(0x18, entriesOff)
        bb.putInt(0x1c, entriesOff + entries.size)
        bb.putInt(0x20, indexBlock - 0x18)
        bb.putInt(0x24, if (n.internal) 1 else 0)
        entries.copyInto(b, 0x40)
        NtfsRecord.applyFixups(b, 0x28, usaCount, 512)
        return b
    }

    /** Lo que puede ocupar el $INDEX_ROOT sin que el registro de la carpeta se pase de 1 KB. */
    private fun rootIndexBudget(d: Node): Int {
        val fixed = if (d.number == 5L) {
            // raíz: SI, FN y SD de la plantilla
            val r = tpl.record(5)
            r.attrs.filter { it.type < 0x90 }.sumOf { it.encodedLength() }
        } else {
            72 + NtfsAttr.align8(0x18 + 66 + 2 * d.src.name.length) + NtfsAttr.align8(0x18 + tpl.fileSd.size)
        }
        val alloc = 0x48 + 8 + 16          // $INDEX_ALLOCATION $I30 con un tramo
        val bitmap = 0x20 + 8              // $BITMAP $I30
        val rootHeader = 0x20 + 32         // cabecera del atributo + datos fijos del índice
        return recSize - 0x38 - 8 - fixed - alloc - bitmap - rootHeader - 16   // margen por si los tramos ocupan más
    }

    private fun setIndexAttrs(rec: NtfsRecord, d: Node) {
        rec.attrs.removeAll { it.type == 0x90 || it.type == 0xa0 || (it.type == 0xb0 && it.name == "\$I30") }
        val entries = d.rootEntries!!
        val v = ByteArray(32 + entries.size)
        val bb = ByteBuffer.wrap(v).order(ByteOrder.LITTLE_ENDIAN)
        bb.putInt(0, 0x30); bb.putInt(4, 1)               // índice de $FILE_NAME, orden por nombre
        bb.putInt(8, indexBlock); v[12] = (indexBlock / cs).toByte()
        bb.putInt(16, 16); bb.putInt(20, 16 + entries.size); bb.putInt(24, 16 + entries.size)
        bb.putInt(28, if (d.rootIsLarge) 1 else 0)
        entries.copyInto(v, 32)
        val base = if (d.number == 5L) 3 else 3
        val ir = NtfsAttr(0x90, "\$I30", instance = base); ir.value = v
        rec.attrs.add(ir)
        if (d.rootIsLarge) {
            val blocks = d.indexBlocks.size
            val ia = NtfsAttr(0xa0, "\$I30", instance = base + 2)
            ia.setNonResident(listOf(NtfsRun(d.indexLcn, blocks.toLong() * indexBlock / cs)), blocks.toLong() * indexBlock, cs)
            rec.attrs.add(ia)
            val bm = NtfsAttr(0xb0, "\$I30", instance = base + 1)
            val bits = ByteArray(maxOf(8, (blocks + 63) / 64 * 8))
            for (i in 0 until blocks) setBit(bits, i.toLong())
            bm.value = bits
            rec.attrs.add(bm)
            rec.nextInstance = maxOf(rec.nextInstance, base + 3)
        } else {
            rec.nextInstance = maxOf(rec.nextInstance, base + 1)
        }
    }

    // ---------- piezas sueltas ----------

    private fun writePadded(off: Long, data: ByteArray) {
        val len = ((data.size + cs - 1) / cs) * cs
        val b = ByteArray(len); data.copyInto(b)
        BlockIo.writeBytes(dev, off, b, 0, len)
    }

    private fun writeBitmap(off: Long, bytes: Long, used: Long, cancel: CancelToken) {
        val total = (bytes + cs - 1) / cs * cs
        val buf = ByteArray(1 shl 20)
        var done = 0L
        while (done < total) {
            cancel.check()
            val n = minOf(buf.size.toLong(), total - done).toInt()
            java.util.Arrays.fill(buf, 0, n, 0)
            val firstBit = done * 8
            for (i in 0 until n) {
                val bit0 = firstBit + i * 8L
                var v = 0
                for (k in 0 until 8) {
                    val bit = bit0 + k
                    if (bit < used || bit >= nrClusters) v = v or (1 shl k)
                }
                buf[i] = v.toByte()
            }
            BlockIo.writeBytes(dev, off + done, buf, 0, n)
            done += n
        }
    }

    private fun patchBootSector(b: ByteArray, mftLcn: Long, mirrLcn: Long) {
        val bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        bb.putShort(11, bps.toShort())
        b[13] = (cs / bps).toByte()
        bb.putShort(24, 63); bb.putShort(26, 255)
        bb.putInt(28, partStart.toInt())
        bb.putLong(40, partSectors - 1)
        bb.putLong(48, mftLcn)
        bb.putLong(56, mirrLcn)
        b[64] = (-10).toByte()                               // registro de 1024 bytes
        b[68] = 1                                            // un clúster por bloque de índice
        bb.putLong(72, serial)
    }

    private fun writeMbr(b: ByteArray) {
        val bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        bb.putInt(440, serial.toInt())
        var p = 446
        b[p] = 0x80.toByte()
        chs(b, p + 1, partStart); b[p + 4] = 0x07; chs(b, p + 5, partStart + partSectors - 1)
        bb.putInt(p + 8, partStart.toInt()); bb.putInt(p + 12, partSectors.toInt())
        if (uefiImage != null) {
            p += 16
            b[p] = 0
            chs(b, p + 1, uefiStart); b[p + 4] = 0xef.toByte(); chs(b, p + 5, uefiStart + uefiSectors - 1)
            bb.putInt(p + 8, uefiStart.toInt()); bb.putInt(p + 12, uefiSectors.toInt())
        }
        b[510] = 0x55; b[511] = 0xaa.toByte()
    }

    private fun chs(b: ByteArray, at: Int, lba: Long) {
        if (lba >= 1024L * 255 * 63) { b[at] = 0xfe.toByte(); b[at + 1] = 0xff.toByte(); b[at + 2] = 0xff.toByte(); return }
        val c = lba / (255 * 63); val h = (lba / 63) % 255; val s = lba % 63 + 1
        b[at] = h.toByte(); b[at + 1] = ((s and 0x3f) or ((c shr 2) and 0xc0)).toByte(); b[at + 2] = c.toByte()
    }

    private fun setBit(b: ByteArray, i: Long) { b[(i / 8).toInt()] = (b[(i / 8).toInt()].toInt() or (1 shl (i % 8).toInt())).toByte() }

    companion object {
        /** Tamaño del $LogFile según mkntfs. */
        fun logFileSize(volumeBytes: Long): Long {
            val s = when {
                volumeBytes < 2048L * 1024 -> 256L * 1024
                volumeBytes < 4_000_000L -> 512L * 1024
                volumeBytes <= 200L * 1024 * 1024 -> 2048L * 1024
                volumeBytes >= 12L shl 30 -> 64L shl 20
                else -> (volumeBytes / 200) and (4096L - 1).inv()
            }
            return (s + 4095) and 4095L.inv()
        }

        /** Milisegundos de Unix a la hora de NTFS (centenas de nanosegundos desde 1601). */
        fun ntTime(ms: Long): Long = (ms + 11_644_473_600_000L) * 10_000L
    }
}
