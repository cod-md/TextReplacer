package com.example.module;

import android.util.Log;

import java.util.concurrent.TimeUnit;

public final class VpnBlocker {

    private static final String TAG = "TextReplacerVpn";
    private static final long ROOT_CMD_TIMEOUT_SECONDS = 10L;

    private VpnBlocker() {
    }

    public static boolean enforceBlockViaRoot(String ownPackage) {
        String safeOwn = (ownPackage != null && !ownPackage.isEmpty()) ? ownPackage : "com.example.module";
        String cmd =
                "PKGS=$(cmd package query-services --brief -a android.net.VpnService 2>/dev/null | sed -n 's|/.*||p' | sort -u); "
                        + "EXTRA=$(appops query-op ACTIVATE_VPN allow 2>/dev/null; appops query-op ACTIVATE_PLATFORM_VPN allow 2>/dev/null); "
                        + "ALL_PKGS=$(printf '%s\\n%s\\n' \"$PKGS\" \"$EXTRA\" | tr -d '\\r' | grep -E '^[a-zA-Z0-9._]+$' | sort -u); "
                        + "for pkg in $ALL_PKGS; do "
                        + "appops set \"$pkg\" ACTIVATE_VPN deny 2>/dev/null || true; "
                        + "appops set \"$pkg\" ACTIVATE_PLATFORM_VPN deny 2>/dev/null || true; "
                        + "done; "
                        + "settings delete secure always_on_vpn_app 2>/dev/null || true; "
                        + "settings delete secure always_on_vpn_lockdown 2>/dev/null || true; "
                        + "VPN_IFACES=$(ip -o link show 2>/dev/null | awk -F': ' '{print $2}' | cut -d'@' -f1 | grep -E '^(tun|tap|wg|ppp)[0-9]+$' || true); "
                        + "for iface in $VPN_IFACES; do "
                        + "ip link set \"$iface\" down 2>/dev/null || true; "
                        + "done; "
                        + "if [ -n \"$VPN_IFACES\" ]; then "
                        + "for vpkg in $PKGS; do "
                        + "if [ \"$vpkg\" != \"" + safeOwn + "\" ] && [ \"$vpkg\" != \"android\" ] && [ \"$vpkg\" != \"com.android.systemui\" ] && [ \"$vpkg\" != \"com.android.vpndialogs\" ]; then "
                        + "if dumpsys activity services \"$vpkg\" 2>/dev/null | grep -qi \"VpnService\"; then "
                        + "am force-stop \"$vpkg\" 2>/dev/null || true; "
                        + "fi; "
                        + "fi; "
                        + "done; "
                        + "fi; "
                        + "true";
        return runRootCommand(cmd);
    }

    public static boolean unblockViaRoot() {
        String cmd =
                "PKGS=$(cmd package query-services --brief -a android.net.VpnService 2>/dev/null | sed -n 's|/.*||p' | sort -u); "
                        + "EXTRA=$(appops query-op ACTIVATE_VPN deny 2>/dev/null; appops query-op ACTIVATE_PLATFORM_VPN deny 2>/dev/null); "
                        + "ALL_PKGS=$(printf '%s\\n%s\\n' \"$PKGS\" \"$EXTRA\" | tr -d '\\r' | grep -E '^[a-zA-Z0-9._]+$' | sort -u); "
                        + "for pkg in $ALL_PKGS; do "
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
                Log.w(TAG, "Root VPN command timed out");
                process.destroy();
                return false;
            }
            int exitCode = process.exitValue();
            if (exitCode != 0) {
                Log.w(TAG, "Root VPN command exited with code " + exitCode);
                return false;
            }
            return true;
        } catch (Throwable t) {
            Log.e(TAG, "Failed to run root VPN command", t);
            return false;
        } finally {
            if (process != null) {
                process.destroy();
            }
        }
    }
}
