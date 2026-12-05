package io.clonebox;

import android.content.pm.ApplicationInfo;
import android.graphics.drawable.Drawable;

/** One launchable app, as seen in a particular Android user profile. */
final class InstalledApp {

    final String packageName;
    final String label;
    final Drawable icon;
    final ApplicationInfo info;

    private InstalledApp(String packageName, String label, Drawable icon, ApplicationInfo info) {
        this.packageName = packageName;
        this.label = label;
        this.icon = icon;
        this.info = info;
    }

    static InstalledApp of(String packageName, String label, Drawable icon, ApplicationInfo info) {
        return new InstalledApp(packageName, label, icon, info);
    }

    /** A non-app row used for empty states. */
    static InstalledApp message(String text) {
        return new InstalledApp(null, text, null, null);
    }

    boolean isMessage() {
        return packageName == null;
    }

    String apkPath() {
        return info == null ? null : info.sourceDir;
    }

    String[] splitPaths() {
        return info == null ? null : info.splitSourceDirs;
    }
}
