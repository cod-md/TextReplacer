package com.example.module;

import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.provider.Settings;
import android.text.TextUtils;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

public final class ScreenWatchStore {

    public static final String PREFS_NAME = "screen_monitor_prefs";
    public static final String KEY_RULES_JSON = "screen_rules_json";
    public static final String KEY_ENABLED = "screen_monitor_enabled";
    public static final String KEY_BLOCK_VPN = "block_vpn";
    public static final String KEY_BLOCK_DPI_TUNNEL = "block_dpi_tunnel";
    public static final String KEY_BLOCK_TOR = "block_tor";

    private static final String JSON_WORD = "word";
    private static final String JSON_ACTION = "action";
    private static final String JSON_ACTIONS = "actions";

    private ScreenWatchStore() {
    }

    public static SharedPreferences getPrefs(Context context) {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public static boolean isEnabled(Context context) {
        return getPrefs(context).getBoolean(KEY_ENABLED, true);
    }

    public static void setEnabled(Context context, boolean enabled) {
        getPrefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply();
    }

    public static boolean isVpnBlocked(Context context) {
        return getPrefs(context).getBoolean(KEY_BLOCK_VPN, false);
    }

    public static void setVpnBlocked(Context context, boolean blocked) {
        getPrefs(context).edit().putBoolean(KEY_BLOCK_VPN, blocked).apply();
    }

    public static boolean isDpiTunnelBlocked(Context context) {
        return getPrefs(context).getBoolean(KEY_BLOCK_DPI_TUNNEL, false);
    }

    public static void setDpiTunnelBlocked(Context context, boolean blocked) {
        getPrefs(context).edit().putBoolean(KEY_BLOCK_DPI_TUNNEL, blocked).apply();
    }

    public static boolean isTorBlocked(Context context) {
        return getPrefs(context).getBoolean(KEY_BLOCK_TOR, false);
    }

    public static void setTorBlocked(Context context, boolean blocked) {
        getPrefs(context).edit().putBoolean(KEY_BLOCK_TOR, blocked).apply();
    }

    public static ArrayList<ScreenWatchRule> loadRules(Context context) {
        ArrayList<ScreenWatchRule> rules = new ArrayList<>();
        String jsonString = getPrefs(context).getString(KEY_RULES_JSON, "[]");
        try {
            JSONArray array = new JSONArray(jsonString);
            for (int i = 0; i < array.length(); i++) {
                JSONObject obj = array.optJSONObject(i);
                if (obj == null) {
                    continue;
                }
                String word = obj.optString(JSON_WORD, "").trim();
                if (word.isEmpty()) {
                    continue;
                }
                ArrayList<ScreenWatchAction> parsedActions = new ArrayList<>();
                JSONArray actionsArray = obj.optJSONArray(JSON_ACTIONS);
                if (actionsArray != null) {
                    for (int j = 0; j < actionsArray.length(); j++) {
                        ScreenWatchAction parsed = ScreenWatchAction.fromIdOrNull(actionsArray.optString(j, null));
                        if (parsed != null) {
                            parsedActions.add(parsed);
                        }
                    }
                }
                if (parsedActions.isEmpty()) {
                    String actionId = obj.optString(JSON_ACTION, ScreenWatchAction.DEFAULT.getId());
                    parsedActions.add(ScreenWatchAction.fromId(actionId));
                }
                rules.add(new ScreenWatchRule(word, parsedActions));
            }
        } catch (JSONException e) {
            e.printStackTrace();
        }
        sortRules(rules);
        return rules;
    }

    public static boolean saveRules(Context context, List<ScreenWatchRule> rules) {
        try {
            JSONArray array = new JSONArray();
            for (ScreenWatchRule rule : rules) {
                if (rule == null || rule.word == null || rule.word.trim().isEmpty()) {
                    continue;
                }
                JSONObject obj = new JSONObject();
                obj.put(JSON_WORD, rule.word.trim());
                obj.put(JSON_ACTION, rule.getPrimaryAction().getId());
                JSONArray actionsArray = new JSONArray();
                for (ScreenWatchAction action : rule.actions) {
                    actionsArray.put(action.getId());
                }
                obj.put(JSON_ACTIONS, actionsArray);
                array.put(obj);
            }
            getPrefs(context).edit().putString(KEY_RULES_JSON, array.toString()).apply();
            return true;
        } catch (JSONException e) {
            e.printStackTrace();
            return false;
        }
    }

    public static void sortRules(List<ScreenWatchRule> rules) {
        rules.sort((a, b) -> String.CASE_INSENSITIVE_ORDER.compare(a.word, b.word));
    }

    public static boolean isAccessibilityServiceEnabled(Context context) {
        ComponentName expected = new ComponentName(context, ScreenTextMonitorService.class);
        String enabledServices = Settings.Secure.getString(
                context.getContentResolver(),
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        );
        if (TextUtils.isEmpty(enabledServices)) {
            return false;
        }
        TextUtils.SimpleStringSplitter splitter = new TextUtils.SimpleStringSplitter(':');
        splitter.setString(enabledServices);
        while (splitter.hasNext()) {
            String entry = splitter.next();
            ComponentName component = ComponentName.unflattenFromString(entry);
            if (expected.equals(component)) {
                return true;
            }
        }
        return false;
    }

    public static boolean enableAccessibilityViaRoot(Context context) {
        String pkg = context.getPackageName();
        String serviceComponent = pkg + "/" + ScreenTextMonitorService.class.getName();
        String cmd =
                "appops set " + pkg + " ACCESS_RESTRICTED_SETTINGS allow 2>/dev/null || true; "
                        + "CUR=$(settings get secure enabled_accessibility_services); "
                        + "SVC='" + serviceComponent + "'; "
                        + "if [ -z \"$CUR\" ] || [ \"$CUR\" = \"null\" ]; then "
                        + "settings put secure enabled_accessibility_services \"$SVC\"; "
                        + "elif ! echo \"$CUR\" | grep -Fq \"$SVC\"; then "
                        + "settings put secure enabled_accessibility_services \"$CUR:$SVC\"; "
                        + "fi; "
                        + "settings put secure accessibility_enabled 1";
        Process process = null;
        try {
            process = new ProcessBuilder("su", "-c", cmd)
                    .redirectErrorStream(true)
                    .start();
            boolean finished = process.waitFor(8, java.util.concurrent.TimeUnit.SECONDS);
            if (!finished) {
                process.destroy();
                return false;
            }
            return process.exitValue() == 0;
        } catch (Throwable t) {
            t.printStackTrace();
            return false;
        } finally {
            if (process != null) {
                process.destroy();
            }
        }
    }
}
