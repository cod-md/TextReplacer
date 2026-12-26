package com.example.module;

import java.util.Locale;

public enum ScreenWatchAction {
    SHUT_DOWN("SHUT_DOWN", "Turn off device (Shut down)"),
    LOCK_SCREEN("LOCK_SCREEN", "Turn off screen (Lock)"),
    GO_HOME("GO_HOME", "Go to Home screen"),
    GO_BACK("GO_BACK", "Go Back"),
    FORCE_CLOSE_APP("FORCE_CLOSE_APP", "Force-close app"),
    POWER_MENU("POWER_MENU", "Open Power Menu");

    public static final ScreenWatchAction DEFAULT = SHUT_DOWN;

    private final String id;
    private final String displayLabel;

    ScreenWatchAction(String id, String displayLabel) {
        this.id = id;
        this.displayLabel = displayLabel;
    }

    public String getId() {
        return id;
    }

    public String getDisplayLabel() {
        return displayLabel;
    }

    public static ScreenWatchAction fromId(String id) {
        if (id == null || id.trim().isEmpty()) {
            return DEFAULT;
        }
        String normalized = id.trim().toUpperCase(Locale.ROOT);
        for (ScreenWatchAction action : values()) {
            if (action.id.equals(normalized)) {
                return action;
            }
        }
        return DEFAULT;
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
