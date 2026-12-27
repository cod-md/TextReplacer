package com.example.module;

import android.util.Log;

import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

public final class DpiTunnelBlocker {

    private static final String TAG = "TextReplacerDpi";
    private static final long ROOT_CMD_TIMEOUT_SECONDS = 10L;

    // Intentionally narrow patterns to avoid false positives on unrelated apps.
    private static final Pattern DPI_PACKAGE_PATTERN = Pattern.compile(
            "(dpitunnel|dpi[._-]tunnel|byedpi|goodbyedpi|powertunnel|zapret|spoofdpi|greentunnel|green[._-]tunnel|packetbypass|ciadpi)",
            Pattern.CASE_INSENSITIVE
    );

    private static final String SHELL_PKG_REGEX =
            "dpitunnel|dpi[._-]tunnel|byedpi|goodbyedpi|powertunnel|zapret|spoofdpi|greentunnel|green[._-]tunnel|packetbypass|ciadpi";

    private DpiTunnelBlocker() {
    }

    public static boolean isDpiTunnelPackage(String packageName) {
        if (packageName == null || packageName.isEmpty()) {
            return false;
        }
        return DPI_PACKAGE_PATTERN.matcher(packageName.toLowerCase(Locale.ROOT)).find();
    }

    public static boolean enforceBlockViaRoot(String ownPackage) {
        String safeOwn = (ownPackage != null && !ownPackage.isEmpty()) ? ownPackage : "com.example.module";
        String cmd =
                "PKGS=$(pm list packages 2>/dev/null | sed 's/^package://' | tr -d '\\r' | grep -iE '" + SHELL_PKG_REGEX + "' | grep -E '^[a-zA-Z0-9._]+$' | sort -u || true); "
                        + "for pkg in $PKGS; do "
                        + "if [ \"$pkg\" != \"" + safeOwn + "\" ] && [ \"$pkg\" != \"android\" ] && [ \"$pkg\" != \"com.android.systemui\" ]; then "
                        + "appops set \"$pkg\" ACTIVATE_VPN deny 2>/dev/null || true; "
                        + "appops set \"$pkg\" ACTIVATE_PLATFORM_VPN deny 2>/dev/null || true; "
                        + "am force-stop \"$pkg\" 2>/dev/null || true; "
                        + "fi; "
                        + "done; "
                        // Stop known DPI-tunnel native daemons without matching this shell command.
                        + "for bin in dpitunnel dpitunnel-cli ciadpi byedpi nfqws tpws goodbyedpi spoofdpi powertunnel greentunnel; do "
                        + "pkill -9 -x \"$bin\" 2>/dev/null || true; "
                        + "done; "
                        // Clear global HTTP / PAC proxy settings used by local DPI proxy tunnels.
                        + "settings delete global http_proxy 2>/dev/null || true; "
                        + "settings delete global global_http_proxy_host 2>/dev/null || true; "
                        + "settings delete global global_http_proxy_port 2>/dev/null || true; "
                        + "settings delete global global_http_proxy_exclusion_list 2>/dev/null || true; "
                        + "settings delete global global_proxy_pac_url 2>/dev/null || true; "
                        // Best-effort cleanup of DPI tunnel NFQUEUE/custom chains in iptables/ip6tables.
                        + "for ipt in iptables ip6tables; do "
                        + "if command -v \"$ipt\" >/dev/null 2>&1; then "
                        + "for tbl in nat mangle; do "
                        + "$ipt -t \"$tbl\" -S 2>/dev/null | grep -iE 'NFQUEUE|DPITUNNEL|BYEDPI|ZAPRET|TPWS|CIADPI' | sed 's/^-A /-D /' | while IFS= read -r rule; do "
                        + "$ipt -t \"$tbl\" $rule 2>/dev/null || true; "
                        + "done; "
                        + "for chain in $($ipt -t \"$tbl\" -S 2>/dev/null | awk '/^-N / {print $2}' | grep -iE 'DPITUNNEL|BYEDPI|ZAPRET|TPWS|CIADPI' || true); do "
                        + "$ipt -t \"$tbl\" -F \"$chain\" 2>/dev/null || true; "
                        + "$ipt -t \"$tbl\" -X \"$chain\" 2>/dev/null || true; "
                        + "done; "
                        + "done; "
                        + "fi; "
                        + "done; "
                        + "true";
        return runRootCommand(cmd);
    }

    public static boolean unblockViaRoot(boolean keepVpnBlocked) {
        if (keepVpnBlocked) {
            // Keep ACTIVATE_VPN denied while the separate Block VPN toggle is active.
            return true;
        }
        String cmd =
                "PKGS=$(pm list packages 2>/dev/null | sed 's/^package://' | tr -d '\\r' | grep -iE '" + SHELL_PKG_REGEX + "' | grep -E '^[a-zA-Z0-9._]+$' | sort -u || true); "
                        + "for pkg in $PKGS; do "
                        + "appops set \"$pkg\" ACTIVATE_VPN default 2>/dev/null || true; "
                        + "appops set \"$pkg\" ACTIVATE_PLATFORM_VPN default 2>/dev/null || true; "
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
                Log.w(TAG, "Root DPI tunnel command timed out");
                process.destroy();
                return false;
            }
            int exitCode = process.exitValue();
            if (exitCode != 0) {
                Log.w(TAG, "Root DPI tunnel command exited with code " + exitCode);
                return false;
            }
            return true;
        } catch (Throwable t) {
            Log.e(TAG, "Failed to run root DPI tunnel command", t);
            return false;
        } finally {
            if (process != null) {
                process.destroy();
            }
        }
    }
}
