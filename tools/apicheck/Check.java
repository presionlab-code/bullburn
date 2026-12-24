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

// Revisa que el código ya reducido solo use clases y métodos que existen en
// Android 5.0 (API 21, el Samsung J3). Lo usa tools/check-android.sh.
import org.codehaus.mojo.animal_sniffer.ClassListBuilder;
import org.codehaus.mojo.animal_sniffer.SignatureChecker;
import org.codehaus.mojo.animal_sniffer.logging.Logger;
import java.io.File;
import java.io.FileInputStream;
import java.util.ArrayList;

public class Check {
    // Llamadas que el código protege con Build.VERSION.SDK_INT, así que no fallan en el J3.
    static final String[] GUARDED = {
        "android.content.Context.registerReceiver(android.content.BroadcastReceiver, android.content.IntentFilter, int)",
        // Todas las llamadas de esta clase revisan Build.VERSION.SDK_INT antes.
        "com/presionlab/grabador/android/Compat.class:",
    };
    static int problems = 0;

    public static void main(String[] a) throws Exception {
        Logger log = new Logger() {
            public void info(String s) {} public void info(String s, Throwable t) {}
            public void debug(String s) {} public void debug(String s, Throwable t) {}
            public void warn(String s) { report(s); } public void warn(String s, Throwable t) { report(s); }
            public void error(String s) { report(s); } public void error(String s, Throwable t) { report(s); }
        };
        ClassListBuilder own = new ClassListBuilder(log);
        own.process(new File(a[1]));
        SignatureChecker c = new SignatureChecker(new FileInputStream(a[0]), own.getPackages(), log);
        c.setCheckJars(true);
        c.setSourcePath(new ArrayList<File>());
        c.process(new File(a[1]));
        System.out.println(problems == 0 ? "API 21: sin problemas" : "API 21: " + problems + " problemas");
        System.exit(problems == 0 ? 0 : 1);
    }

    static void report(String s) {
        for (String g : GUARDED) if (s.contains(g)) return;
        problems++;
        System.out.println(s);
    }
}
