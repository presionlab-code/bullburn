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

import com.presionlab.grabador.io.UserFacingException

/** Usuario local que el instalador crea solo, y para cuántos equipos vale la contraseña. */
class LocalUser(val name: String, password: String, val installs: Int) {
    /** Se puede borrar de la memoria del teléfono al terminar. */
    var password: String = password; private set
    fun forget() { password = "" }
}

/**
 * Opciones del módulo Windows, como las de Rufus. Todas opcionales; saltar la
 * cuenta de Microsoft viene marcada de fábrica.
 */
class WindowsOptions(
    var skipMicrosoftAccount: Boolean = true,
    var bypassRequirements: Boolean = false,
    var user: LocalUser? = null,
    var useCa2023: Boolean = false,
) {
    /** true si hace falta un autounattend.xml en la memoria. */
    val needsAnswerFile: Boolean get() = skipMicrosoftAccount || bypassRequirements || user != null

    fun forgetSecrets() { user?.forget() }

    companion object {
        /** Lo que Windows no acepta en un nombre de usuario. */
        private const val BAD = "\\/[]:;|=,+*?<>\"@"

        /** Revisa el nombre de usuario; devuelve el motivo si no sirve. */
        fun checkUserName(name: String): String? = when {
            name.isBlank() -> "Escribe el nombre de usuario."
            name.length > 20 -> "El nombre de usuario puede tener hasta 20 letras."
            name.any { it in BAD || it.code < 32 } -> "El nombre de usuario no puede llevar estos signos: \\ / [ ] : ; | = , + * ? < > \" @"
            name.trim() != name -> "El nombre de usuario no puede empezar ni terminar con espacio."
            name.all { it == '.' || it == ' ' } -> "Ese nombre de usuario no sirve."
            name.equals("Administrator", true) || name.equals("Administrador", true) || name.equals("Guest", true) || name.equals("Invitado", true) ->
                "Ese nombre ya lo usa Windows. Elige otro."
            else -> null
        }
    }
}

/** El archivo de respuestas (autounattend.xml) y el contador de equipos. */
object Unattend {
    const val COUNTER_DIR = "bullburn"
    const val COUNTER_FILE = "contador.txt"
    const val COUNTER_SCRIPT = "contador.ps1"

    private fun esc(s: String): String = buildString {
        for (c in s) when (c) {
            '&' -> append("&amp;"); '<' -> append("&lt;"); '>' -> append("&gt;"); '"' -> append("&quot;"); '\'' -> append("&apos;")
            else -> append(c)
        }
    }

