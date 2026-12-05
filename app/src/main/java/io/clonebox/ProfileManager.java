package io.clonebox;

import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ApplicationInfo;
import android.content.pm.CrossProfileApps;
import android.content.pm.LauncherActivityInfo;
import android.content.pm.LauncherApps;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Process;
import android.os.UserHandle;
import android.os.UserManager;
import android.util.DisplayMetrics;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Everything the two copies of CloneBox need to know about the work profile.
 *
 * The personal copy can create the profile and send clone requests across.
 * The copy inside the profile is the profile owner: it receives those requests
 * and hands the APK to the system installer.
 */
final class ProfileManager {

    static final String ACTION_CLONE = "io.clonebox.action.CLONE";
    static final String ACTION_OPEN = "io.clonebox.action.OPEN";
    static final String ACTION_INSTALL_RESULT = "io.clonebox.action.INSTALL_RESULT";

    static final String EXTRA_PACKAGE = "package";
    static final String EXTRA_LABEL = "label";
    static final String EXTRA_APK = "apk";
    static final String EXTRA_SPLITS = "splits";
    static final String EXTRA_ICON = "icon";

    private ProfileManager() {
    }

    static DevicePolicyManager dpm(Context context) {
        return context.getSystemService(DevicePolicyManager.class);
    }

    static LauncherApps launcher(Context context) {
        return context.getSystemService(LauncherApps.class);
    }

    static ComponentName admin(Context context) {
        return new ComponentName(context, CloneAdminReceiver.class);
    }

    static boolean isSupported(Context context) {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                && context.getPackageManager().hasSystemFeature(PackageManager.FEATURE_MANAGED_USERS);
    }

    static boolean isProfileOwner(Context context) {
        try {
            return dpm(context).isProfileOwnerApp(context.getPackageName());
        } catch (Throwable t) {
            return false;
        }
    }

    /** True when this user has what it takes to create a managed profile. */
    static boolean canProvision(Context context) {
        if (!isSupported(context)) {
            return false;
        }
        try {
            return dpm(context).isProvisioningAllowed(DevicePolicyManager.ACTION_PROVISION_MANAGED_PROFILE);
        } catch (Throwable t) {
            return false;
        }
    }

    static Intent provisioningIntent(Context context) {
        Intent intent = new Intent(DevicePolicyManager.ACTION_PROVISION_MANAGED_PROFILE);
        intent.putExtra(DevicePolicyManager.EXTRA_PROVISIONING_DEVICE_ADMIN_COMPONENT_NAME, admin(context));
        // Never skip encryption: this is a personal phone, not a managed fleet.
        intent.putExtra(DevicePolicyManager.EXTRA_PROVISIONING_SKIP_ENCRYPTION, false);
        return intent;
    }

    /**
     * Profiles associated with this user, such as a managed profile.
     *
     * There is no single reliable public API across OEM ROMs, so gather every
     * source we are allowed to call and de-duplicate. LauncherApps is the one
     * that matters for finding and launching apps in the other profile.
     */
    static List<UserHandle> otherProfiles(Context context) {
        Set<UserHandle> users = new java.util.LinkedHashSet<>();
        UserHandle self = Process.myUserHandle();

        try {
            users.addAll(launcher(context).getProfiles());
        } catch (Throwable ignored) {
            // Not visible through LauncherApps.
        }
        try {
            UserManager manager = context.getSystemService(UserManager.class);
            if (manager != null) {
                users.addAll(manager.getUserProfiles());
            }
        } catch (Throwable ignored) {
            // Not visible through UserManager.
        }
        try {
            CrossProfileApps crossProfile = context.getSystemService(CrossProfileApps.class);
            if (crossProfile != null) {
                users.addAll(crossProfile.getTargetUserProfiles());
            }
        } catch (Throwable ignored) {
            // Cross-profile access not granted (yet).
        }

        users.remove(self);
        List<UserHandle> result = new ArrayList<>(users);
        android.util.Log.d("CloneBox", "profiles visible: " + users.size());
        return result;
    }

    /**
     * The managed profile that contains our own copy of CloneBox.
     * Null until provisioning has finished and the app is installed there.
     */
    static UserHandle ourProfile(Context context) {
        for (UserHandle user : otherProfiles(context)) {
            if (hasPackage(context, user, context.getPackageName())) {
                return user;
            }
        }
        return null;
    }

