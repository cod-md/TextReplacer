package com.example.module;

import android.util.Log;

import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

public final class TorBlocker {

    private static final String TAG = "TextReplacerTor";
    private static final long ROOT_CMD_TIMEOUT_SECONDS = 10L;

    // Narrowly scoped to Tor / Orbot / Tor Browser / Orfox / Onion Browser packages
    // to avoid false positives on unrelated apps containing "tor" (e.g., editor, calculator, monitor).
    private static final Pattern TOR_PACKAGE_PATTERN = Pattern.compile(
            "(^org\\.torproject\\.|^info\\.guardianproject\\.orfox|^org\\.onionbrowser|orbot|torbrowser|tor[._-]browser)",
            Pattern.CASE_INSENSITIVE
    );

    private static final String SHELL_PKG_REGEX =
            "^org\\.torproject\\.|^info\\.guardianproject\\.orfox|^org\\.onionbrowser|orbot|torbrowser|tor[._-]browser";

    private TorBlocker() {
    }

    public static boolean isTorPackage(String packageName) {
        if (packageName == null || packageName.isEmpty()) {
            return false;
        }
        return TOR_PACKAGE_PATTERN.matcher(packageName.toLowerCase(Locale.ROOT)).find();
    }

    public static boolean enforceBlockViaRoot(String ownPackage) {
        String safeOwn = (ownPackage != null && !ownPackage.isEmpty()) ? ownPackage : "com.example.module";
        String cmd =
                "PKGS=$(pm list packages 2>/dev/null | sed 's/^package://' | tr -d '\\r' | grep -iE '" + SHELL_PKG_REGEX + "' | grep -E '^[a-zA-Z0-9._]+$' | sort -u || true); "
                        + "for pkg in $PKGS; do "
                        + "if [ \"$pkg\" != \"" + safeOwn + "\" ] && [ \"$pkg\" != \"android\" ] && [ \"$pkg\" != \"com.android.systemui\" ] && [ \"$pkg\" != \"com.android.settings\" ]; then "
                        + "appops set \"$pkg\" ACTIVATE_VPN deny 2>/dev/null || true; "
                        + "appops set \"$pkg\" ACTIVATE_PLATFORM_VPN deny 2>/dev/null || true; "
                        + "am force-stop \"$pkg\" 2>/dev/null || true; "
                        + "pm disable-user --user 0 \"$pkg\" 2>/dev/null || true; "
                        + "fi; "
                        + "done; "
                        + "for bin in tor obfs4proxy lyrebird snowflake-client conjure-client; do "
                        + "pkill -9 -x \"$bin\" 2>/dev/null || true; "
                        + "done; "
                        + "true";
        return runRootCommand(cmd);
    }

    public static boolean unblockViaRoot(boolean keepVpnBlocked) {
        String restoreAppOps = keepVpnBlocked
                ? ""
                : "appops set \"$pkg\" ACTIVATE_VPN default 2>/dev/null || true; "
                  + "appops set \"$pkg\" ACTIVATE_PLATFORM_VPN default 2>/dev/null || true; ";
        String cmd =
                "PKGS=$(pm list packages 2>/dev/null | sed 's/^package://' | tr -d '\\r' | grep -iE '" + SHELL_PKG_REGEX + "' | grep -E '^[a-zA-Z0-9._]+$' | sort -u || true); "
                        + "for pkg in $PKGS; do "
                        + "pm enable \"$pkg\" 2>/dev/null || true; "
                        + restoreAppOps
                        + "done; "
                        + "true";
        return runRootCommand(cmd);
    }

    private static boolean runRootCommand(String command) {
        Process process = null;
        try {
            process = new ProcessBuilder("su", "-c", command)
                    .redirectErrorStream(true)
                    .start();
            boolean finished = process.waitFor(ROOT_CMD_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            if (!finished) {
                Log.w(TAG, "Root Tor/Orbot command timed out");
                process.destroy();
                return false;
            }
            int exitCode = process.exitValue();
            if (exitCode != 0) {
                Log.w(TAG, "Root Tor/Orbot command exited with code " + exitCode);
                return false;
            }
            return true;
        } catch (Throwable t) {
            Log.e(TAG, "Failed to run root Tor/Orbot command", t);
            return false;
        } finally {
            if (process != null) {
                process.destroy();
            }
        }
    }
}