    /**
     * Arma el autounattend.xml. Lo hace como Rufus: el registro LabConfig quita
     * los requisitos, BypassNRO deja seguir sin cuenta de Microsoft y la cuenta
     * local se crea en la etapa oobeSystem.
     */
    fun build(o: WindowsOptions, arch: String = "amd64"): ByteArray {
        if (!o.needsAnswerFile) throw IllegalStateException("sin opciones")
        o.user?.let { u -> WindowsOptions.checkUserName(u.name)?.let { throw UserFacingException(it) } }
        val comp = { name: String -> """<component name="$name" processorArchitecture="$arch" publicKeyToken="31bf3856ad364e35" language="neutral" versionScope="nonSxS">""" }
        val sb = StringBuilder()
        sb.append("""<?xml version="1.0" encoding="utf-8"?>""").append("\r\n")
        sb.append("""<!-- Hecho por Bullburn (PresionLAB) -->""").append("\r\n")
        sb.append("""<unattend xmlns="urn:schemas-microsoft-com:unattend" xmlns:wcm="http://schemas.microsoft.com/WMIConfig/2002/State">""").append("\r\n")
        if (o.bypassRequirements) {
            sb.append("  <settings pass=\"windowsPE\">\r\n    ").append(comp("Microsoft-Windows-Setup")).append("\r\n      <RunSynchronous>\r\n")
            var n = 1
            for (k in listOf("BypassTPMCheck", "BypassSecureBootCheck", "BypassRAMCheck", "BypassCPUCheck", "BypassStorageCheck")) {
                sb.append("        <RunSynchronousCommand wcm:action=\"add\"><Order>${n++}</Order><Path>reg add HKLM\\SYSTEM\\Setup\\LabConfig /v $k /t REG_DWORD /d 1 /f</Path></RunSynchronousCommand>\r\n")
            }
            sb.append("      </RunSynchronous>\r\n    </component>\r\n  </settings>\r\n")
        }
        val special = ArrayList<String>()
        if (o.skipMicrosoftAccount || o.user != null) {
            special.add("reg add HKLM\\SOFTWARE\\Microsoft\\Windows\\CurrentVersion\\OOBE /v BypassNRO /t REG_DWORD /d 1 /f")
        }
        if (o.user != null) {
            // Busca la memoria (la que tiene el script) y resta un equipo del contador.
            special.add("cmd.exe /c for %i in (C D E F G H I J K L M N O P Q R S T U V W X Y Z) do @if exist %i:\\$COUNTER_DIR\\$COUNTER_SCRIPT powershell.exe -NoProfile -ExecutionPolicy Bypass -File %i:\\$COUNTER_DIR\\$COUNTER_SCRIPT %i:\\")
        }
        if (special.isNotEmpty()) {
            sb.append("  <settings pass=\"specialize\">\r\n    ").append(comp("Microsoft-Windows-Deployment")).append("\r\n      <RunSynchronous>\r\n")
            special.forEachIndexed { i, c ->
                sb.append("        <RunSynchronousCommand wcm:action=\"add\"><Order>${i + 1}</Order><Path>${esc(c)}</Path></RunSynchronousCommand>\r\n")
            }
            sb.append("      </RunSynchronous>\r\n    </component>\r\n  </settings>\r\n")
        }
        if (o.skipMicrosoftAccount || o.user != null) {
            sb.append("  <settings pass=\"oobeSystem\">\r\n    ").append(comp("Microsoft-Windows-Shell-Setup")).append("\r\n")
            sb.append("      <OOBE>\r\n        <HideOnlineAccountScreens>true</HideOnlineAccountScreens>\r\n      </OOBE>\r\n")
            o.user?.let { u ->
                sb.append("      <UserAccounts>\r\n        <LocalAccounts>\r\n          <LocalAccount wcm:action=\"add\">\r\n")
                sb.append("            <Name>${esc(u.name)}</Name>\r\n            <DisplayName>${esc(u.name)}</DisplayName>\r\n            <Group>Administrators</Group>\r\n")
                sb.append("            <Password><Value>${esc(u.password)}</Value><PlainText>true</PlainText></Password>\r\n")
                sb.append("          </LocalAccount>\r\n        </LocalAccounts>\r\n      </UserAccounts>\r\n")
            }
            sb.append("    </component>\r\n  </settings>\r\n")
        }
        sb.append("</unattend>\r\n")
        return sb.toString().toByteArray(Charsets.UTF_8)
    }

    /** Cuántos equipos faltan; el script lo baja de a uno. */
    fun counterFile(installs: Int): ByteArray = "$installs\r\n".toByteArray(Charsets.US_ASCII)

    /**
     * Script que corre una vez en cada Windows instalado (etapa specialize, al
     * primer arranque): resta uno al contador y, al llegar a cero, borra la
     * contraseña del autounattend.xml de la memoria.
     */
    fun counterScript(): ByteArray = """
# Bullburn (PresionLAB): contador de equipos de la instalación desatendida.
# Corre una sola vez en cada Windows instalado. Al llegar a cero borra la contraseña.
param([string]${'$'}root)
${'$'}f = Join-Path ${'$'}root 'bullburn\contador.txt'
try { ${'$'}n = [int]((Get-Content -LiteralPath ${'$'}f -TotalCount 1).Trim()) } catch { exit 0 }
if (${'$'}n -le 0) { exit 0 }
${'$'}n = ${'$'}n - 1
Set-Content -LiteralPath ${'$'}f -Value ${'$'}n -Encoding ASCII
if (${'$'}n -le 0) {
  ${'$'}u = Join-Path ${'$'}root 'autounattend.xml'
  ${'$'}x = [IO.File]::ReadAllText(${'$'}u)
  ${'$'}x = [regex]::Replace(${'$'}x, '(?s)<Password>.*?</Password>', '<Password><Value></Value><PlainText>true</PlainText></Password>')
  [IO.File]::WriteAllText(${'$'}u, ${'$'}x)
}
""".trimStart().replace("\n", "\r\n").toByteArray(Charsets.UTF_8)
}