    static boolean hasPackage(Context context, UserHandle user, String packageName) {
        try {
            return !launcher(context).getActivityList(packageName, user).isEmpty();
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * Called by the profile-owner copy to make cross-profile clone requests work.
     * Idempotent; safe to call from every profile-side entry point.
     */
    static void ensureProfileSetUp(Context context) {
        if (!isProfileOwner(context)) {
            return;
        }
        DevicePolicyManager d = dpm(context);
        ComponentName admin = admin(context);

        try {
            d.setProfileName(admin, context.getString(R.string.profile_name));
        } catch (Throwable ignored) {
            // Cosmetic only.
        }

        // A freshly provisioned profile can arrive disabled. Until it is enabled,
        // the parent user cannot see it at all (getEnabledProfileIds() skips it),
        // so this is what makes the profile show up in the personal app.
        try {
            d.setProfileEnabled(admin);
        } catch (Throwable ignored) {
            // Already enabled, or the system enables it on its own.
        }

        // Managed profiles start with unknown-source installs blocked. Cloning
        // needs the system installer, which still asks the user, so lift the
        // blanket restriction (but never install silently).
        String[] installRestrictions = {
                UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES,
                UserManager.DISALLOW_INSTALL_APPS
        };
        for (String restriction : installRestrictions) {
            try {
                d.clearUserRestriction(admin, restriction);
            } catch (Throwable ignored) {
                // Set by another admin, or already clear.
            }
        }

        try {
            d.clearCrossProfileIntentFilters(admin);
        } catch (Throwable ignored) {
            // Nothing registered yet.
        }
        try {
            // Register both directions: the parent needs to send CLONE/OPEN into
            // the profile, and the profile may want to hand control back.
            int bothWays = DevicePolicyManager.FLAG_PARENT_CAN_ACCESS_MANAGED
                    | DevicePolicyManager.FLAG_MANAGED_CAN_ACCESS_PARENT;

            IntentFilter filter = new IntentFilter(ACTION_CLONE);
            filter.addCategory(Intent.CATEGORY_DEFAULT);
            d.addCrossProfileIntentFilter(admin, filter, bothWays);

            IntentFilter openFilter = new IntentFilter(ACTION_OPEN);
            openFilter.addCategory(Intent.CATEGORY_DEFAULT);
            d.addCrossProfileIntentFilter(admin, openFilter, bothWays);
        } catch (Throwable ignored) {
            // If this fails there is nothing else to try; the UI explains the state.
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                Set<String> packages = new HashSet<>();
                packages.add(context.getPackageName());
                d.setCrossProfilePackages(admin, packages);
            } catch (Throwable ignored) {
                // CrossProfileApps is a convenience; LauncherApps still works.
            }
        }

        try {
            context.getPackageManager().setComponentEnabledSetting(
                    new ComponentName(context, CloneRequestActivity.class),
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                    PackageManager.DONT_KILL_APP);
        } catch (Throwable ignored) {
            // Should not happen for our own component.
        }
    }

    static List<InstalledApp> apps(Context context, UserHandle user, boolean userAppsOnly) {
        List<InstalledApp> apps = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        int density = context.getResources().getDisplayMetrics().densityDpi;

        try {
            for (LauncherActivityInfo activity : launcher(context).getActivityList(null, user)) {
                ApplicationInfo info = activity.getApplicationInfo();
                if (info == null || info.packageName == null) {
                    continue;
                }
                if (context.getPackageName().equals(info.packageName)) {
                    continue;
                }
                boolean system = (info.flags & ApplicationInfo.FLAG_SYSTEM) != 0
                        && (info.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0;
                if (userAppsOnly && system) {
                    continue;
                }
                if (!seen.add(info.packageName)) {
                    continue;
                }
                CharSequence label = activity.getLabel();
                Drawable icon;
                try {
                    icon = activity.getBadgedIcon(density);
                } catch (Throwable t) {
                    icon = info.loadIcon(context.getPackageManager());
                }
                apps.add(InstalledApp.of(
                        info.packageName,
                        label == null ? info.packageName : label.toString(),
                        icon,
                        info));
            }
        } catch (Throwable ignored) {
            // Fall through with whatever was collected.
        }

        Collections.sort(apps, (a, b) -> a.label.compareToIgnoreCase(b.label));
        return apps;
    }

    /** Starts a clone request that Android forwards into the work profile. */
    static Intent cloneRequest(Context context, InstalledApp app) {
        Intent intent = new Intent(ACTION_CLONE);
        intent.addCategory(Intent.CATEGORY_DEFAULT);
        intent.putExtra(EXTRA_PACKAGE, app.packageName);
        intent.putExtra(EXTRA_LABEL, app.label);
        intent.putExtra(EXTRA_APK, app.apkPath());
        intent.putExtra(EXTRA_SPLITS, app.splitPaths());
        Bitmap icon = toBitmap(app.icon, 96, context);
        if (icon != null) {
            intent.putExtra(EXTRA_ICON, icon);
        }
        return intent;
    }

    /** Asks the profile copy to start one of its apps. */
    static Intent openRequest(String packageName) {
        Intent intent = new Intent(ACTION_OPEN);
        intent.addCategory(Intent.CATEGORY_DEFAULT);
        intent.putExtra(EXTRA_PACKAGE, packageName);
        return intent;
    }

    /** Launches an app that lives in another profile (the work badge included). */
    static boolean launch(Context context, UserHandle user, String packageName) {
        List<LauncherActivityInfo> activities;
        try {
            activities = launcher(context).getActivityList(packageName, user);
        } catch (Throwable t) {
            return false;
        }
        if (activities.isEmpty()) {
            return false;
        }
        ComponentName component = activities.get(0).getComponentName();

        // CrossProfileApps is the supported path for a non-launcher app; fall
        // back to LauncherApps for launchers and older builds.
        try {
            CrossProfileApps crossProfile = context.getSystemService(CrossProfileApps.class);
            if (crossProfile != null) {
                crossProfile.startMainActivity(component, user);
                return true;
            }
        } catch (Throwable ignored) {
            // Fall through.
        }

        try {
            launcher(context).startMainActivity(component, user, null, null);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** Opens this app's own copy inside the work profile, when Android allows it. */
    static boolean openProfileCopy(Context context, UserHandle user) {
        try {
            CrossProfileApps crossProfile = context.getSystemService(CrossProfileApps.class);
            if (crossProfile == null) {
                return false;
            }
            Intent launch = context.getPackageManager()
                    .getLaunchIntentForPackage(context.getPackageName());
            if (launch == null || launch.getComponent() == null) {
                return false;
            }
            crossProfile.startMainActivity(launch.getComponent(), user);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    static Bitmap toBitmap(Drawable drawable, int sizeDp, Context context) {
        if (drawable == null) {
            return null;
        }
        try {
            DisplayMetrics metrics = context.getResources().getDisplayMetrics();
            int size = Math.max(1, (int) (sizeDp * metrics.density));
            Bitmap bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bitmap);
            drawable.setBounds(0, 0, size, size);
            drawable.draw(canvas);
            return bitmap;
        } catch (Throwable t) {
            return null;
        }
    }
}
