package com.example.module;

import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.SwitchCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import io.github.libxposed.service.XposedService;
import io.github.libxposed.service.XposedServiceHelper;

public class MainActivity extends AppCompatActivity {

    private static final String PREFS_NAME = "mod_prefs";
    private static final String WORD_MAP_KEY = "word_map";
    private static final String LOCK_PRIVATE_DNS_KEY = "lock_private_dns";
    private static final String BLOCK_VPN_KEY = "block_vpn";
    private static final String BLOCK_DPI_TUNNEL_KEY = "block_dpi_tunnel";
    private static final String BLOCK_TOR_KEY = "block_tor";
    private static final String REQUIRED_LINE_1 = "Wallahi i am fully aware of what i am doing";
    private static final String REQUIRED_LINE_2 = "And its not something that ruins my life";

    private SharedPreferences remotePrefs;
    private final HashMap<String, String> wordMap = new HashMap<>();
    private final ArrayList<ScreenWatchRule> screenRules = new ArrayList<>();

    private WordAdapter adapter;
    private ScreenWatchAdapter screenWatchAdapter;
    private Button lockPrivateDnsButton;
    private Button blockVpnButton;
    private Button blockDpiTunnelButton;
    private Button blockTorButton;
    private Button tabTypedButton;
    private Button tabScreenButton;
    private View tabTypedIndicator;
    private View tabScreenIndicator;
    private View typedTabContainer;
    private View screenTabContainer;
    private TextView screenServiceStatusText;
    private Button enableAccessibilityButton;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        setContentView(R.layout.activity_main);

        View lockContainer = findViewById(R.id.lockContainer);
        View mainContentContainer = findViewById(R.id.mainContentContainer);
        EditText lockInput = findViewById(R.id.lockInput);
        Button unlockButton = findViewById(R.id.unlockButton);

        lockInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                unlockButton.setEnabled(isUnlockPhraseValid(s != null ? s.toString() : ""));
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });

        unlockButton.setOnClickListener(v -> {
            String entered = lockInput.getText() != null ? lockInput.getText().toString() : "";
            if (isUnlockPhraseValid(entered)) {
                lockContainer.setVisibility(View.GONE);
                mainContentContainer.setVisibility(View.VISIBLE);
            } else {
                lockInput.setError("Please type the exact required text");
            }
        });

        RecyclerView recyclerView = findViewById(R.id.recyclerView);
        Button addButton = findViewById(R.id.addButton);
        Button addWordListButton = findViewById(R.id.addWordListButton);
        lockPrivateDnsButton = findViewById(R.id.lockPrivateDnsButton);
        blockVpnButton = findViewById(R.id.blockVpnButton);
        blockDpiTunnelButton = findViewById(R.id.blockDpiTunnelButton);
        blockTorButton = findViewById(R.id.blockTorButton);

        recyclerView.setLayoutManager(new LinearLayoutManager(this));

        adapter = new WordAdapter(
                new ArrayList<>(),
                new WordAdapter.OnWordActionListener() {

                    @Override
                    public void onEdit(String badWord, String replacement) {
                        showWordDialog(badWord, replacement);
                    }

                    @Override
                    public void onDelete(String badWord) {
                        deleteWord(badWord);
                    }
                }
        );

        recyclerView.setAdapter(adapter);

        addButton.setOnClickListener(v -> showWordDialog(null, null));
        addWordListButton.setOnClickListener(v -> showBulkAddWordsDialog());
        lockPrivateDnsButton.setOnClickListener(v -> togglePrivateDnsLock());
        blockVpnButton.setOnClickListener(v -> toggleVpnBlock());
        blockDpiTunnelButton.setOnClickListener(v -> toggleDpiTunnelBlock());
        blockTorButton.setOnClickListener(v -> toggleTorBlock());

        updateBlockVpnButton();
        updateBlockDpiTunnelButton();
        updateBlockTorButton();
        setupTabsAndScreenWatch();

        /*
         * Connect to LSPosed/libxposed service.
         */
        XposedServiceHelper.registerListener(
                new XposedServiceHelper.OnServiceListener() {

                    @Override
                    public void onServiceBind(XposedService service) {

                        runOnUiThread(() -> {

                            try {
                                remotePrefs =
                                        service.getRemotePreferences(PREFS_NAME);

                                loadWords();
                                updatePrivateDnsLockButton();
                                syncGuardFlagsToRemotePrefs();
                                updateBlockVpnButton();
                                updateBlockDpiTunnelButton();
                                updateBlockTorButton();

                            } catch (Exception e) {

                                Toast.makeText(
                                        MainActivity.this,
                                        "Failed to connect to LSPosed",
                                        Toast.LENGTH_LONG
                                ).show();

                                e.printStackTrace();
                            }
                        });
                    }

                    @Override
                    public void onServiceDied(XposedService service) {

                        runOnUiThread(() -> {

                            remotePrefs = null;

                            Toast.makeText(
                                    MainActivity.this,
                                    "LSPosed service disconnected",
                                    Toast.LENGTH_SHORT
                            ).show();
                        });
                    }
                }
        );
    }

    private boolean isUnlockPhraseValid(String input) {
        if (input == null) {
            return false;
        }
        String normalized = input.replace("\r\n", "\n").replace("\r", "\n").trim();
        String[] lines = normalized.split("\n");
        if (lines.length != 2) {
            return false;
        }
        String line1 = lines[0].trim().replaceAll("\\s+", " ");
        String line2 = lines[1].trim().replaceAll("\\s+", " ");
        return line1.equalsIgnoreCase(REQUIRED_LINE_1)
                && line2.equalsIgnoreCase(REQUIRED_LINE_2);
    }

    private void updatePrivateDnsLockButton() {
        if (lockPrivateDnsButton == null) {
            return;
        }
        boolean isLocked = remotePrefs != null
                && remotePrefs.getBoolean(LOCK_PRIVATE_DNS_KEY, false);
        lockPrivateDnsButton.setText(
                isLocked ? "Private DNS: Locked (Tap to Unlock)" : "Lock Private DNS"
        );
    }

    private void togglePrivateDnsLock() {
        if (remotePrefs == null) {
            Toast.makeText(
                    this,
                    "Waiting for LSPosed service...",
                    Toast.LENGTH_SHORT
            ).show();
            return;
        }

        boolean currentlyLocked = remotePrefs.getBoolean(LOCK_PRIVATE_DNS_KEY, false);

        if (!currentlyLocked) {
            new AlertDialog.Builder(this)
                    .setTitle("Lock Private DNS?")
                    .setMessage(
                            "This will block changing Private DNS mode and Private DNS toggles in Android Settings.\n\nMake sure Settings (com.android.settings) is enabled in LSPosed scope for Text Replacer."
                    )
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Activate Lock", (dialog, which) -> {
                        remotePrefs.edit()
                                .putBoolean(LOCK_PRIVATE_DNS_KEY, true)
                                .apply();
                        updatePrivateDnsLockButton();
                        Toast.makeText(
                                this,
                                "Private DNS locked in Settings",
                                Toast.LENGTH_SHORT
                        ).show();
                    })
                    .show();
        } else {
            new AlertDialog.Builder(this)
                    .setTitle("Unlock Private DNS?")
                    .setMessage("Allow changing Private DNS settings again from Android Settings?")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Unlock", (dialog, which) -> {
                        remotePrefs.edit()
                                .putBoolean(LOCK_PRIVATE_DNS_KEY, false)
                                .apply();
                        updatePrivateDnsLockButton();
                        Toast.makeText(
                                this,
                                "Private DNS unlocked",
                                Toast.LENGTH_SHORT
                        ).show();
                    })
                    .show();
        }
    }

    private void syncGuardFlagsToRemotePrefs() {
        if (remotePrefs == null) {
            return;
        }
        remotePrefs.edit()
                .putBoolean(BLOCK_VPN_KEY, ScreenWatchStore.isVpnBlocked(this))
                .putBoolean(BLOCK_DPI_TUNNEL_KEY, ScreenWatchStore.isDpiTunnelBlocked(this))
                .putBoolean(BLOCK_TOR_KEY, ScreenWatchStore.isTorBlocked(this))
                .apply();
    }

    private void updateBlockVpnButton() {
        if (blockVpnButton == null) {
            return;
        }
        boolean blocked = ScreenWatchStore.isVpnBlocked(this);
        blockVpnButton.setText(
                blocked ? "VPN: Blocked (Tap to Unblock)" : "Block VPN"
        );
    }

    private void toggleVpnBlock() {
        boolean currentlyBlocked = ScreenWatchStore.isVpnBlocked(this);

        if (!currentlyBlocked) {
            new AlertDialog.Builder(this)
                    .setTitle("Block All VPNs?")
                    .setMessage(
                            "This will prevent VPN apps from connecting by denying VPN AppOps permissions via root, disconnecting active VPN tunnels, clearing always-on VPN settings, and locking VPN settings via LSPosed when enabled.\n\nKeep the Accessibility Service enabled so newly started VPN connections are blocked automatically."
                    )
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Block VPNs", (dialog, which) -> {
                        ScreenWatchStore.setVpnBlocked(this, true);
                        syncGuardFlagsToRemotePrefs();
                        updateBlockVpnButton();
                        blockVpnButton.setEnabled(false);
                        new Thread(() -> {
                            boolean ok = VpnBlocker.enforceBlockViaRoot(getPackageName());
                            runOnUiThread(() -> {
                                blockVpnButton.setEnabled(true);
                                updateBlockVpnButton();
                                Toast.makeText(
                                        this,
                                        ok
                                                ? "VPN blocking activated"
                                                : "VPN block saved (grant root for full enforcement)",
                                        Toast.LENGTH_LONG
                                ).show();
                            });
                        }).start();
                    })
                    .show();
        } else {
            new AlertDialog.Builder(this)
                    .setTitle("Unblock VPNs?")
                    .setMessage("Allow VPN apps to connect again and restore default VPN permissions?")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Unblock", (dialog, which) -> {
                        ScreenWatchStore.setVpnBlocked(this, false);
                        syncGuardFlagsToRemotePrefs();
                        updateBlockVpnButton();
                        blockVpnButton.setEnabled(false);
                        new Thread(() -> {
                            boolean ok = VpnBlocker.unblockViaRoot();
                            runOnUiThread(() -> {
                                blockVpnButton.setEnabled(true);
                                updateBlockVpnButton();
                                Toast.makeText(
                                        this,
                                        ok ? "VPNs unblocked" : "VPN block disabled",
                                        Toast.LENGTH_SHORT
                                ).show();
                            });
                        }).start();
                    })
                    .show();
        }
    }

    private void updateBlockDpiTunnelButton() {
        if (blockDpiTunnelButton == null) {
            return;
        }
        boolean blocked = ScreenWatchStore.isDpiTunnelBlocked(this);
        blockDpiTunnelButton.setText(
                blocked ? "DPI Tunnels: Blocked (Tap to Unblock)" : "Block DPI Tunnels"
        );
    }

    private void toggleDpiTunnelBlock() {
        boolean currentlyBlocked = ScreenWatchStore.isDpiTunnelBlocked(this);

        if (!currentlyBlocked) {
            new AlertDialog.Builder(this)
                    .setTitle("Block DPI Tunnels?")
                    .setMessage(
                            "This will block DPI circumvention tunnels (e.g., DPITunnel, ByeDPI, PowerTunnel, Zapret, SpoofDPI, GreenTunnel) by stopping their apps and native daemons, denying their VPN permissions, clearing global HTTP/PAC proxy settings, and removing their NFQUEUE/custom iptables rules via root.\n\nKeep the Accessibility Service enabled for live monitoring."
                    )
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Block DPI Tunnels", (dialog, which) -> {
                        ScreenWatchStore.setDpiTunnelBlocked(this, true);
                        syncGuardFlagsToRemotePrefs();
                        updateBlockDpiTunnelButton();
                        blockDpiTunnelButton.setEnabled(false);
                        new Thread(() -> {
                            boolean ok = DpiTunnelBlocker.enforceBlockViaRoot(getPackageName());
                            runOnUiThread(() -> {
                                blockDpiTunnelButton.setEnabled(true);
                                updateBlockDpiTunnelButton();
                                Toast.makeText(
                                        this,
                                        ok
                                                ? "DPI tunnel blocking activated"
                                                : "DPI block saved (grant root for full enforcement)",
                                        Toast.LENGTH_LONG
                                ).show();
                            });
                        }).start();
                    })
                    .show();
        } else {
            new AlertDialog.Builder(this)
                    .setTitle("Unblock DPI Tunnels?")
                    .setMessage("Stop blocking DPI tunnel apps and proxy settings?")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Unblock", (dialog, which) -> {
                        ScreenWatchStore.setDpiTunnelBlocked(this, false);
                        syncGuardFlagsToRemotePrefs();
                        updateBlockDpiTunnelButton();
                        blockDpiTunnelButton.setEnabled(false);
                        boolean keepVpnBlocked = ScreenWatchStore.isVpnBlocked(this);
                        new Thread(() -> {
                            boolean ok = DpiTunnelBlocker.unblockViaRoot(keepVpnBlocked);
                            runOnUiThread(() -> {
                                blockDpiTunnelButton.setEnabled(true);
                                updateBlockDpiTunnelButton();
                                Toast.makeText(
                                        this,
                                        ok ? "DPI tunnels unblocked" : "DPI tunnel block disabled",
                                        Toast.LENGTH_SHORT
                                ).show();
                            });
                        }).start();
                    })
                    .show();
        }
    }

    private void updateBlockTorButton() {
        if (blockTorButton == null) {
            return;
        }
        boolean blocked = ScreenWatchStore.isTorBlocked(this);
        blockTorButton.setText(
                blocked ? "Tor / Orbot: Blocked (Tap to Unblock)" : "Block Tor / Orbot"
        );
    }

    private void toggleTorBlock() {
        boolean currentlyBlocked = ScreenWatchStore.isTorBlocked(this);

        if (!currentlyBlocked) {
            new AlertDialog.Builder(this)
                    .setTitle("Block Tor / Orbot?")
                    .setMessage(
                            "This will stop and disable Tor / Orbot apps (Orbot, Tor Browser, Orfox, Onion Browser), kill Tor daemons (tor, obfs4proxy, lyrebird, snowflake-client), and deny their VPN permissions via root.\n\nKeep the Accessibility Service enabled so newly installed Tor/Orbot apps are blocked on launch."
                    )
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Block Tor / Orbot", (dialog, which) -> {
                        ScreenWatchStore.setTorBlocked(this, true);
                        syncGuardFlagsToRemotePrefs();
                        updateBlockTorButton();
                        blockTorButton.setEnabled(false);
                        new Thread(() -> {
                            boolean ok = TorBlocker.enforceBlockViaRoot(getPackageName());
                            runOnUiThread(() -> {
                                blockTorButton.setEnabled(true);
                                updateBlockTorButton();
                                Toast.makeText(
                                        this,
                                        ok
                                                ? "Tor / Orbot blocking activated"
                                                : "Tor / Orbot block saved (grant root for full enforcement)",
                                        Toast.LENGTH_LONG
                                ).show();
                            });
                        }).start();
                    })
                    .show();
        } else {
            new AlertDialog.Builder(this)
                    .setTitle("Unblock Tor / Orbot?")
                    .setMessage("Re-enable Tor / Orbot apps and restore their default VPN permissions?")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Unblock", (dialog, which) -> {
                        ScreenWatchStore.setTorBlocked(this, false);
                        syncGuardFlagsToRemotePrefs();
                        updateBlockTorButton();
                        blockTorButton.setEnabled(false);
                        boolean keepVpnBlocked = ScreenWatchStore.isVpnBlocked(this);
                        new Thread(() -> {
                            boolean ok = TorBlocker.unblockViaRoot(keepVpnBlocked);
                            runOnUiThread(() -> {
                                blockTorButton.setEnabled(true);
                                updateBlockTorButton();
                                Toast.makeText(
                                        this,
                                        ok ? "Tor / Orbot unblocked" : "Tor / Orbot block disabled",
                                        Toast.LENGTH_SHORT
                                ).show();
                            });
                        }).start();
                    })
                    .show();
        }
    }

    private void loadWords() {

        if (remotePrefs == null) {
            return;
        }

        wordMap.clear();

        String jsonString =
                remotePrefs.getString(
                        WORD_MAP_KEY,
                        "{}"
                );

        try {

            JSONObject jsonObject =
                    new JSONObject(jsonString);

            Iterator<String> keys =
                    jsonObject.keys();

            while (keys.hasNext()) {

                String badWord = keys.next();

                String replacement =
                        jsonObject.getString(badWord);

                wordMap.put(
                        badWord,
                        replacement
                );
            }

        } catch (JSONException e) {

            e.printStackTrace();
        }

        refreshList();
    }

    private void showWordDialog(
            String badWord,
            String existingReplacement
    ) {

        if (remotePrefs == null) {

            Toast.makeText(
                    this,
                    "Waiting for LSPosed service...",
                    Toast.LENGTH_SHORT
            ).show();

            return;
        }

        android.view.View view =
                getLayoutInflater().inflate(
                        R.layout.dialog_add_word,
                        null
                );

        EditText wordInput =
                view.findViewById(R.id.wordInput);

        EditText replacementInput =
                view.findViewById(R.id.replacementInput);

        if (badWord != null) {

            wordInput.setText(badWord);

            replacementInput.setText(
                    existingReplacement
            );
        }

        AlertDialog dialog =
                new AlertDialog.Builder(this)
                        .setTitle(
                                badWord == null
                                        ? "Add Word"
                                        : "Edit Word"
                        )
                        .setView(view)
                        .setNegativeButton(
                                "Cancel",
                                null
                        )
                        .setPositiveButton(
                                badWord == null
                                        ? "Add"
                                        : "Save",
                                null
                        )
                        .create();

        dialog.setOnShowListener(
                d -> {

                    dialog.getButton(
                            AlertDialog.BUTTON_POSITIVE
                    ).setOnClickListener(v -> {

                        String newBadWord =
                                wordInput
                                        .getText()
                                        .toString()
                                        .trim();

                        String replacement =
                                replacementInput
                                        .getText()
                                        .toString();

                        if (newBadWord.isEmpty()) {

                            wordInput.setError(
                                    "Enter a word"
                            );

                            return;
                        }

                        if (replacement.isEmpty()) {

                            replacementInput.setError(
                                    "Enter a replacement"
                            );

                            return;
                        }

                        if (badWord != null
                                && !badWord.equals(newBadWord)) {

                            wordMap.remove(badWord);
                        }

                        wordMap.put(
                                newBadWord,
                                replacement
                        );

                        saveWords();

                        dialog.dismiss();
                    });
                }
        );

        dialog.show();
    }

    private void showBulkAddWordsDialog() {
        if (remotePrefs == null) {
            Toast.makeText(
                    this,
                    "Waiting for LSPosed service...",
                    Toast.LENGTH_SHORT
            ).show();
            return;
        }

        View view = getLayoutInflater().inflate(R.layout.dialog_bulk_add_words, null);
        EditText wordsInput = view.findViewById(R.id.bulkWordsInput);
        EditText replacementInput = view.findViewById(R.id.bulkReplacementInput);

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Add Word List")
                .setView(view)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Add All", null)
                .create();

        dialog.setOnShowListener(d ->
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                    String raw = wordsInput.getText() != null
                            ? wordsInput.getText().toString()
                            : "";
                    String[] parts = raw.split("[,\\r\\n]+");
                    ArrayList<String> validWords = new ArrayList<>();
                    for (String part : parts) {
                        String trimmed = part.trim();
                        if (!trimmed.isEmpty()) {
                            boolean seen = false;
                            for (String existing : validWords) {
                                if (existing.equalsIgnoreCase(trimmed)) {
                                    seen = true;
                                    break;
                                }
                            }
                            if (!seen) {
                                validWords.add(trimmed);
                            }
                        }
                    }

                    if (validWords.isEmpty()) {
                        wordsInput.setError("Enter at least one word or phrase");
                        return;
                    }

                    String replacement = replacementInput.getText() != null
                            ? replacementInput.getText().toString()
                            : "";
                    if (replacement.isEmpty()) {
                        replacementInput.setError("Enter a replacement");
                        return;
                    }

                    for (String word : validWords) {
                        Iterator<String> it = wordMap.keySet().iterator();
                        while (it.hasNext()) {
                            if (it.next().equalsIgnoreCase(word)) {
                                it.remove();
                            }
                        }
                        wordMap.put(word, replacement);
                    }

                    saveWords();
                    Toast.makeText(
                            this,
                            "Added " + validWords.size() + " word(s)",
                            Toast.LENGTH_SHORT
                    ).show();
                    dialog.dismiss();
                })
        );

        dialog.show();
    }

    private void deleteWord(String badWord) {

        if (remotePrefs == null) {
            return;
        }

        new AlertDialog.Builder(this)
                .setTitle("Delete word?")
                .setMessage(
                        "\"" + badWord +
                                "\" will be removed."
                )
                .setNegativeButton(
                        "Cancel",
                        null
                )
                .setPositiveButton(
                        "Delete",
                        (dialog, which) -> {

                            wordMap.remove(
                                    badWord
                            );

                            saveWords();
                        }
                )
                .show();
    }

    private void saveWords() {

        if (remotePrefs == null) {

            Toast.makeText(
                    this,
                    "LSPosed service unavailable",
                    Toast.LENGTH_SHORT
            ).show();

            return;
        }

        try {

            JSONObject jsonObject =
                    new JSONObject();

            for (Map.Entry<String, String> entry :
                    wordMap.entrySet()) {

                jsonObject.put(
                        entry.getKey(),
                        entry.getValue()
                );
            }

            remotePrefs.edit()
                    .putString(
                            WORD_MAP_KEY,
                            jsonObject.toString()
                    )
                    .apply();

            refreshList();

            Toast.makeText(
                    this,
                    "Saved",
                    Toast.LENGTH_SHORT
            ).show();

        } catch (JSONException e) {

            e.printStackTrace();

            Toast.makeText(
                    this,
                    "Failed to save",
                    Toast.LENGTH_SHORT
            ).show();
        }
    }

    private void refreshList() {

        if (adapter == null) {
            return;
        }

        ArrayList<String> badWords =
                new ArrayList<>(wordMap.keySet());

        badWords.sort(String.CASE_INSENSITIVE_ORDER);

        adapter.updateData(
                badWords,
                wordMap
        );
    }

    private void setupTabsAndScreenWatch() {
        tabTypedButton = findViewById(R.id.tabTypedButton);
        tabScreenButton = findViewById(R.id.tabScreenButton);
        tabTypedIndicator = findViewById(R.id.tabTypedIndicator);
        tabScreenIndicator = findViewById(R.id.tabScreenIndicator);
        typedTabContainer = findViewById(R.id.typedTabContainer);
        screenTabContainer = findViewById(R.id.screenTabContainer);

        screenServiceStatusText = findViewById(R.id.screenServiceStatusText);
        Button enableAccessibilityRootButton = findViewById(R.id.enableAccessibilityRootButton);
        enableAccessibilityButton = findViewById(R.id.enableAccessibilityButton);
        SwitchCompat screenMonitorToggle = findViewById(R.id.screenMonitorToggle);
        Button addScreenWordButton = findViewById(R.id.addScreenWordButton);
        Button addScreenWordListButton = findViewById(R.id.addScreenWordListButton);
        RecyclerView screenWordsRecyclerView = findViewById(R.id.screenWordsRecyclerView);

        tabTypedButton.setOnClickListener(v -> showTab(true));
        tabScreenButton.setOnClickListener(v -> showTab(false));

        screenWordsRecyclerView.setLayoutManager(new LinearLayoutManager(this));
        screenWatchAdapter = new ScreenWatchAdapter(new ScreenWatchAdapter.OnRuleActionListener() {
            @Override
            public void onEdit(ScreenWatchRule rule) {
                showScreenWordDialog(rule);
            }

            @Override
            public void onDelete(ScreenWatchRule rule) {
                deleteScreenWord(rule);
            }
        });
        screenWordsRecyclerView.setAdapter(screenWatchAdapter);

        screenMonitorToggle.setChecked(ScreenWatchStore.isEnabled(this));
        screenMonitorToggle.setOnCheckedChangeListener((buttonView, isChecked) -> {
            ScreenWatchStore.setEnabled(this, isChecked);
            updateScreenServiceStatus();
        });

        enableAccessibilityRootButton.setOnClickListener(v -> {
            enableAccessibilityRootButton.setEnabled(false);
            Toast.makeText(this, "Requesting root (KernelSU/su)...", Toast.LENGTH_SHORT).show();
            new Thread(() -> {
                boolean ok = ScreenWatchStore.enableAccessibilityViaRoot(getApplicationContext());
                runOnUiThread(() -> {
                    enableAccessibilityRootButton.setEnabled(true);
                    updateScreenServiceStatus();
                    Toast.makeText(
                            this,
                            ok
                                    ? "Accessibility Service enabled via root"
                                    : "Root enable failed — grant root to Text Replacer in KernelSU/Magisk",
                            Toast.LENGTH_LONG
                    ).show();
                });
            }).start();
        });

        enableAccessibilityButton.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
            } catch (Exception e) {
                Toast.makeText(
                        this,
                        "Could not open Accessibility Settings",
                        Toast.LENGTH_SHORT
                ).show();
            }
        });

        addScreenWordButton.setOnClickListener(v -> showScreenWordDialog(null));
        addScreenWordListButton.setOnClickListener(v -> showBulkAddScreenWordsDialog());

        loadScreenWords();
        updateScreenServiceStatus();
        showTab(true);
    }

    private void showTab(boolean typedSelected) {
        if (typedTabContainer == null || screenTabContainer == null) {
            return;
        }
        typedTabContainer.setVisibility(typedSelected ? View.VISIBLE : View.GONE);
        screenTabContainer.setVisibility(typedSelected ? View.GONE : View.VISIBLE);

        tabTypedButton.setAlpha(typedSelected ? 1.0f : 0.6f);
        tabTypedButton.setTypeface(null, typedSelected ? Typeface.BOLD : Typeface.NORMAL);
        tabTypedIndicator.setBackgroundColor(typedSelected ? Color.parseColor("#2196F3") : Color.TRANSPARENT);

        tabScreenButton.setAlpha(typedSelected ? 0.6f : 1.0f);
        tabScreenButton.setTypeface(null, typedSelected ? Typeface.NORMAL : Typeface.BOLD);
        tabScreenIndicator.setBackgroundColor(typedSelected ? Color.TRANSPARENT : Color.parseColor("#2196F3"));

        if (!typedSelected) {
            updateScreenServiceStatus();
        }
    }

    private void updateScreenServiceStatus() {
        if (screenServiceStatusText == null) {
            return;
        }
        boolean enabledInSettings = ScreenWatchStore.isAccessibilityServiceEnabled(this);
        boolean running = ScreenTextMonitorService.isServiceRunning();
        boolean monitoringOn = ScreenWatchStore.isEnabled(this);

        if (enabledInSettings && running) {
            screenServiceStatusText.setText(
                    monitoringOn
                            ? "Accessibility Service: Active"
                            : "Accessibility Service: Enabled (Monitoring Paused)"
            );
            enableAccessibilityButton.setText("Accessibility Settings");
        } else if (enabledInSettings) {
            screenServiceStatusText.setText("Accessibility Service: Enabled (Starting...)");
            enableAccessibilityButton.setText("Accessibility Settings");
        } else {
            screenServiceStatusText.setText("Accessibility Service: Not Enabled");
            enableAccessibilityButton.setText("Enable Accessibility Service");
        }
    }

    private void loadScreenWords() {
        screenRules.clear();
        screenRules.addAll(ScreenWatchStore.loadRules(this));
        refreshScreenList();
    }

    private void saveScreenWords() {
        ScreenWatchStore.sortRules(screenRules);
        boolean saved = ScreenWatchStore.saveRules(this, screenRules);
        refreshScreenList();
        Toast.makeText(
                this,
                saved ? "Screen watch rule saved" : "Failed to save rule",
                Toast.LENGTH_SHORT
        ).show();
    }

    private void refreshScreenList() {
        if (screenWatchAdapter != null) {
            screenWatchAdapter.updateData(screenRules);
        }
    }

    private Map<ScreenWatchAction, CheckBox> buildActionCheckboxes(
            LinearLayout container,
            TextView errorText,
            ScreenWatchRule existingRule
    ) {
        container.removeAllViews();
        Map<ScreenWatchAction, CheckBox> checkboxes = new LinkedHashMap<>();
        for (ScreenWatchAction action : ScreenWatchAction.values()) {
            CheckBox checkBox = new CheckBox(this);
            checkBox.setText(action.getDisplayLabel());
            boolean checked = existingRule != null
                    ? existingRule.hasAction(action)
                    : action == ScreenWatchAction.DEFAULT;
            checkBox.setChecked(checked);
            checkBox.setOnCheckedChangeListener((buttonView, isChecked) -> {
                if (isChecked && errorText != null) {
                    errorText.setVisibility(View.GONE);
                }
            });
            container.addView(checkBox);
            checkboxes.put(action, checkBox);
        }
        return checkboxes;
    }

    private List<ScreenWatchAction> collectSelectedActions(Map<ScreenWatchAction, CheckBox> checkboxes) {
        ArrayList<ScreenWatchAction> selected = new ArrayList<>();
        for (Map.Entry<ScreenWatchAction, CheckBox> entry : checkboxes.entrySet()) {
            if (entry.getValue().isChecked()) {
                selected.add(entry.getKey());
            }
        }
        return selected;
    }

    private void showScreenWordDialog(ScreenWatchRule existingRule) {
        View view = getLayoutInflater().inflate(R.layout.dialog_add_screen_word, null);
        EditText wordInput = view.findViewById(R.id.screenWordInput);
        LinearLayout actionsContainer = view.findViewById(R.id.screenActionsContainer);
        TextView actionsError = view.findViewById(R.id.screenActionsError);

        if (existingRule != null) {
            wordInput.setText(existingRule.word);
        }

        Map<ScreenWatchAction, CheckBox> checkboxes =
                buildActionCheckboxes(actionsContainer, actionsError, existingRule);

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(existingRule == null ? "Add Screen Word" : "Edit Screen Word")
                .setView(view)
                .setNegativeButton("Cancel", null)
                .setPositiveButton(existingRule == null ? "Add" : "Save", null)
                .create();

        dialog.setOnShowListener(d ->
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                    String newWord = wordInput.getText() != null
                            ? wordInput.getText().toString().trim()
                            : "";
                    if (newWord.isEmpty()) {
                        wordInput.setError("Enter a word or phrase");
                        return;
                    }

                    List<ScreenWatchAction> selectedActions = collectSelectedActions(checkboxes);
                    if (selectedActions.isEmpty()) {
                        actionsError.setVisibility(View.VISIBLE);
                        return;
                    }
                    actionsError.setVisibility(View.GONE);

                    for (int i = screenRules.size() - 1; i >= 0; i--) {
                        ScreenWatchRule r = screenRules.get(i);
                        boolean matchesEdited = existingRule != null
                                && r.word.equalsIgnoreCase(existingRule.word);
                        boolean matchesDuplicate = r.word.equalsIgnoreCase(newWord);
                        if (matchesEdited || matchesDuplicate) {
                            screenRules.remove(i);
                        }
                    }

                    screenRules.add(new ScreenWatchRule(newWord, selectedActions));
                    saveScreenWords();
                    dialog.dismiss();
                })
        );

        dialog.show();
    }

    private void showBulkAddScreenWordsDialog() {
        View view = getLayoutInflater().inflate(R.layout.dialog_bulk_add_screen_words, null);
        EditText wordsInput = view.findViewById(R.id.bulkScreenWordsInput);
        LinearLayout actionsContainer = view.findViewById(R.id.bulkScreenActionsContainer);
        TextView actionsError = view.findViewById(R.id.bulkScreenActionsError);

        Map<ScreenWatchAction, CheckBox> checkboxes =
                buildActionCheckboxes(actionsContainer, actionsError, null);

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Add Screen Word List")
                .setView(view)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Add All", null)
                .create();

        dialog.setOnShowListener(d ->
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                    String raw = wordsInput.getText() != null
                            ? wordsInput.getText().toString()
                            : "";
                    String[] parts = raw.split("[,\\r\\n]+");
                    ArrayList<String> validWords = new ArrayList<>();
                    for (String part : parts) {
                        String trimmed = part.trim();
                        if (!trimmed.isEmpty()) {
                            boolean seen = false;
                            for (String existing : validWords) {
                                if (existing.equalsIgnoreCase(trimmed)) {
                                    seen = true;
                                    break;
                                }
                            }
                            if (!seen) {
                                validWords.add(trimmed);
                            }
                        }
                    }

                    if (validWords.isEmpty()) {
                        wordsInput.setError("Enter at least one word or phrase");
                        return;
                    }

                    List<ScreenWatchAction> selectedActions = collectSelectedActions(checkboxes);
                    if (selectedActions.isEmpty()) {
                        actionsError.setVisibility(View.VISIBLE);
                        return;
                    }
                    actionsError.setVisibility(View.GONE);

                    for (String word : validWords) {
                        screenRules.removeIf(r -> r.word.equalsIgnoreCase(word));
                        screenRules.add(new ScreenWatchRule(word, selectedActions));
                    }

                    ScreenWatchStore.sortRules(screenRules);
                    boolean saved = ScreenWatchStore.saveRules(this, screenRules);
                    refreshScreenList();
                    Toast.makeText(
                            this,
                            saved
                                    ? "Added " + validWords.size() + " word(s)"
                                    : "Failed to save word list",
                            Toast.LENGTH_SHORT
                    ).show();
                    dialog.dismiss();
                })
        );

        dialog.show();
    }

    private void deleteScreenWord(ScreenWatchRule rule) {
        new AlertDialog.Builder(this)
                .setTitle("Delete screen word?")
                .setMessage("\"" + rule.word + "\" will be removed from Screen Watch.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Delete", (dialog, which) -> {
                    screenRules.removeIf(r -> r.word.equalsIgnoreCase(rule.word));
                    saveScreenWords();
                })
                .show();
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateScreenServiceStatus();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
    }
}
