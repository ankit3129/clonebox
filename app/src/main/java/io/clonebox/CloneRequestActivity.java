package io.clonebox;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * Receives a clone request inside the work profile and hands the APK to the
 * system installer. Android shows its own install confirmation; a profile
 * owner is not allowed to install silently, and CloneBox doesn't pretend to.
 */
public class CloneRequestActivity extends Activity {

    private String packageName;
    private String label;
    private String apkPath;
    private String[] splitPaths;

    private boolean started;
    private boolean waitingForInstallPermission;

    private ImageView iconView;
    private TextView titleView;
    private TextView bodyView;
    private TextView statusView;
    private TextView allowButton;
    private TextView primaryButton;
    private TextView doneButton;
    private ProgressBar progress;
    private View actionRow;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // If this copy is the profile owner, make sure the request component and
        // cross-profile filter exist before doing anything else.
        ProfileManager.ensureProfileSetUp(this);

        Intent intent = getIntent();
        if (ProfileManager.ACTION_INSTALL_RESULT.equals(intent.getAction())) {
            packageName = intent.getStringExtra(ProfileManager.EXTRA_PACKAGE);
            label = intent.getStringExtra(ProfileManager.EXTRA_LABEL);
            apkPath = intent.getStringExtra(ProfileManager.EXTRA_APK);
            splitPaths = intent.getStringArrayExtra(ProfileManager.EXTRA_SPLITS);
            if (label == null || label.trim().isEmpty()) {
                label = getString(R.string.unknown_app);
            }
            bindViews();
            handleInstallStatus(intent);
            return;
        }

        if (ProfileManager.ACTION_OPEN.equals(intent.getAction())) {
            openRequestedApp(intent.getStringExtra(ProfileManager.EXTRA_PACKAGE));
            return;
        }

        if (!ProfileManager.ACTION_CLONE.equals(intent.getAction())) {
            finish();
            return;
        }

        // The intent arrives through the cross-profile filter, so the calling
        // package is not reliably reported. Nothing here is dangerous on its own:
        // the only file accepted is an APK already installed in /data/app, and
        // Android always shows its own install confirmation.
        packageName = intent.getStringExtra(ProfileManager.EXTRA_PACKAGE);
        label = intent.getStringExtra(ProfileManager.EXTRA_LABEL);
        apkPath = intent.getStringExtra(ProfileManager.EXTRA_APK);
        splitPaths = intent.getStringArrayExtra(ProfileManager.EXTRA_SPLITS);

        if (label == null || label.trim().isEmpty()) {
            label = getString(R.string.unknown_app);
        }

        // Only install genuine package APKs. /data/app is not writable by apps,
        // so this cannot be turned into an arbitrary APK side-load.
        File apk = resolveApk(apkPath);
        if (packageName == null || apk == null || !apk.isFile() || !apk.canRead()) {
            bindViews();
            showFailure(null);
            return;
        }
        try {
            android.content.pm.PackageInfo info =
                    getPackageManager().getPackageArchiveInfo(apk.getAbsolutePath(), 0);
            if (info == null || !packageName.equals(info.packageName)) {
                finish();
                return;
            }
        } catch (Throwable t) {
            bindViews();
            showFailure(null);
            return;
        }
        apkPath = apk.getAbsolutePath();

        bindViews();
        iconView.setImageBitmap(
                (Bitmap) intent.getParcelableExtra(ProfileManager.EXTRA_ICON));

        if (savedInstanceState != null) {
            // A configuration change while the system installer is up. The
            // callback will bring us back; don't start a second session.
            showBusy();
            return;
        }

