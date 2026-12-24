package com.example;

import android.app.Application;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.lifecycle.AndroidViewModel;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Android ViewModel implementing custom application search/filtering and asynchronous root check state management.
 */
public class FirewallViewModel extends AndroidViewModel {
    private static final String TAG = "FirewallViewModel";

    private final PackageManager packageManager;
    private final FirewallRuleManager ruleManager;

    // Master dataset loaded from system
    private final List<AppRule> masterAppRules = new ArrayList<>();

    // Reactive LiveData emitters
    private final MutableLiveData<List<AppRule>> filteredAppRules = new MutableLiveData<>();
    private final MutableLiveData<Boolean> isLoading = new MutableLiveData<>(false);
    private final MutableLiveData<Boolean> isRootGranted = new MutableLiveData<>(false);
    private final MutableLiveData<String> statusMessage = new MutableLiveData<>("");
    private final MutableLiveData<Boolean> operationFinished = new MutableLiveData<>();
    private final MutableLiveData<ArrayList<String>> vpnStartRequest = new MutableLiveData<>();

    private String currentSearchQuery = "";

    public FirewallViewModel(@NonNull Application application) {
        super(application);
        this.packageManager = application.getPackageManager();
        this.ruleManager = new FirewallRuleManager(application);
    }

    public LiveData<List<AppRule>> getFilteredAppRules() {
        return filteredAppRules;
    }

    public LiveData<Boolean> getIsLoading() {
        return isLoading;
    }

    public LiveData<Boolean> getIsRootGranted() {
        return isRootGranted;
    }

    public LiveData<String> getStatusMessage() {
        return statusMessage;
    }

    public LiveData<Boolean> getOperationFinished() {
        return operationFinished;
    }

    public LiveData<ArrayList<String>> getVpnStartRequest() {
        return vpnStartRequest;
    }

    public void clearVpnStartRequest() {
        vpnStartRequest.setValue(null);
    }

    /**
     * Authenticates background thread-safe SU permissions.
     */
    public void authenticateRootStatus() {
        isLoading.postValue(true);
        new Thread(() -> {
            boolean available = RootCommandHelper.isRootAvailable();
            isRootGranted.postValue(available);
            isLoading.postValue(false);
            if (available) {
                statusMessage.postValue("Mode: Root Firewall (Active)");
            } else {
                statusMessage.postValue("Mode: VPN Firewall (Non-Root Fallback Active)");
            }
            refreshAppList();
        }).start();
    }

    /**
     * Loads the full list of installed apps (including system and user apps) and maps saved configurations.
     */
    public synchronized void refreshAppList() {
        isLoading.postValue(true);
        new Thread(() -> {
            try {
                // Fetch previous saved configurations mapped by package name
                Map<String, AppRule> savedMap = ruleManager.getSavedRules();

                // Get all installed apps including system applications
                List<ApplicationInfo> installedApps = packageManager.getInstalledApplications(PackageManager.GET_META_DATA);
                List<AppRule> fullList = new ArrayList<>();

                for (ApplicationInfo info : installedApps) {
                    // Filter our own packages to prevent UI loop or redundant selections (optional, but keep it in list)
                    String label = packageManager.getApplicationLabel(info).toString();
                    boolean isSystem = (info.flags & ApplicationInfo.FLAG_SYSTEM) != 0;

                    // Retrieve saved rule configuration or fallback to defaults (unblocked)
                    AppRule saved = savedMap.get(info.packageName);
                    boolean blockWifi = saved != null && saved.isBlockWifi();
                    boolean blockMobile = saved != null && saved.isBlockMobile();

                    AppRule appRule = new AppRule(
                            info.packageName,
                            label,
                            info.uid,
                            blockWifi,
                            blockMobile,
                            isSystem
                    );
                    fullList.add(appRule);
                }

                // Sort alphabetical ascending
                Collections.sort(fullList, (a, b) -> a.getAppName().compareToIgnoreCase(b.getAppName()));

                synchronized (masterAppRules) {
                    masterAppRules.clear();
                    masterAppRules.addAll(fullList);
                }

                applySearchFilter();

            } catch (Exception e) {
                Log.e(TAG, "Failed to load installed apps and rule map", e);
                statusMessage.postValue("Failed to parse app metadata.");
            } finally {
                isLoading.postValue(false);
            }
        }).start();
    }

    /**
     * Performs a substring search across app titles and package names.
     */
    public void searchApps(String query) {
        this.currentSearchQuery = query;
        applySearchFilter();
    }

    private synchronized void applySearchFilter() {
        List<AppRule> result = new ArrayList<>();
        synchronized (masterAppRules) {
            if (currentSearchQuery == null || currentSearchQuery.trim().isEmpty()) {
                result.addAll(masterAppRules);
            } else {
                String filter = currentSearchQuery.toLowerCase().trim();
                for (AppRule app : masterAppRules) {
                    if (app.getAppName().toLowerCase().contains(filter) ||
                        app.getPackageName().toLowerCase().contains(filter)) {
                        result.add(app);
                    }
                }
            }
        }
        filteredAppRules.postValue(result);
    }

    /**
     * Sweeps wifi/mobile block configurations to TRUE for all apps currently filtered.
     */
    public void blockAllCurrentlyShown() {
        List<AppRule> currentList = filteredAppRules.getValue();
        if (currentList != null) {
            for (AppRule app : currentList) {
                app.setBlockWifi(true);
                app.setBlockMobile(true);
            }
            filteredAppRules.postValue(new ArrayList<>(currentList));
        }
    }

