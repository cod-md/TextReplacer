package com.example.module;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public enum ScreenWatchAction {
    SHUT_DOWN("SHUT_DOWN", "Turn off device (Shut down)", 60),
    LOCK_SCREEN("LOCK_SCREEN", "Turn off screen (Lock)", 50),
    GO_HOME("GO_HOME", "Go to Home screen", 20),
    GO_BACK("GO_BACK", "Go Back", 10),
    FORCE_CLOSE_APP("FORCE_CLOSE_APP", "Force-close app", 30),
    POWER_MENU("POWER_MENU", "Open Power Menu", 40),
    VIBRATE("VIBRATE", "Vibrate device", 5);

    public static final ScreenWatchAction DEFAULT = SHUT_DOWN;

    private final String id;
    private final String displayLabel;
    private final int executionOrder;

    ScreenWatchAction(String id, String displayLabel, int executionOrder) {
        this.id = id;
        this.displayLabel = displayLabel;
        this.executionOrder = executionOrder;
    }

    public String getId() {
        return id;
    }

    public String getDisplayLabel() {
        return displayLabel;
    }

    public int getExecutionOrder() {
        return executionOrder;
    }

    public static ScreenWatchAction fromIdOrNull(String id) {
        if (id == null || id.trim().isEmpty()) {
            return null;
        }
        String normalized = id.trim().toUpperCase(Locale.ROOT);
        for (ScreenWatchAction action : values()) {
            if (action.id.equals(normalized)) {
                return action;
            }
        }
        return null;
    }

    public static ScreenWatchAction fromId(String id) {
        ScreenWatchAction parsed = fromIdOrNull(id);
        return parsed != null ? parsed : DEFAULT;
    }

    public static List<ScreenWatchAction> normalizeActions(List<ScreenWatchAction> input) {
        Set<ScreenWatchAction> unique = new LinkedHashSet<>();
        if (input != null) {
            for (ScreenWatchAction action : input) {
                if (action != null) {
                    unique.add(action);
                }
            }
        }
        if (unique.isEmpty()) {
            return new ArrayList<>(Collections.singletonList(DEFAULT));
        }
        ArrayList<ScreenWatchAction> sorted = new ArrayList<>(unique);
        sorted.sort(Comparator.comparingInt(ScreenWatchAction::getExecutionOrder));
        return sorted;
    }

    public static String formatSummary(List<ScreenWatchAction> actions) {
        List<ScreenWatchAction> normalized = normalizeActions(actions);
        if (normalized.size() == 1) {
            return "Action: " + normalized.get(0).displayLabel;
        }
        StringBuilder sb = new StringBuilder("Actions:");
        for (ScreenWatchAction action : normalized) {
            sb.append("\n• ").append(action.displayLabel);
        }
        return sb.toString();
    }

    public static String[] getDisplayLabels() {
        ScreenWatchAction[] all = values();
        String[] labels = new String[all.length];
        for (int i = 0; i < all.length; i++) {
            labels[i] = all[i].displayLabel;
        }
        return labels;
    }

    public static ScreenWatchAction fromPosition(int position) {
        ScreenWatchAction[] all = values();
        if (position < 0 || position >= all.length) {
            return DEFAULT;
        }
        return all[position];
    }

    public int getPosition() {
        return ordinal();
    }
}
