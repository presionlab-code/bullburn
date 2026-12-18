package com.presionlab.grabador

import com.presionlab.grabador.io.ChannelImageSource
import com.presionlab.grabador.windows.WimSplitter
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WimTest {
    private fun wimlib(vararg args: String, dir: File): Pair<Int, String> {
        val p = ProcessBuilder(listOf("wimlib-imagex") + args).directory(dir).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        return p.waitFor() to out
    }

    @Test
    fun splitMatchesWimlibAndApplies() {
        val src = File(javaClass.getResource("/wim/small.wim")!!.toURI())
        val dir = createTempDir("swm")
        ChannelImageSource.open(src.path).use { s ->
            val plan = WimSplitter.plan(s, maxPart = 700 * 1024)
            assertTrue(plan.totalParts >= 3, "partes: ${plan.totalParts}")
            for (i in plan.parts.indices) {
                val f = File(dir, plan.partName("install", i))
                f.outputStream().use { o -> plan.writePart(i) { b, off, n -> o.write(b, off, n) } }
                assertEquals(plan.parts[i].size, f.length())
            }
        }
        if (File("/usr/bin/wimlib-imagex").exists()) {
            val (rc, out) = wimlib("verify", "install.swm", "--ref=install*.swm", dir = dir)
            assertEquals(0, rc, out)
            for (img in listOf("1", "2")) {
                val target = File(dir, "apply$img"); target.mkdirs()
                val (rc2, out2) = wimlib("apply", "install.swm", img, target.path, "--ref=install*.swm", dir = dir)
                assertEquals(0, rc2, out2)
            }
            val orig = File(dir, "orig"); orig.mkdirs()
            val (rc3, out3) = wimlib("apply", src.path, "1", orig.path, dir = dir)
            assertEquals(0, rc3, out3)
            val a = orig.walk().filter { it.isFile }.associate { it.relativeTo(orig).path to it.readBytes().contentHashCode() }
            val applied = File(dir, "apply1")
            val b = applied.walk().filter { it.isFile }.associate { it.relativeTo(applied).path to it.readBytes().contentHashCode() }
            assertEquals(a, b)
        }
        dir.deleteRecursively()
    }
}