    /**
     * Sweeps wifi/mobile block configurations to FALSE for all apps currently filtered.
     */
    public void allowAllCurrentlyShown() {
        List<AppRule> currentList = filteredAppRules.getValue();
        if (currentList != null) {
            for (AppRule app : currentList) {
                app.setBlockWifi(false);
                app.setBlockMobile(false);
            }
            filteredAppRules.postValue(new ArrayList<>(currentList));
        }
    }

    /**
     * Commits active rules both to persistent JSON disk storage and live firewall (Root iptables or Non-Root VPN).
     */
    public void applyRules(boolean blockAllByDefault) {
        isLoading.postValue(true);
        new Thread(() -> {
            try {
                List<AppRule> listToSave;
                synchronized (masterAppRules) {
                    listToSave = new ArrayList<>(masterAppRules);
                }

                // 1. Persist rules to filesDir (survives app exit & restarts)
                boolean saved = ruleManager.saveRules(listToSave);
                if (!saved) {
                    statusMessage.postValue("Warning: Failed to save rules file locally.");
                }

                Boolean hasRoot = isRootGranted.getValue();
                if (hasRoot != null && hasRoot) {
                    // Engine A: Root Mode (iptables)
                    int myUid = getApplication().getApplicationInfo().uid;
                    boolean applied = ruleManager.applyRules(listToSave, blockAllByDefault, myUid);
                    if (applied) {
                        statusMessage.postValue("Mode: Root Firewall (Rules Applied)");
                        operationFinished.postValue(true);
                    } else {
                        statusMessage.postValue("Error: Failed to write system iptables rules.");
                        operationFinished.postValue(false);
                    }
                } else {
                    // Engine B: Non-Root Mode (VpnService)
                    ArrayList<String> blockedPackages = new ArrayList<>();
                    String myPkg = getApplication().getPackageName();

                    if (blockAllByDefault) {
                        for (AppRule rule : listToSave) {
                            if (!rule.getPackageName().equals(myPkg)) {
                                blockedPackages.add(rule.getPackageName());
                            }
                        }
                    } else {
                        for (AppRule rule : listToSave) {
                            if (rule.isBlockWifi() || rule.isBlockMobile()) {
                                blockedPackages.add(rule.getPackageName());
                            }
                        }
                    }

                    if (blockedPackages.isEmpty()) {
                        statusMessage.postValue("Mode: VPN Firewall (No apps selected to block)");
                        // Stop VPN if running
                        Intent intent = new Intent(getApplication(), FirewallVpnService.class);
                        intent.setAction(FirewallVpnService.ACTION_STOP);
                        getApplication().startService(intent);
                        operationFinished.postValue(true);
                    } else {
                        statusMessage.postValue("Mode: VPN Firewall (Enforcing blocks...)");
                        vpnStartRequest.postValue(blockedPackages);
                    }
                }

            } catch (Exception e) {
                Log.e(TAG, "Error applying ruleset", e);
                statusMessage.postValue("Error: " + e.getMessage());
                operationFinished.postValue(false);
            } finally {
                isLoading.postValue(false);
            }
        }).start();
    }

    /**
     * Extracts active customized configurations into a portable JSON payload string.
     */
    public String getExportPackage() {
        List<AppRule> listToExport;
        synchronized (masterAppRules) {
            listToExport = new ArrayList<>(masterAppRules);
        }
        return ruleManager.exportRulesToJson(listToExport);
    }

    /**
     * Merges a portable JSON rule configuration backup.
     */
    public void importRuleset(String jsonStr) {
        isLoading.postValue(true);
        new Thread(() -> {
            try {
                Map<String, AppRule> importedRules = ruleManager.parseImportedRules(jsonStr);
                if (importedRules.isEmpty()) {
                    statusMessage.postValue("Import Error: Package contains no valid rule models.");
                    isLoading.postValue(false);
                    return;
                }

                synchronized (masterAppRules) {
                    for (AppRule localApp : masterAppRules) {
                        AppRule imported = importedRules.get(localApp.getPackageName());
                        if (imported != null) {
                            localApp.setBlockWifi(imported.isBlockWifi());
                            localApp.setBlockMobile(imported.isBlockMobile());
                        } else {
                            localApp.setBlockWifi(false);
                            localApp.setBlockMobile(false);
                        }
                    }
                }

                applySearchFilter();
                statusMessage.postValue("Rules imported successfully! Tap apply to activate.");
            } catch (Exception e) {
                Log.e(TAG, "Import backup parsing crashed", e);
                statusMessage.postValue("Import failed: JSON Parsing Crash.");
            } finally {
                isLoading.postValue(false);
            }
        }).start();
    }

    /**
     * Completely flushes and stops active rules (flushes iptables or stops VpnService).
     */
    public void stopFirewallRules() {
        isLoading.postValue(true);
        new Thread(() -> {
            try {
                Boolean hasRoot = isRootGranted.getValue();
                if (hasRoot != null && hasRoot) {
                    boolean done = ruleManager.disableFirewall();
                    if (done) {
                        statusMessage.postValue("Mode: Root Firewall (Unblocked / Rules Cleared)");
                        operationFinished.postValue(true);
                    } else {
                        statusMessage.postValue("Failed to flush iptables chain.");
                        operationFinished.postValue(false);
                    }
                } else {
                    Intent intent = new Intent(getApplication(), FirewallVpnService.class);
                    intent.setAction(FirewallVpnService.ACTION_STOP);
                    getApplication().startService(intent);
                    statusMessage.postValue("Mode: VPN Firewall (Unblocked / VPN Stopped)");
                    operationFinished.postValue(true);
                }
            } catch (Exception e) {
                Log.e(TAG, "Error stopping rules", e);
                statusMessage.postValue("Error stopping rules: " + e.getMessage());
                operationFinished.postValue(false);
            } finally {
                isLoading.postValue(false);
            }
        }).start();
    }
}
