package com.example;

import org.json.JSONException;
import org.json.JSONObject;

/**
 * Model representing an installed application, its system status, and its current firewall rules.
 */
public class AppRule {
    private String packageName;
    private String appName;
    private int uid;
    private boolean blockWifi;
    private boolean blockMobile;
    private boolean isSystemApp;

    // Default Constructor
    public AppRule() {
    }

    // Complete Constructor
    public AppRule(String packageName, String appName, int uid, boolean blockWifi, boolean blockMobile, boolean isSystemApp) {
        this.packageName = packageName;
        this.appName = appName;
        this.uid = uid;
        this.blockWifi = blockWifi;
        this.blockMobile = blockMobile;
        this.isSystemApp = isSystemApp;
    }

    public String getPackageName() {
        return packageName;
    }

    public void setPackageName(String packageName) {
        this.packageName = packageName;
    }

    public String getAppName() {
        return appName;
    }

    public void setAppName(String appName) {
        this.appName = appName;
    }

    public int getUid() {
        return uid;
    }

    public void setUid(int uid) {
        this.uid = uid;
    }

    public boolean isBlockWifi() {
        return blockWifi;
    }

    public void setBlockWifi(boolean blockWifi) {
        this.blockWifi = blockWifi;
    }

    public boolean isBlockMobile() {
        return blockMobile;
    }

    public void setBlockMobile(boolean blockMobile) {
        this.blockMobile = blockMobile;
    }

    public boolean isSystemApp() {
        return isSystemApp;
    }

    public void setSystemApp(boolean systemApp) {
        isSystemApp = systemApp;
    }

    /**
     * Converts the current AppRule to a clean JSONObject format for local backup.
     */
    public JSONObject toJsonObject() throws JSONException {
        JSONObject obj = new JSONObject();
        obj.put("packageName", packageName);
        obj.put("uid", uid);
        obj.put("blockWifi", blockWifi);
        obj.put("blockMobile", blockMobile);
        return obj;
    }

    /**
     * Reconstitutes an AppRule from a stored JSONObject entry.
     */
    public static AppRule fromJsonObject(JSONObject obj) throws JSONException {
        AppRule rule = new AppRule();
        rule.setPackageName(obj.getString("packageName"));
        rule.setUid(obj.getInt("uid"));
        rule.setBlockWifi(obj.optBoolean("blockWifi", false));
        rule.setBlockMobile(obj.optBoolean("blockMobile", false));
        return rule;
    }
}
