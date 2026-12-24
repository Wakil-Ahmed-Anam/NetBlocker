package com.example;

import android.util.Log;
import java.io.BufferedReader;
import java.io.DataOutputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.List;

/**
 * Helper class to run operations and shell commands with root privileges.
 * Interacts with the 'su' command to perform network restriction tasks using iptables.
 */
public class RootCommandHelper {
    private static final String TAG = "RootCommandHelper";

    /**
     * Checks if root access (su binary) is available on the device.
     * Runs a fast check by executing 'su' and immediately exiting.
     *
     * @return true if root is available and granted, false otherwise.
     */
    public static boolean isRootAvailable() {
        Process process = null;
        DataOutputStream os = null;
        try {
            Log.d(TAG, "Checking root access using standard su trial...");
            process = Runtime.getRuntime().exec("su");
            os = new DataOutputStream(process.getOutputStream());
            os.writeBytes("id\n");
            os.writeBytes("exit\n");
            os.flush();

            int exitValue = process.waitFor();
            Log.d(TAG, "Root check completed with exit progress: " + exitValue);
            return (exitValue == 0);
        } catch (Exception e) {
            Log.e(TAG, "Root check exception encountered: " + e.getMessage(), e);
            return false;
        } finally {
            closeQuietly(os);
            if (process != null) {
                try {
                    process.destroy();
                } catch (Exception ignored) {}
            }
        }
    }

    /**
     * Executes a list of shell commands in a single root session 'su'.
     *
     * @param commands List of commands to run.
     * @return List of strings representing the standard output lines of the executed commands.
     */
    public static List<String> executeAsRoot(List<String> commands) {
        List<String> output = new ArrayList<>();
        Process process = null;
        DataOutputStream os = null;
        BufferedReader inReader = null;
        BufferedReader errReader = null;

        try {
            Log.d(TAG, "Executing " + commands.size() + " commands as root...");
            process = Runtime.getRuntime().exec("su");
            os = new DataOutputStream(process.getOutputStream());
            inReader = new BufferedReader(new InputStreamReader(process.getInputStream()));
            errReader = new BufferedReader(new InputStreamReader(process.getErrorStream()));

            for (String cmd : commands) {
                Log.d(TAG, "Queueing root command: " + cmd);
                os.writeBytes(cmd + "\n");
            }

            os.writeBytes("exit\n");
            os.flush();

            String line;
            while ((line = inReader.readLine()) != null) {
                output.add(line);
                Log.d(TAG, "[STDOUT] " + line);
            }

            // Also check stderr for potential logging or debugging
            while (errReader.ready() && (line = errReader.readLine()) != null) {
                Log.e(TAG, "[STDERR] " + line);
            }

            int exitCode = process.waitFor();
            Log.d(TAG, "Execution session completed exit code: " + exitCode);
        } catch (Exception e) {
            Log.e(TAG, "Root command execution failed: " + e.getMessage(), e);
        } finally {
            closeQuietly(os);
            closeQuietly(inReader);
            closeQuietly(errReader);
            if (process != null) {
                try {
                    process.destroy();
                } catch (Exception ignored) {}
            }
        }
        return output;
    }

    /**
     * Helper to close resources without crashing.
     */
    private static void closeQuietly(AutoCloseable closeable) {
        if (closeable != null) {
            try {
                closeable.close();
            } catch (Exception ignored) {}
        }
    }
}
