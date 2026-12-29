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
package com.presionlab.grabador.android

import com.presionlab.grabador.android.update.Versions
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VersionsTest {
    @Test fun comparesByNumberNotByText() {
        assertTrue(Versions.newer("0.14", "0.13"))
        assertTrue(Versions.newer("0.14", "0.9"))
        assertTrue(Versions.newer("v1.0", "0.99.3"))
        assertTrue(Versions.newer("0.14.1", "0.14"))
        assertFalse(Versions.newer("0.14", "0.14"))
        assertFalse(Versions.newer("0.14", "0.14.0"))
        assertFalse(Versions.newer("0.13", "0.14"))
        assertFalse(Versions.newer("", "0.14"))
    }

    @Test fun notesAreReadable() {
        val md = "**Bullburn 0.14**\r\n\r\n- Se actualiza `sola`.\n\n\n\n**Nota:** algo\n\n---\n\nIn English"
        assertEquals("Bullburn 0.14\n\n• Se actualiza sola.\n\nNota: algo", Versions.plainNotes(md))
    }
}
