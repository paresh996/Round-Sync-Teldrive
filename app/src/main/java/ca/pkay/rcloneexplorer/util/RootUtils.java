package ca.pkay.rcloneexplorer.util;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import androidx.preference.PreferenceManager;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class RootUtils {

    private static final String TAG = "RootUtils";
    public static final String PREF_KEY_ROOT_GRANTED = "pref_key_root_granted";
    public static final String PREF_KEY_USE_ROOT = "pref_key_root_access";

    private static Boolean sIsRootGranted = null;
    private static Boolean sSupportsMountMaster = null;
    private static final ExecutorService sExecutor = Executors.newSingleThreadExecutor();

    public interface OnRootResultListener {
        void onRootResult(boolean granted);
    }

    public static class RootFile extends File {
        private final boolean isDirectory;
        private final long length;
        private final long lastModified;

        public RootFile(String pathname, boolean isDirectory, long length, long lastModified) {
            super(pathname);
            this.isDirectory = isDirectory;
            this.length = length;
            this.lastModified = lastModified;
        }

        @Override
        public boolean isDirectory() {
            return isDirectory || super.isDirectory();
        }

        @Override
        public boolean canRead() {
            return true;
        }

        @Override
        public boolean exists() {
            return true;
        }

        @Override
        public long length() {
            return length > 0 ? length : super.length();
        }

        @Override
        public long lastModified() {
            return lastModified > 0 ? lastModified : super.lastModified();
        }
    }

    /**
     * Check if su binary is available on the device
     */
    public static boolean isRootAvailable() {
        String[] paths = {
                "/system/bin/su",
                "/system/xbin/su",
                "/sbin/su",
                "/su/bin/su",
                "/su/xbin/su",
                "/data/local/xbin/su",
                "/data/local/bin/su",
                "/system/sd/xbin/su",
                "/system/bin/failsafe/su",
                "/data/local/su"
        };
        for (String path : paths) {
            if (new File(path).exists()) {
                return true;
            }
        }
        String pathEnv = System.getenv("PATH");
        if (pathEnv != null) {
            for (String dir : pathEnv.split(":")) {
                if (new File(dir, "su").exists()) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Check if root access is currently granted and enabled
     */
    public static boolean isRootGranted(Context context) {
        if (context == null) {
            return sIsRootGranted != null && sIsRootGranted;
        }
        if (sIsRootGranted != null) {
            return sIsRootGranted;
        }
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        boolean granted = prefs.getBoolean(PREF_KEY_ROOT_GRANTED, false);
        boolean enabled = prefs.getBoolean(PREF_KEY_USE_ROOT, true);
        sIsRootGranted = granted && enabled;
        return sIsRootGranted;
    }

    public static boolean isRootGranted() {
        return sIsRootGranted != null && sIsRootGranted;
    }

    /**
     * Request root access asynchronously.
     * Triggers the su binary so Magisk/KernelSU/APatch shows the superuser prompt to the user.
     */
    public static void requestRootAccess(Context context, OnRootResultListener listener) {
        sExecutor.execute(() -> {
            boolean granted = false;
            try {
                Process process = Runtime.getRuntime().exec(new String[]{"su", "-c", "id"});
                BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()));
                String line = reader.readLine();
                int exitCode = process.waitFor();
                if (exitCode == 0 && (line != null && (line.contains("uid=0") || line.contains("root")))) {
                    granted = true;
                }
            } catch (Exception e) {
                FLog.e(TAG, "Error requesting root access: " + e.getMessage());
                granted = false;
            }

            final boolean finalGranted = granted;
            sIsRootGranted = finalGranted;

            if (context != null) {
                SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
                prefs.edit()
                        .putBoolean(PREF_KEY_ROOT_GRANTED, finalGranted)
                        .putBoolean(PREF_KEY_USE_ROOT, finalGranted)
                        .apply();
            }

            if (listener != null) {
                new Handler(Looper.getMainLooper()).post(() -> listener.onRootResult(finalGranted));
            }
        });
    }

    /**
     * Test whether su supports the mount-master (-mm) option.
     * Mount master runs in the global mount namespace, enabling full access
     * to /sdcard/Android/data and /sdcard/Android/obb without Android's FUSE restrictions.
     */
    public static boolean supportsMountMaster() {
        if (sSupportsMountMaster != null) {
            return sSupportsMountMaster;
        }
        try {
            Process process = Runtime.getRuntime().exec(new String[]{"su", "-mm", "-c", "true"});
            int exitCode = process.waitFor();
            sSupportsMountMaster = (exitCode == 0);
        } catch (Exception e) {
            sSupportsMountMaster = false;
        }
        return sSupportsMountMaster;
    }

    /**
     * Returns the appropriate su command array for executing a shell script.
     */
    public static String[] getSuCommand(String shellScript) {
        if (supportsMountMaster()) {
            return new String[]{"su", "-mm", "-c", shellScript};
        } else {
            return new String[]{"su", "-c", shellScript};
        }
    }

    /**
     * Escape an argument for safe insertion into a POSIX sh script inside single quotes.
     */
    public static String escapeShellArg(String arg) {
        if (arg == null) {
            return "''";
        }
        return "'" + arg.replace("'", "'\\''") + "'";
    }

    /**
     * Build a complete shell script that sets environment variables and invokes the command.
     */
    public static String buildShellScript(String[] command, String[] env) {
        StringBuilder sb = new StringBuilder();
        if (env != null && env.length > 0) {
            for (String e : env) {
                if (e != null && !e.isEmpty()) {
                    int eq = e.indexOf('=');
                    if (eq > 0) {
                        String key = e.substring(0, eq);
                        String val = e.substring(eq + 1);
                        sb.append("export ").append(key).append("=").append(escapeShellArg(val)).append("; ");
                    }
                }
            }
        }
        for (int i = 0; i < command.length; i++) {
            if (i > 0) {
                sb.append(" ");
            }
            sb.append(escapeShellArg(command[i]));
        }
        return sb.toString();
    }

    /**
     * Execute a command with environment variables as root.
     */
    public static Process execRoot(String[] command, String[] env) throws IOException {
        String shellScript = buildShellScript(command, env);
        String[] suCommand = getSuCommand(shellScript);
        FLog.d(TAG, "execRoot: running via " + suCommand[0] + " " + (suCommand.length > 2 ? suCommand[1] : ""));
        return Runtime.getRuntime().exec(suCommand);
    }

    /**
     * List files in a directory using root privileges (ls -pa).
     * Useful for restricted directories such as /sdcard/Android/data or root-level folders.
     */
    public static List<File> listFilesAsRoot(String path) {
        List<File> result = new ArrayList<>();
        try {
            String script = "ls -pa " + escapeShellArg(path);
            String[] suCmd = getSuCommand(script);
            Process process = Runtime.getRuntime().exec(suCmd);
            BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()));
            String line;
            while ((line = reader.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty() || line.equals("./") || line.equals("../") || line.equals(".") || line.equals("..")) {
                    continue;
                }
                boolean isDir = line.endsWith("/");
                String name = isDir ? line.substring(0, line.length() - 1) : line;
                File f = new File(path, name);
                result.add(new RootFile(f.getAbsolutePath(), isDir, isDir ? 0 : f.length(), f.lastModified()));
            }
            process.waitFor();
        } catch (Exception e) {
            FLog.e(TAG, "Error listing files as root for " + path + ": " + e.getMessage());
        }
        return result;
    }
}
