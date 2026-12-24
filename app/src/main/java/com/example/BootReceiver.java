package com.example;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Process;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Listens for device boot completions and automatically restores previous firewall rules in a background worker context.
 */
public class BootReceiver extends BroadcastReceiver {
    private static final String TAG = "FirewallBootReceiver";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) {
            return;
        }

        Log.d(TAG, "Device boot completed broadcast received. Launching rule restoration in background...");

        // Run recovery tasks safely in a worker thread to keep the broadcast receiver context responsive and prevent ANRs.
        new Thread(() -> {
            try {
                // Wait briefly for system startup to stabilize fully
                Thread.sleep(3000);

                if (!RootCommandHelper.isRootAvailable()) {
                    Log.d(TAG, "Root not available, restoring VPN Firewall on boot...");
                    FirewallRuleManager manager = new FirewallRuleManager(context);
                    Map<String, AppRule> savedRules = manager.getSavedRules();
                    ArrayList<String> blockedPackages = new ArrayList<>();
                    for (AppRule rule : savedRules.values()) {
                        if (rule.isBlockWifi() || rule.isBlockMobile()) {
                            blockedPackages.add(rule.getPackageName());
                        }
                    }
                    if (!blockedPackages.isEmpty()) {
                        Intent vpnIntent = new Intent(context, FirewallVpnService.class);
                        vpnIntent.setAction(FirewallVpnService.ACTION_START);
                        vpnIntent.putStringArrayListExtra(FirewallVpnService.EXTRA_BLOCKED_PACKAGES, blockedPackages);
                        context.startService(vpnIntent);
                        Log.d(TAG, "VPN Firewall service restored on boot with " + blockedPackages.size() + " apps.");
                    }
                    return;
                }

                FirewallRuleManager manager = new FirewallRuleManager(context);
                Map<String, AppRule> savedRules = manager.getSavedRules();
                if (savedRules.isEmpty()) {
                    Log.d(TAG, "No firewall rules to restore on boot.");
                    return;
                }

                // Retrieve currently installed applications to map accurate UIDs (as system UIDs can shift or need binding)
                PackageManager pm = context.getPackageManager();
                List<ApplicationInfo> installedApps = pm.getInstalledApplications(PackageManager.GET_META_DATA);
                List<AppRule> rulesToApply = new ArrayList<>();

                // Build mapping of active app packages with their current boot UIDs
                for (ApplicationInfo appInfo : installedApps) {
                    AppRule savedRule = savedRules.get(appInfo.packageName);
                    if (savedRule != null) {
                        AppRule applyRule = new AppRule(
                                appInfo.packageName,
                                pm.getApplicationLabel(appInfo).toString(),
                                appInfo.uid,
                                savedRule.isBlockWifi(),
                                savedRule.isBlockMobile(),
                                (appInfo.flags & ApplicationInfo.FLAG_SYSTEM) != 0
                        );
                        rulesToApply.add(applyRule);
                    }
                }

                // Apply rules
                int myAppUid = context.getApplicationInfo().uid;
                boolean success = manager.applyRules(rulesToApply, false, myAppUid);
                Log.d(TAG, "Rule restoration on startup final status success: " + success + " for " + rulesToApply.size() + " apps.");

            } catch (Exception e) {
                Log.e(TAG, "Error encountered during automatic rule restoration on startup: " + e.getMessage(), e);
            }
        }).start();
    }
}
