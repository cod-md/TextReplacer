package com.example.module;

import java.util.Collections;
import java.util.List;

public class ScreenWatchRule {
    public final String word;
    public final List<ScreenWatchAction> actions;

    public ScreenWatchRule(String word, ScreenWatchAction action) {
        this(word, action != null ? Collections.singletonList(action) : null);
    }

    public ScreenWatchRule(String word, List<ScreenWatchAction> actions) {
        this.word = word;
        this.actions = Collections.unmodifiableList(ScreenWatchAction.normalizeActions(actions));
    }

    public boolean hasAction(ScreenWatchAction action) {
        return action != null && actions.contains(action);
    }

    public ScreenWatchAction getPrimaryAction() {
        return actions.isEmpty() ? ScreenWatchAction.DEFAULT : actions.get(0);
    }
}