        if (!getPackageManager().canRequestPackageInstalls()) {
            showAllow();
        } else {
            startInstall();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (waitingForInstallPermission && !started
                && getPackageManager().canRequestPackageInstalls()) {
            waitingForInstallPermission = false;
            startInstall();
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (ProfileManager.ACTION_OPEN.equals(intent.getAction())) {
            openRequestedApp(intent.getStringExtra(ProfileManager.EXTRA_PACKAGE));
            return;
        }
        if (ProfileManager.ACTION_INSTALL_RESULT.equals(intent.getAction())) {
            String pkg = intent.getStringExtra(ProfileManager.EXTRA_PACKAGE);
            String name = intent.getStringExtra(ProfileManager.EXTRA_LABEL);
            String apk = intent.getStringExtra(ProfileManager.EXTRA_APK);
            if (pkg != null) {
                packageName = pkg;
            }
            if (name != null) {
                label = name;
            }
            if (apk != null) {
                apkPath = apk;
                splitPaths = intent.getStringArrayExtra(ProfileManager.EXTRA_SPLITS);
            }
            if (titleView == null) {
                bindViews();
            }
            handleInstallStatus(intent);
        }
    }

    private void openRequestedApp(String target) {
        if (target == null) {
            finish();
            return;
        }
        Intent launch = getPackageManager().getLaunchIntentForPackage(target);
        if (launch == null) {
            Toast.makeText(this, R.string.cannot_open, Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(launch);
        } catch (Throwable t) {
            Toast.makeText(this, R.string.cannot_open, Toast.LENGTH_LONG).show();
        }
        finish();
    }

    private void bindViewsIfNeeded() {
        if (titleView == null) {
            bindViews();
        }
    }

    private void bindViews() {
        setContentView(R.layout.activity_clone);
        iconView = findViewById(R.id.icon);
        titleView = findViewById(R.id.title);
        bodyView = findViewById(R.id.body);
        statusView = findViewById(R.id.status);
        allowButton = findViewById(R.id.allow_button);
        primaryButton = findViewById(R.id.action_primary);
        doneButton = findViewById(R.id.action_done);
        progress = findViewById(R.id.progress);
        actionRow = findViewById(R.id.action_row);

        allowButton.setOnClickListener(v -> {
            waitingForInstallPermission = true;
            openInstallPermissionSettings();
        });

        doneButton.setOnClickListener(v -> finish());
    }

    /**
     * Opens the work-profile "install unknown apps" page for this app.
     *
     * Some OEMs (OnePlus included) register their own app-market activity for
     * ACTION_MANAGE_UNKNOWN_APP_SOURCES and show an unrelated screen. Pinning
     * the intent to the real Settings package avoids that interception.
     */
    private void openInstallPermissionSettings() {
        Intent intent = new Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:" + getPackageName()));
        intent.setPackage("com.android.settings");
        try {
            startActivity(intent);
            return;
        } catch (Throwable ignored) {
            // Different Settings package on this build.
        }

        try {
            startActivity(new Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + getPackageName())));
            return;
        } catch (Throwable ignored) {
            // Fall through to the app's own settings page.
        }

        try {
            startActivity(new Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + getPackageName())));
        } catch (Throwable t) {
            toast(R.string.install_failed_body);
        }
    }

    private void startInstall() {
        if (started) {
            return;
        }
        if (resolveApk(apkPath) == null) {
            bindViewsIfNeeded();
            showFailure(getString(R.string.clone_unavailable));
            return;
        }
        started = true;
        showBusy();

        new Thread(() -> {
            try {
                PackageInstaller installer = getPackageManager().getPackageInstaller();
                PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(
                        PackageInstaller.SessionParams.MODE_FULL_INSTALL);
                int sessionId = installer.createSession(params);

                try (PackageInstaller.Session session = installer.openSession(sessionId)) {
                    writeApk(session, apkPath, "base.apk");
                    if (splitPaths != null) {
                        for (int i = 0; i < splitPaths.length; i++) {
                            writeApk(session, splitPaths[i], "split_" + i + ".apk");
                        }
                    }

                    Intent callback = new Intent(this, CloneRequestActivity.class)
                            .setAction(ProfileManager.ACTION_INSTALL_RESULT)
                            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP
                                    | Intent.FLAG_ACTIVITY_CLEAR_TOP)
                            .putExtra(ProfileManager.EXTRA_PACKAGE, packageName)
                            .putExtra(ProfileManager.EXTRA_LABEL, label)
                            .putExtra(ProfileManager.EXTRA_APK, apkPath)
                            .putExtra(ProfileManager.EXTRA_SPLITS, splitPaths);
                    android.app.PendingIntent pending = android.app.PendingIntent.getActivity(
                            this, 0, callback,
                            android.app.PendingIntent.FLAG_UPDATE_CURRENT
                                    | android.app.PendingIntent.FLAG_MUTABLE);
                    session.commit(pending.getIntentSender());
                }
            } catch (Throwable t) {
                runOnUiThread(() -> showFailure(t.getMessage()));
            }
        }, "clonebox-install").start();
    }

    /**
     * Resolves an APK path and refuses anything outside the read-only places
     * Android keeps installed code, so a crafted "../" cannot turn this into a
     * general-purpose installer.
     */
    private File resolveApk(String path) {
        if (path == null) {
            return null;
        }
        try {
            File file = new File(path).getCanonicalFile();
            String resolved = file.getAbsolutePath();
            if (resolved.startsWith("/data/app/") || resolved.startsWith("/mnt/expand/")) {
                return file;
            }
        } catch (Throwable ignored) {
            // Unresolvable path.
        }
        return null;
    }

    private void writeApk(PackageInstaller.Session session, String path, String name)
            throws IOException {
        File file = new File(path);
        if (!file.isFile()) {
            throw new IOException("Missing APK: " + path);
        }
        try (InputStream in = new FileInputStream(file);
             OutputStream out = session.openWrite(name, 0, file.length())) {
            byte[] buffer = new byte[64 * 1024];
            int read;
            while ((read = in.read(buffer)) > 0) {
                out.write(buffer, 0, read);
            }
            out.flush();
            session.fsync(out);
        }
    }

    private void handleInstallStatus(Intent intent) {
        int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, Integer.MIN_VALUE);
        String message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);

        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            showBusy();
            statusView.setText(R.string.install_waiting);
            Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
            if (confirm == null) {
                showFailure(message);
                return;
            }
            confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try {
                startActivity(confirm);
            } catch (Throwable t) {
                showFailure(t.getMessage());
            }
        } else if (status == PackageInstaller.STATUS_SUCCESS) {
            showSuccess();
        } else {
            showFailure(message);
        }
    }

    private void showBusy() {
        titleView.setText(getString(R.string.installing_title, label));
        bodyView.setText(R.string.installing_body);
        progress.setVisibility(View.VISIBLE);
        statusView.setVisibility(View.GONE);
        allowButton.setVisibility(View.GONE);
        actionRow.setVisibility(View.GONE);
    }

    private void showAllow() {
        titleView.setText(R.string.allow_title);
        bodyView.setText(R.string.allow_body);
        progress.setVisibility(View.GONE);
        statusView.setVisibility(View.GONE);
        actionRow.setVisibility(View.GONE);
        allowButton.setVisibility(View.VISIBLE);
    }

    private void showSuccess() {
        progress.setVisibility(View.GONE);
        allowButton.setVisibility(View.GONE);
        statusView.setVisibility(View.GONE);

        titleView.setText(getString(R.string.install_success_title, label));
        bodyView.setText(R.string.install_success_body);

        actionRow.setVisibility(View.VISIBLE);
        primaryButton.setText(R.string.open_now);
        primaryButton.setOnClickListener(v -> openClone());
        doneButton.setText(R.string.done);
    }

    private void showFailure(String message) {
        started = false;
        progress.setVisibility(View.GONE);
        allowButton.setVisibility(View.GONE);

        titleView.setText(R.string.install_failed_title);
        bodyView.setText(R.string.install_failed_body);

        if (message != null && !message.trim().isEmpty()) {
            statusView.setText(message);
            statusView.setVisibility(View.VISIBLE);
        } else {
            statusView.setVisibility(View.GONE);
        }

        actionRow.setVisibility(View.VISIBLE);
        primaryButton.setText(R.string.retry);
        primaryButton.setOnClickListener(v -> {
            if (!getPackageManager().canRequestPackageInstalls()) {
                showAllow();
            } else {
                startInstall();
            }
        });
        doneButton.setText(R.string.close);
    }

    private void openClone() {
        Intent launch = getPackageManager().getLaunchIntentForPackage(packageName);
        if (launch == null) {
            toast(R.string.cannot_open);
            finish();
            return;
        }
        try {
            startActivity(launch);
            finish();
        } catch (Throwable t) {
            toast(R.string.cannot_open);
        }
    }

    private void toast(int res) {
        Toast.makeText(this, res, Toast.LENGTH_LONG).show();
    }
}
