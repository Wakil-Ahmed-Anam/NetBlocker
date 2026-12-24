package com.example;

import android.content.Context;
import android.util.Log;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Manages firewall rules persistence (JSON), import/export, and iptables command execution.
 */
public class FirewallRuleManager {
    private static final String TAG = "FirewallRuleManager";
    private static final String RULES_FILE_NAME = "firewall_rules_v1.json";
    
    // Shared Mobile Interface Prefixes
    private static final String[] MOBILE_INTERFACES = {
        "rmnet+", "ccmni+", "pdp+", "ppp+", "lte+", "wwan+", "gprs+", "wimax+", "usb+"
    };
    // Shared WiFi Interface Prefixes
    private static final String[] WIFI_INTERFACES = {
        "wlan+", "eth+", "ath+"
    };

    private final Context context;
    private final File rulesFile;

    public FirewallRuleManager(Context context) {
        this.context = context.getApplicationContext();
        this.rulesFile = new File(this.context.getFilesDir(), RULES_FILE_NAME);
    }

    /**
     * Loads saved AppRules configuration maps from internal storage package-by-package.
     */
    public Map<String, AppRule> getSavedRules() {
        Map<String, AppRule> rulesMap = new HashMap<>();
        if (!rulesFile.exists()) {
            Log.d(TAG, "No rules file found. Loading empty defaults.");
            return rulesMap;
        }

        try (FileInputStream fis = new FileInputStream(rulesFile);
             InputStreamReader isr = new InputStreamReader(fis);
             BufferedReader reader = new BufferedReader(isr)) {

            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) {
                sb.append(line);
            }

            JSONArray arr = new JSONArray(sb.toString());
            for (int i = 0; i < arr.length(); i++) {
                JSONObject obj = arr.getJSONObject(i);
                AppRule rule = AppRule.fromJsonObject(obj);
                rulesMap.put(rule.getPackageName(), rule);
            }
            Log.d(TAG, "Loaded " + rulesMap.size() + " rules successfully from storage.");

        } catch (Exception e) {
            Log.e(TAG, "Failed to load saved rules: " + e.getMessage(), e);
        }
        return rulesMap;
    }

    /**
     * Saves active AppRules configuration list to internal storage.
     */
    public synchronized boolean saveRules(List<AppRule> activeRules) {
        try {
            JSONArray arr = new JSONArray();
            for (AppRule rule : activeRules) {
                // To keep storage lightweight, we only save rules that are customized (either wifi or mobile blocked)
                if (rule.isBlockWifi() || rule.isBlockMobile()) {
                    arr.put(rule.toJsonObject());
                }
            }

            try (FileOutputStream fos = new FileOutputStream(rulesFile);
                 OutputStreamWriter osw = new OutputStreamWriter(fos)) {
                osw.write(arr.toString(2));
                osw.flush();
            }
            Log.d(TAG, "Successfully serialized " + arr.length() + " active rules to storage.");
            return true;
        } catch (Exception e) {
            Log.e(TAG, "Failed to serialize active rules: " + e.getMessage(), e);
            return false;
        }
    }

    /**
     * Converts a list of AppRules into a portable JSON string representation.
     */
    public String exportRulesToJson(List<AppRule> activeRules) {
        try {
            JSONArray arr = new JSONArray();
            for (AppRule rule : activeRules) {
                if (rule.isBlockWifi() || rule.isBlockMobile()) {
                    arr.put(rule.toJsonObject());
                }
            }
            return arr.toString(4);
        } catch (Exception e) {
            Log.e(TAG, "Error compiling export payload", e);
            return "";
        }
    }

    /**
     * Integrates an imported JSON string into active configuration memory map.
     */
    public Map<String, AppRule> parseImportedRules(String jsonStr) {
        Map<String, AppRule> importedMap = new HashMap<>();
        try {
            JSONArray arr = new JSONArray(jsonStr);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject obj = arr.getJSONObject(i);
                AppRule rule = AppRule.fromJsonObject(obj);
                importedMap.put(rule.getPackageName(), rule);
            }
        } catch (JSONException e) {
            Log.e(TAG, "Invalid import JSON structure: " + e.getMessage());
        }
        return importedMap;
    }

    /**
     * Main engine method to construct and apply iptables rules for all configurations.
     * Uses the local RootCommandHelper to execute safe commands sequentially context-aware.
     *
     * @param appRules The list of all apps and their block states.
     * @param blockAllByDefault Whitelist mode toggle, blocks all internet by default except those explicitly cleared.
     */
    public synchronized boolean applyRules(List<AppRule> appRules, boolean blockAllByDefault, int myAppUid) {
        List<String> commands = new ArrayList<>();

        // 1. Initial cleanup: Flush previous chains and create pristine reference points
        commands.add("iptables -D OUTPUT -j ROOT_FIREWALL");
        commands.add("iptables -F ROOT_FIREWALL");
        commands.add("iptables -X ROOT_FIREWALL");

        // Set up IPv6 mirroring as well for modern networks
        commands.add("ip6tables -D OUTPUT -j ROOT_FIREWALL");
        commands.add("ip6tables -F ROOT_FIREWALL");
        commands.add("ip6tables -X ROOT_FIREWALL");

        // 2. Initialize fresh root chains
        commands.add("iptables -N ROOT_FIREWALL");
        commands.add("iptables -I OUTPUT 1 -j ROOT_FIREWALL");

        commands.add("ip6tables -N ROOT_FIREWALL");
        commands.add("ip6tables -I OUTPUT 1 -j ROOT_FIREWALL");

        // 3. Always allow loopback (lo) interface so local IPC works perfectly
        commands.add("iptables -A ROOT_FIREWALL -o lo -j RETURN");
        commands.add("ip6tables -A ROOT_FIREWALL -o lo -j RETURN");

        // 4. Always permit our own app's UID so we don't accidentally block outbound command updates!
        if (myAppUid > 0) {
            commands.add("iptables -A ROOT_FIREWALL -m owner --uid-owner " + myAppUid + " -j RETURN");
            commands.add("ip6tables -A ROOT_FIREWALL -m owner --uid-owner " + myAppUid + " -j RETURN");
        }

        // 5. Generate blocking commands based on ruleset and mode
        if (blockAllByDefault) {
            Log.d(TAG, "Applying rules in Blacklist Default mode (Block-All Whitelist Mode)");
            
            // Allow essential system/essential packages from list, otherwise drop
            // Whitelist Mode: For every app that is UNCHECKED (blockWifi == false / blockMobile == false), allow it explicitly.
            for (AppRule rule : appRules) {
                int uid = rule.getUid();
                if (uid <= 0) continue;

                // If Wifi is ALLOWED (not blocked), we allow it explicitly
                if (!rule.isBlockWifi()) {
                    for (String wifiInf : WIFI_INTERFACES) {
                        commands.add("iptables -A ROOT_FIREWALL -o " + wifiInf + " -m owner --uid-owner " + uid + " -j RETURN");
                        commands.add("ip6tables -A ROOT_FIREWALL -o " + wifiInf + " -m owner --uid-owner " + uid + " -j RETURN");
                    }
                }

                // If Mobile is ALLOWED (not blocked), we allow it explicitly
                if (!rule.isBlockMobile()) {
                    for (String mobInf : MOBILE_INTERFACES) {
                        commands.add("iptables -A ROOT_FIREWALL -o " + mobInf + " -m owner --uid-owner " + uid + " -j RETURN");
                        commands.add("ip6tables -A ROOT_FIREWALL -o " + mobInf + " -m owner --uid-owner " + uid + " -j RETURN");
                    }
                }
            }

            // Reject/Drop everything else on these interfaces
            for (String wifiInf : WIFI_INTERFACES) {
                commands.add("iptables -A ROOT_FIREWALL -o " + wifiInf + " -j DROP");
                commands.add("ip6tables -A ROOT_FIREWALL -o " + wifiInf + " -j DROP");
            }
            for (String mobInf : MOBILE_INTERFACES) {
                commands.add("iptables -A ROOT_FIREWALL -o " + mobInf + " -j DROP");
                commands.add("ip6tables -A ROOT_FIREWALL -o " + mobInf + " -j DROP");
            }

        } else {
            Log.d(TAG, "Applying rules in standard blocking mode (Selective-Block Blacklist Mode)");

            // Blacklist Mode: For every customized rule, block it explicitly
            for (AppRule rule : appRules) {
                int uid = rule.getUid();
                if (uid <= 0) continue;

                if (rule.isBlockWifi()) {
                    for (String wifiInf : WIFI_INTERFACES) {
                        commands.add("iptables -A ROOT_FIREWALL -o " + wifiInf + " -m owner --uid-owner " + uid + " -j REJECT");
                        commands.add("ip6tables -A ROOT_FIREWALL -o " + wifiInf + " -m owner --uid-owner " + uid + " -j REJECT");
                    }
                }

                if (rule.isBlockMobile()) {
                    for (String mobInf : MOBILE_INTERFACES) {
                        commands.add("iptables -A ROOT_FIREWALL -o " + mobInf + " -m owner --uid-owner " + uid + " -j REJECT");
                        commands.add("ip6tables -A ROOT_FIREWALL -o " + mobInf + " -m owner --uid-owner " + uid + " -j REJECT");
                    }
                }
            }
        }

        // 6. Execute all commands
        List<String> results = RootCommandHelper.executeAsRoot(commands);
        Log.d(TAG, "Applied firewall rules dynamically with output size: " + results.size());
        return true;
    }

    /**
     * Completely disables firewall and resets root iptables state.
     */
    public synchronized boolean disableFirewall() {
        List<String> commands = new ArrayList<>();
        commands.add("iptables -D OUTPUT -j ROOT_FIREWALL");
        commands.add("iptables -F ROOT_FIREWALL");
        commands.add("iptables -X ROOT_FIREWALL");

        commands.add("ip6tables -D OUTPUT -j ROOT_FIREWALL");
        commands.add("ip6tables -F ROOT_FIREWALL");
        commands.add("ip6tables -X ROOT_FIREWALL");

        RootCommandHelper.executeAsRoot(commands);
        Log.d(TAG, "Firewall rules removed completely.");
        return true;
    }
}
