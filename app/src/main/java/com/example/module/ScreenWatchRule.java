package com.example.module;

public class ScreenWatchRule {
    public final String word;
    public final ScreenWatchAction action;

    public ScreenWatchRule(String word, ScreenWatchAction action) {
        this.word = word;
        this.action = action != null ? action : ScreenWatchAction.DEFAULT;
    }
}
