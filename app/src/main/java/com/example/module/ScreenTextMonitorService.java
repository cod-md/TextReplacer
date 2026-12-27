package com.example.module;

import android.accessibilityservice.AccessibilityService;
import android.content.SharedPreferences;
import android.content.res.Resources;
import android.graphics.Rect;
import android.media.AudioAttributes;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.VibrationAttributes;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.widget.Toast;

import androidx.annotation.NonNull;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

public class ScreenTextMonitorService extends AccessibilityService
        implements SharedPreferences.OnSharedPreferenceChangeListener {

    private static final String TAG = "TextReplacerScreen";
    private static final long SCAN_INTERVAL_MS = 250L;
    private static final long CONFIRM_DELAY_MS = 250L;
    private static final long ACTION_COOLDOWN_MS = 3000L;
    private static final long GUARD_THROTTLE_MS = 2000L;
    private static final long DPI_CHECK_INTERVAL_MS = 15000L;
    private static final long ROOT_CMD_TIMEOUT_SECONDS = 5L;
    private static final int MAX_NODES_PER_WINDOW = 800;
    private static final Pattern SAFE_PACKAGE_PATTERN = Pattern.compile("^[a-zA-Z0-9._]+$");

    private static volatile boolean serviceRunning = false;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService actionExecutor = Executors.newSingleThreadExecutor();
    private final ExecutorService guardExecutor = Executors.newSingleThreadExecutor();
    private final Object rulesLock = new Object();

    private SharedPreferences prefs;
    private ConnectivityManager connectivityManager;
    private PowerManager powerManager;
    private ConnectivityManager.NetworkCallback vpnNetworkCallback;
    private boolean vpnCallbackRegistered = false;

    private volatile boolean monitoringEnabled = true;
    private volatile boolean vpnBlocked = false;
    private volatile boolean dpiTunnelBlocked = false;
    private volatile boolean torBlocked = false;
    private List<NormalizedRule> activeRules = new ArrayList<>();

    private long lastScanTimeMs = 0L;
    private long lastActionTimeMs = 0L;
    private long lastVpnEnforceMs = 0L;
    private long lastDpiEnforceMs = 0L;
    private long lastTorEnforceMs = 0L;
    private boolean scanScheduled = false;
    private boolean confirmScheduled = false;
    private boolean dpiWatchScheduled = false;
    private MatchResult pendingMatch = null;

    private final Runnable scheduledScanRunnable = () -> {
        scanScheduled = false;
        performScreenScan();
    };

    private final Runnable confirmScanRunnable = () -> {
        confirmScheduled = false;
        performConfirmationScan();
    };

    private final Runnable dpiWatchdogRunnable = new Runnable() {
        @Override
        public void run() {
            dpiWatchScheduled = false;
            if (!dpiTunnelBlocked) {
                return;
            }
            if (powerManager == null || powerManager.isInteractive()) {
                enforceDpiBlockIfNeeded(false);
            }
            scheduleDpiWatchdog();
        }
    };

    private static final class NormalizedRule {
        final String originalWord;
        final String lowerWord;
        final List<ScreenWatchAction> actions;

        NormalizedRule(String originalWord, List<ScreenWatchAction> actions) {
            this.originalWord = originalWord;
            this.lowerWord = originalWord.toLowerCase(Locale.ROOT);
            this.actions = ScreenWatchAction.normalizeActions(actions);
        }
    }

    private static final class TextMatch {
        final NormalizedRule rule;
        final String field;

        TextMatch(NormalizedRule rule, String field) {
            this.rule = rule;
            this.field = field;
        }
    }

    private static final class MatchResult {
        final NormalizedRule rule;
        final String targetPackage;
        final String field;
        final Rect bounds;

        MatchResult(NormalizedRule rule, String targetPackage, String field, Rect bounds) {
            this.rule = rule;
            this.targetPackage = targetPackage;
            this.field = field;
            this.bounds = bounds;
        }
    }

    public static boolean isServiceRunning() {
        return serviceRunning;
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        serviceRunning = true;
        connectivityManager = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
        powerManager = (PowerManager) getSystemService(POWER_SERVICE);
        prefs = ScreenWatchStore.getPrefs(this);
        prefs.registerOnSharedPreferenceChangeListener(this);
        reloadConfig();
        Log.i(TAG, "ScreenTextMonitorService connected");
    }

    @Override
    public void onSharedPreferenceChanged(SharedPreferences sharedPreferences, String key) {
        if (ScreenWatchStore.KEY_RULES_JSON.equals(key)
                || ScreenWatchStore.KEY_ENABLED.equals(key)
                || ScreenWatchStore.KEY_BLOCK_VPN.equals(key)
                || ScreenWatchStore.KEY_BLOCK_DPI_TUNNEL.equals(key)
                || ScreenWatchStore.KEY_BLOCK_TOR.equals(key)) {
            reloadConfig();
        }
    }

    private void reloadConfig() {
        monitoringEnabled = ScreenWatchStore.isEnabled(this);
        vpnBlocked = ScreenWatchStore.isVpnBlocked(this);
        dpiTunnelBlocked = ScreenWatchStore.isDpiTunnelBlocked(this);
        torBlocked = ScreenWatchStore.isTorBlocked(this);

        ArrayList<ScreenWatchRule> loaded = ScreenWatchStore.loadRules(this);
        ArrayList<NormalizedRule> normalized = new ArrayList<>(loaded.size());
        for (ScreenWatchRule rule : loaded) {
            if (rule.word != null && !rule.word.trim().isEmpty()) {
                normalized.add(new NormalizedRule(rule.word.trim(), rule.actions));
            }
        }
        synchronized (rulesLock) {
            activeRules = normalized;
        }
        mainHandler.post(() -> {
            cancelPendingConfirmation();
            updateNetworkGuards();
        });
        Log.i(TAG, "Loaded " + normalized.size() + " screen watch rules (enabled=" + monitoringEnabled
                + ", vpnBlocked=" + vpnBlocked + ", dpiTunnelBlocked=" + dpiTunnelBlocked
                + ", torBlocked=" + torBlocked + ")");
    }

    private void updateNetworkGuards() {
        if (vpnBlocked) {
            registerVpnCallback();
            enforceVpnBlockIfNeeded(false);
        } else {
            unregisterVpnCallback();
        }

        if (dpiTunnelBlocked) {
            enforceDpiBlockIfNeeded(false);
            scheduleDpiWatchdog();
        } else {
            cancelDpiWatchdog();
        }

        if (torBlocked) {
            enforceTorBlockIfNeeded(false);
        }
    }

    private void registerVpnCallback() {
        if (vpnCallbackRegistered || connectivityManager == null) {
            return;
        }
        try {
            if (vpnNetworkCallback == null) {
                vpnNetworkCallback = new ConnectivityManager.NetworkCallback() {
                    @Override
                    public void onAvailable(@NonNull Network network) {
                        if (vpnBlocked) {
                            Log.i(TAG, "Detected VPN network while Block VPN is enabled; enforcing block");
                            enforceVpnBlockIfNeeded(true);
                        }
                    }
                };
            }
            NetworkRequest request = new NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_VPN)
                    .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                    .build();
            connectivityManager.registerNetworkCallback(request, vpnNetworkCallback);
            vpnCallbackRegistered = true;
            Log.i(TAG, "Registered VPN monitor callback");
        } catch (Throwable t) {
            Log.e(TAG, "Failed to register VPN monitor callback", t);
        }
    }

    private void unregisterVpnCallback() {
        if (!vpnCallbackRegistered || connectivityManager == null || vpnNetworkCallback == null) {
            return;
        }
        try {
            connectivityManager.unregisterNetworkCallback(vpnNetworkCallback);
        } catch (Throwable ignored) {
        } finally {
            vpnCallbackRegistered = false;
        }
    }

    private void enforceVpnBlockIfNeeded(boolean showToast) {
        long now = System.currentTimeMillis();
        if (now - lastVpnEnforceMs < GUARD_THROTTLE_MS) {
            return;
        }
        lastVpnEnforceMs = now;
        final String ownPkg = getPackageName();
        guardExecutor.execute(() -> {
            if (!vpnBlocked) {
                return;
            }
            boolean ok = VpnBlocker.enforceBlockViaRoot(ownPkg);
            if (showToast && ok) {
                mainHandler.post(() -> Toast.makeText(
                        ScreenTextMonitorService.this,
                        "VPN connection blocked",
                        Toast.LENGTH_SHORT
                ).show());
            }
        });
    }

    private void scheduleDpiWatchdog() {
        if (dpiWatchScheduled || !dpiTunnelBlocked) {
            return;
        }
        dpiWatchScheduled = true;
        mainHandler.postDelayed(dpiWatchdogRunnable, DPI_CHECK_INTERVAL_MS);
    }

    private void cancelDpiWatchdog() {
        mainHandler.removeCallbacks(dpiWatchdogRunnable);
        dpiWatchScheduled = false;
    }

    private void enforceDpiBlockIfNeeded(boolean showToast) {
        long now = System.currentTimeMillis();
        if (now - lastDpiEnforceMs < GUARD_THROTTLE_MS) {
            return;
        }
        lastDpiEnforceMs = now;
        final String ownPkg = getPackageName();
        guardExecutor.execute(() -> {
            if (!dpiTunnelBlocked) {
                return;
            }
            boolean ok = DpiTunnelBlocker.enforceBlockViaRoot(ownPkg);
            if (showToast && ok) {
                mainHandler.post(() -> Toast.makeText(
                        ScreenTextMonitorService.this,
                        "DPI tunnel blocked",
                        Toast.LENGTH_SHORT
                ).show());
            }
        });
    }

    private void enforceTorBlockIfNeeded(boolean showToast) {
        long now = System.currentTimeMillis();
        if (now - lastTorEnforceMs < GUARD_THROTTLE_MS) {
            return;
        }
        lastTorEnforceMs = now;
        final String ownPkg = getPackageName();
        guardExecutor.execute(() -> {
            if (!torBlocked) {
                return;
            }
            boolean ok = TorBlocker.enforceBlockViaRoot(ownPkg);
            if (showToast) {
                mainHandler.post(() -> Toast.makeText(
                        ScreenTextMonitorService.this,
                        ok ? "Tor / Orbot blocked" : "Tor / Orbot closed",
                        Toast.LENGTH_SHORT
                ).show());
            }
        });
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null) {
            return;
        }
        if (event.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            CharSequence eventPkg = event.getPackageName();
            if (eventPkg != null) {
                String pkg = eventPkg.toString();
                if (dpiTunnelBlocked && DpiTunnelBlocker.isDpiTunnelPackage(pkg)) {
                    Log.i(TAG, "Detected DPI tunnel app [" + pkg + "] while blocked; enforcing block");
                    enforceDpiBlockIfNeeded(true);
                }
                if (torBlocked && TorBlocker.isTorPackage(pkg)) {
                    Log.i(TAG, "Detected Tor/Orbot app [" + pkg + "] while blocked; enforcing block");
                    performGlobalAction(GLOBAL_ACTION_HOME);
                    enforceTorBlockIfNeeded(true);
                    return;
                }
            }
        }
        if (!monitoringEnabled) {
            return;
        }
        if (getRulesSnapshot().isEmpty()) {
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastActionTimeMs < ACTION_COOLDOWN_MS) {
            return;
        }
        if (confirmScheduled) {
            return;
        }
        long elapsed = now - lastScanTimeMs;
        if (elapsed >= SCAN_INTERVAL_MS && !scanScheduled) {
            performScreenScan();
        } else if (!scanScheduled) {
            scanScheduled = true;
            long delay = Math.max(0L, SCAN_INTERVAL_MS - elapsed);
            mainHandler.postDelayed(scheduledScanRunnable, delay);
        }
    }

    @Override
    public void onInterrupt() {
        cancelScheduledWork();
    }

    @Override
    public void onDestroy() {
        serviceRunning = false;
        cancelScheduledWork();
        cancelDpiWatchdog();
        unregisterVpnCallback();
        if (prefs != null) {
            prefs.unregisterOnSharedPreferenceChangeListener(this);
        }
        actionExecutor.shutdownNow();
        guardExecutor.shutdownNow();
        super.onDestroy();
    }

    private void cancelScheduledWork() {
        mainHandler.removeCallbacks(scheduledScanRunnable);
        scanScheduled = false;
        cancelPendingConfirmation();
    }

    private void cancelPendingConfirmation() {
        mainHandler.removeCallbacks(confirmScanRunnable);
        confirmScheduled = false;
        pendingMatch = null;
    }

    private List<NormalizedRule> getRulesSnapshot() {
        synchronized (rulesLock) {
            return activeRules;
        }
    }

    private void performScreenScan() {
        if (!monitoringEnabled || confirmScheduled) {
            return;
        }
        List<NormalizedRule> rules = getRulesSnapshot();
        if (rules.isEmpty()) {
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastActionTimeMs < ACTION_COOLDOWN_MS) {
            return;
        }
        lastScanTimeMs = now;

        MatchResult match = findScreenMatch(rules);
        if (match != null) {
            scheduleConfirmation(match);
        }
    }

    private void scheduleConfirmation(MatchResult match) {
        pendingMatch = match;
        confirmScheduled = true;
        mainHandler.removeCallbacks(scheduledScanRunnable);
        scanScheduled = false;
        mainHandler.removeCallbacks(confirmScanRunnable);
        mainHandler.postDelayed(confirmScanRunnable, CONFIRM_DELAY_MS);
        Log.d(TAG, "Pending screen word [" + match.rule.originalWord + "] (pkg=" + match.targetPackage
                + ", field=" + match.field + ", bounds=" + match.bounds.toShortString() + ")");
    }

    private void performConfirmationScan() {
        MatchResult pending = pendingMatch;
        pendingMatch = null;

        if (pending == null || !monitoringEnabled) {
            return;
        }
        List<NormalizedRule> rules = getRulesSnapshot();
        if (rules.isEmpty()) {
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastActionTimeMs < ACTION_COOLDOWN_MS) {
            return;
        }
        lastScanTimeMs = now;

        MatchResult confirmed = findScreenMatch(rules);
        if (confirmed == null) {
            Log.d(TAG, "Discarded transient screen match [" + pending.rule.originalWord
                    + "] (pkg=" + pending.targetPackage + ")");
            return;
        }

        if (Objects.equals(confirmed.targetPackage, pending.targetPackage)
                && confirmed.rule.lowerWord.equals(pending.rule.lowerWord)) {
            triggerRule(confirmed);
        } else {
            scheduleConfirmation(confirmed);
        }
    }

    private MatchResult findScreenMatch(List<NormalizedRule> rules) {
        String ownPackage = getPackageName();
        int activeWindowId = -1;
        String activePackage = null;

        List<AccessibilityWindowInfo> windows = null;
        try {
            windows = getWindows();
        } catch (Throwable t) {
            Log.e(TAG, "Error retrieving windows", t);
        }

        AccessibilityNodeInfo activeRoot = null;
        try {
            activeRoot = getRootInActiveWindow();
            if (activeRoot != null) {
                activeWindowId = activeRoot.getWindowId();
                CharSequence pkgSeq = activeRoot.getPackageName();
                activePackage = pkgSeq != null ? pkgSeq.toString() : null;

                if (ownPackage.equals(activePackage)) {
                    // Never trigger while viewing or editing inside Text Replacer itself.
                    return null;
                }

                AccessibilityWindowInfo matchingActiveWindow = findWindowById(windows, activeWindowId);
                boolean activeIsAppWindow;
                if (matchingActiveWindow != null) {
                    activeIsAppWindow = matchingActiveWindow.getType() == AccessibilityWindowInfo.TYPE_APPLICATION;
                } else {
                    activeIsAppWindow = !isIgnoredSystemPackage(activePackage);
                }

                if (activeIsAppWindow && !isIgnoredSystemPackage(activePackage)) {
                    Rect activeBounds = getWindowBounds(matchingActiveWindow);
                    MatchResult match = scanNodeTree(activeRoot, activePackage, activeBounds, rules, ownPackage);
                    if (match != null) {
                        return match;
                    }
                }
            }
        } catch (Throwable t) {
            Log.e(TAG, "Error scanning active window", t);
        } finally {
            recycleQuietly(activeRoot);
        }

        if (windows == null) {
            return null;
        }

        // Scan other visible application windows (e.g., split-screen, PiP, freeform).
        // Non-application windows (system UI, notifications, IME keyboard, overlays) are skipped,
        // and matches are always attributed to the matched window's own package.
        for (AccessibilityWindowInfo window : windows) {
            if (window == null) {
                continue;
            }
            if (window.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) {
                continue;
            }
            if (activeWindowId != -1 && window.getId() == activeWindowId) {
                continue;
            }
            AccessibilityNodeInfo windowRoot = null;
            try {
                windowRoot = window.getRoot();
                if (windowRoot == null) {
                    continue;
                }
                CharSequence pkgSeq = windowRoot.getPackageName();
                String windowPkg = pkgSeq != null ? pkgSeq.toString() : null;
                if (ownPackage.equals(windowPkg) || isIgnoredSystemPackage(windowPkg)) {
                    continue;
                }
                if (activeWindowId == -1 && activePackage != null && activePackage.equals(windowPkg)) {
                    // Active window root was already scanned above.
                    continue;
                }
                Rect windowBounds = getWindowBounds(window);
                MatchResult match = scanNodeTree(windowRoot, windowPkg, windowBounds, rules, ownPackage);
                if (match != null) {
                    return match;
                }
            } catch (Throwable t) {
                Log.e(TAG, "Error scanning window", t);
            } finally {
                recycleQuietly(windowRoot);
            }
        }
        return null;
    }

    private AccessibilityWindowInfo findWindowById(List<AccessibilityWindowInfo> windows, int windowId) {
        if (windows == null || windowId == -1) {
            return null;
        }
        for (AccessibilityWindowInfo window : windows) {
            if (window != null && window.getId() == windowId) {
                return window;
            }
        }
        return null;
    }

    private Rect getWindowBounds(AccessibilityWindowInfo window) {
        Rect rect = new Rect();
        if (window != null) {
            window.getBoundsInScreen(rect);
        }
        if (rect.isEmpty()) {
            DisplayMetrics dm = Resources.getSystem().getDisplayMetrics();
            if (dm != null && dm.widthPixels > 0 && dm.heightPixels > 0) {
                rect.set(0, 0, dm.widthPixels, dm.heightPixels);
            }
        }
        return rect;
    }

    private boolean isIgnoredSystemPackage(String pkg) {
        return "android".equals(pkg) || "com.android.systemui".equals(pkg);
    }

    private MatchResult scanNodeTree(
            AccessibilityNodeInfo root,
            String windowPackage,
            Rect windowBounds,
            List<NormalizedRule> rules,
            String ownPackage
    ) {
        ArrayDeque<AccessibilityNodeInfo> queue = new ArrayDeque<>();
        queue.add(root);
        Rect tempBounds = new Rect();
        int visited = 0;

        try {
            while (!queue.isEmpty() && visited < MAX_NODES_PER_WINDOW) {
                AccessibilityNodeInfo node = queue.poll();
                if (node == null) {
                    continue;
                }
                visited++;

                boolean isRoot = (node == root);
                try {
                    if (!node.isVisibleToUser()) {
                        continue;
                    }
                    CharSequence nodePkgSeq = node.getPackageName();
                    if (nodePkgSeq != null && ownPackage.contentEquals(nodePkgSeq)) {
                        continue;
                    }
                    if (hasVisibleBounds(node, windowBounds, tempBounds)) {
                        TextMatch matched = matchNode(node, rules);
                        if (matched != null) {
                            return new MatchResult(matched.rule, windowPackage, matched.field, new Rect(tempBounds));
                        }
                    }
                    int childCount = node.getChildCount();
                    for (int i = 0; i < childCount && (visited + queue.size()) < MAX_NODES_PER_WINDOW; i++) {
                        AccessibilityNodeInfo child = node.getChild(i);
                        if (child != null) {
                            queue.add(child);
                        }
                    }
                } finally {
                    if (!isRoot) {
                        recycleQuietly(node);
                    }
                }
            }
        } finally {
            while (!queue.isEmpty()) {
                AccessibilityNodeInfo remaining = queue.poll();
                if (remaining != null && remaining != root) {
                    recycleQuietly(remaining);
                }
            }
        }
        return null;
    }

    private boolean hasVisibleBounds(AccessibilityNodeInfo node, Rect windowBounds, Rect outBounds) {
        node.getBoundsInScreen(outBounds);
        if (outBounds.width() <= 0 || outBounds.height() <= 0) {
            return false;
        }
        return windowBounds.isEmpty() || Rect.intersects(windowBounds, outBounds);
    }

    private TextMatch matchNode(AccessibilityNodeInfo node, List<NormalizedRule> rules) {
        NormalizedRule matched = matchText(node.getText(), rules);
        if (matched != null) {
            return new TextMatch(matched, "text");
        }
        matched = matchText(node.getContentDescription(), rules);
        if (matched != null) {
            return new TextMatch(matched, "contentDescription");
        }
        return null;
    }

    private NormalizedRule matchText(CharSequence text, List<NormalizedRule> rules) {
        if (text == null || text.length() == 0) {
            return null;
        }
        String lower = text.toString().toLowerCase(Locale.ROOT);
        for (NormalizedRule rule : rules) {
            if (containsWholeWord(lower, rule.lowerWord)) {
                return rule;
            }
        }
        return null;
    }

    static boolean containsWholeWord(String lowerText, String lowerWord) {
        if (lowerText == null || lowerWord == null || lowerWord.isEmpty()) {
            return false;
        }
        int textLen = lowerText.length();
        int wordLen = lowerWord.length();
        if (wordLen > textLen) {
            return false;
        }
        int searchFrom = 0;
        while (searchFrom <= textLen - wordLen) {
            int idx = lowerText.indexOf(lowerWord, searchFrom);
            if (idx < 0) {
                return false;
            }
            int end = idx + wordLen;
            boolean startBoundary = (idx == 0) || !isWordChar(lowerText.codePointBefore(idx));
            boolean endBoundary = (end == textLen) || !isWordChar(lowerText.codePointAt(end));
            if (startBoundary && endBoundary) {
                return true;
            }
            searchFrom = idx + 1;
        }
        return false;
    }

    private static boolean isWordChar(int codePoint) {
        return Character.isLetterOrDigit(codePoint);
    }

    private void triggerRule(MatchResult match) {
        lastActionTimeMs = System.currentTimeMillis();
        cancelScheduledWork();

        NormalizedRule rule = match.rule;
        String targetPackage = match.targetPackage;
        List<ScreenWatchAction> actions = rule.actions;

        StringBuilder actionIds = new StringBuilder();
        for (int i = 0; i < actions.size(); i++) {
            if (i > 0) {
                actionIds.append(",");
            }
            actionIds.append(actions.get(i).getId());
        }

        Log.i(TAG, "Confirmed screen word [" + rule.originalWord + "] -> actions [" + actionIds
                + "] (pkg=" + targetPackage + ", field=" + match.field
                + ", bounds=" + match.bounds.toShortString() + ")");

        executeActionsInOrder(actions, targetPackage);
    }

    private void executeActionsInOrder(List<ScreenWatchAction> actions, String targetPackage) {
        final List<ScreenWatchAction> ordered = ScreenWatchAction.normalizeActions(actions);
        final boolean hasGoHome = ordered.contains(ScreenWatchAction.GO_HOME);
        final boolean hasLockScreen = ordered.contains(ScreenWatchAction.LOCK_SCREEN);
        final boolean hasShutDown = ordered.contains(ScreenWatchAction.SHUT_DOWN);

        actionExecutor.execute(() -> {
            boolean didGoHome = false;
            boolean didLockScreen = false;

            for (ScreenWatchAction action : ordered) {
                switch (action) {
                    case VIBRATE:
                        performVibration(hasShutDown);
                        break;
                    case GO_BACK:
                        performGlobalActionAndWait(GLOBAL_ACTION_BACK);
                        break;
                    case GO_HOME:
                        performGlobalActionAndWait(GLOBAL_ACTION_HOME);
                        didGoHome = true;
                        break;
                    case FORCE_CLOSE_APP: {
                        boolean canForceStop = targetPackage != null
                                && SAFE_PACKAGE_PATTERN.matcher(targetPackage).matches()
                                && !getPackageName().equals(targetPackage)
                                && !isIgnoredSystemPackage(targetPackage);
                        boolean succeeded = canForceStop && runRootCommand("am force-stop " + targetPackage);
                        if (!succeeded && !didGoHome && !hasGoHome) {
                            performGlobalActionAndWait(GLOBAL_ACTION_HOME);
                            didGoHome = true;
                        }
                        break;
                    }
                    case POWER_MENU:
                        performGlobalActionAndWait(GLOBAL_ACTION_POWER_DIALOG);
                        break;
                    case LOCK_SCREEN:
                        performGlobalActionAndWait(GLOBAL_ACTION_LOCK_SCREEN);
                        didLockScreen = true;
                        break;
                    case SHUT_DOWN: {
                        boolean succeeded = runRootCommand("svc power shutdown || reboot -p");
                        if (!succeeded) {
                            if (!didLockScreen && !hasLockScreen) {
                                performGlobalActionAndWait(GLOBAL_ACTION_LOCK_SCREEN);
                                didLockScreen = true;
                            }
                            mainHandler.post(() -> Toast.makeText(
                                    ScreenTextMonitorService.this,
                                    "Root shutdown unavailable; locked screen instead",
                                    Toast.LENGTH_SHORT
                            ).show());
                        }
                        break;
                    }
                }
            }
        });
    }

    @SuppressWarnings("deprecation")
    private void performVibration(boolean waitBeforeShutdown) {
        try {
            // Primary path on rooted devices: cmd vibrator_manager bypasses background/OEM/DND suppression
            // (notably on MIUI/HyperOS where AccessibilityService.Vibrator calls can be silently dropped).
            String rootVibrateCmd =
                    "(cmd vibrator_manager synced -f oneshot 220 && sleep 0.34 && cmd vibrator_manager synced -f oneshot 280) >/dev/null 2>&1 "
                            + "|| (cmd vibrator_manager synced oneshot 220 && sleep 0.34 && cmd vibrator_manager synced oneshot 280) >/dev/null 2>&1 "
                            + "|| cmd vibrator_manager oneshot 400 >/dev/null 2>&1 "
                            + "|| cmd vibrator vibrate 400 >/dev/null 2>&1 "
                            + "|| ( [ -w /sys/class/timed_output/vibrator/enable ] && echo 400 > /sys/class/timed_output/vibrator/enable )";
            boolean rootOk = runRootCommand(rootVibrateCmd);
            if (rootOk) {
                Log.i(TAG, "Triggered vibration via root vibrator command");
                if (waitBeforeShutdown) {
                    Thread.sleep(300L);
                }
                return;
            }

            Vibrator vibrator = null;
            VibratorManager vibratorManager = (VibratorManager) getSystemService(VIBRATOR_MANAGER_SERVICE);
            if (vibratorManager != null) {
                vibrator = vibratorManager.getDefaultVibrator();
            }
            if (vibrator == null) {
                vibrator = (Vibrator) getSystemService(VIBRATOR_SERVICE);
            }
            if (vibrator == null || !vibrator.hasVibrator()) {
                Log.w(TAG, "No vibrator available on device");
                return;
            }

            VibrationEffect effect = vibrator.hasAmplitudeControl()
                    ? VibrationEffect.createWaveform(new long[]{0, 250, 120, 300}, new int[]{0, 255, 0, 255}, -1)
                    : VibrationEffect.createOneShot(450L, VibrationEffect.DEFAULT_AMPLITUDE);

            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    VibrationAttributes attrs = new VibrationAttributes.Builder()
                            .setUsage(VibrationAttributes.USAGE_ACCESSIBILITY)
                            .build();
                    vibrator.vibrate(effect, attrs);
                } else {
                    AudioAttributes attrs = new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
                            .build();
                    vibrator.vibrate(effect, attrs);
                }
                Log.i(TAG, "Triggered vibration via Vibrator API (USAGE_ACCESSIBILITY)");
            } catch (Throwable attrErr) {
                Log.w(TAG, "Vibrator API with accessibility attributes failed, retrying default", attrErr);
                vibrator.vibrate(effect);
            }

            if (waitBeforeShutdown) {
                Thread.sleep(300L);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Throwable t) {
            Log.e(TAG, "Failed to vibrate device", t);
        }
    }

    private void performGlobalActionAndWait(int globalAction) {
        CountDownLatch latch = new CountDownLatch(1);
        mainHandler.post(() -> {
            try {
                performGlobalAction(globalAction);
            } finally {
                latch.countDown();
            }
        });
        try {
            latch.await(1500L, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private boolean runRootCommand(String command) {
        Process process = null;
        try {
            process = new ProcessBuilder("su", "-c", command)
                    .redirectErrorStream(true)
                    .start();
            boolean finished = process.waitFor(ROOT_CMD_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            if (!finished) {
                Log.w(TAG, "Root command timed out: " + command);
                process.destroy();
                return false;
            }
            int exitCode = process.exitValue();
            if (exitCode != 0) {
                Log.w(TAG, "Root command exited with code " + exitCode + ": " + command);
                return false;
            }
            return true;
        } catch (Throwable t) {
            Log.e(TAG, "Failed to run root command: " + command, t);
            return false;
        } finally {
            if (process != null) {
                process.destroy();
            }
        }
    }

    @SuppressWarnings("deprecation")
    private void recycleQuietly(AccessibilityNodeInfo node) {
        if (node == null || Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            return;
        }
        try {
            node.recycle();
        } catch (Throwable ignored) {
        }
    }
}
