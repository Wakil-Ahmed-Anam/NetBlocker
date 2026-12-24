package com.example;

import android.content.Intent;
import android.net.VpnService;
import android.os.ParcelFileDescriptor;
import android.util.Log;
import java.io.IOException;
import java.util.ArrayList;

/**
 * Fallback VPN service for Non-Root Mode.
 * Routes the traffic of selected blocked applications into a blackhole TUN interface,
 * effectively preventing them from reaching the internet.
 */
public class FirewallVpnService extends VpnService {
    private static final String TAG = "FirewallVpnService";
    
    public static final String ACTION_START = "com.example.START_VPN";
    public static final String ACTION_STOP = "com.example.STOP_VPN";
    public static final String EXTRA_BLOCKED_PACKAGES = "blocked_packages";

    private static ParcelFileDescriptor vpnInterface = null;
    private static boolean isRunning = false;

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null) {
            String action = intent.getAction();
            if (ACTION_START.equals(action)) {
                ArrayList<String> packages = intent.getStringArrayListExtra(EXTRA_BLOCKED_PACKAGES);
                startVpn(packages);
            } else if (ACTION_STOP.equals(action)) {
                stopVpn();
            }
        }
        return START_STICKY;
    }

    private synchronized void startVpn(ArrayList<String> packages) {
        if (vpnInterface != null) {
            stopVpn();
        }

        try {
            VpnService.Builder builder = new VpnService.Builder();
            builder.setSession("Firewall VPN")
                   .setMtu(1500)
                   .addAddress("10.0.0.2", 32)
                   .addRoute("0.0.0.0", 0)
                   .addAddress("fd00:a:b:c::1", 128)
                   .addRoute("::", 0);

            boolean addedAny = false;
            if (packages != null) {
                for (String pkg : packages) {
                    try {
                        builder.addAllowedApplication(pkg);
                        addedAny = true;
                        Log.d(TAG, "VPN added allowed-to-blackhole package: " + pkg);
                    } catch (Exception e) {
                        Log.e(TAG, "VPN cannot add package: " + pkg, e);
                    }
                }
            }

            if (!addedAny) {
                Log.d(TAG, "No valid packages selected for VPN block, stopping service.");
                stopSelf();
                return;
            }

            vpnInterface = builder.establish();
            isRunning = true;
            Log.d(TAG, "VPN engine successfully established. Selected apps are blocked.");
        } catch (Exception e) {
            Log.e(TAG, "Error starting VPN engine", e);
            stopVpn();
        }
    }

    private synchronized void stopVpn() {
        if (vpnInterface != null) {
            try {
                vpnInterface.close();
            } catch (IOException e) {
                Log.e(TAG, "Error closing VPN interface descriptor", e);
            }
            vpnInterface = null;
        }
        isRunning = false;
        Log.d(TAG, "VPN engine stopped.");
        stopSelf();
    }

    public static boolean isRunning() {
        return isRunning;
    }

    @Override
    public void onDestroy() {
        stopVpn();
        super.onDestroy();
    }
}
