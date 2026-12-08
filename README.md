# CloneBox

An ad-free app cloner for Android. Pick an installed app, tap **Clone**, and a
second, fully separate copy appears — its own data directory, its own login,
running side by side with the original.

No root. No ads. No subscriptions. No internet permission.

**[Download CloneBox 1.0.0 APK](https://github.com/ankit3129/clonebox/releases/download/v1.0.0/CloneBox-1.0.0.apk)** · Android 9+

CloneBox uses Android's own **managed profile** (the "work profile" mechanism)
to do the separation. That is the same no-root technique behind Shelter and
Island, and the same one that gives corporate phones their Work copies of apps.

---

## How it works

1. CloneBox becomes the **profile owner** of a private work profile it creates.
   Android shows its own confirmation screen; nothing is installed silently.
2. When you clone an app, CloneBox reads the APK that is already on your phone
   (`/data/app/...`) and streams it through Android's `PackageInstaller` into the
   work profile. Android shows the normal install confirmation.
3. The copy inside the profile is a different Android user, so its data,
   logins, cookies and storage are genuinely separate from the personal app.

There is no APK patching, no repackaging and no fake "clone" that only changes
an icon. Apps that verify their signature keep working because the APK is
installed byte-for-byte.

---

## Requirements

- Android 9 (API 28) or newer.
- A phone whose build supports managed profiles. Most mainstream phones do.
  Some Go-edition and low-end devices ship without the feature.
- No existing work profile. Android allows one at a time, so an employer
  profile, a dual-app feature, or another cloner that created one will block
  setup until it is removed in Settings.

  To check: open Settings and search for “work profile”. If one exists, open it
  and choose **Remove work profile** (Samsung: Settings → Accounts and backup →
  Manage accounts). This deletes the apps and data inside that profile. Some
  phones instead have a Private space or an OEM clone profile; remove that the
  same way. Then return to CloneBox and tap **Set up cloning** again.

CloneBox is not on the Play Store — it is a sideload build. A profile-owner app
is an unusual fit for Play distribution, and Play's cloners are the ad-heavy
ones this exists to avoid.

---

## Install

1. Copy `CloneBox-1.0.0.apk` (in `build/`) to the phone, or install over USB
   with `adb install -r build/CloneBox-1.0.0.apk`.
2. If Android asks, allow your file manager or browser to install unknown apps.
3. Open CloneBox and tap **Set up cloning**.
4. Android shows a provisioning screen. Confirm it. It creates the work profile
   and installs a second copy of CloneBox inside it.
5. Back in CloneBox, the status pill turns **ON** and the app list appears.

If the setup result says it did not finish, open Settings → Passwords & accounts
→ Work profile (or Settings → Accounts → Work) and check whether a CloneBox
profile exists. Remove it and try again, or reboot and retry once.

---

## Cloning an app

1. Find the app in the list (search works).
2. Tap **Clone**.
3. A screen opens *inside the work profile* and asks Android to install the app.
4. Confirm the system install dialog.
5. When it finishes, tap **Open it** — or find the app in your launcher's Work
   tab, where it carries the briefcase badge.

From then on, the app's original entry in CloneBox says **Open** instead of
**Clone**. Tapping it launches the work-profile copy.

Install progress, failures and the "allow installs" step are all shown on the
profile-side screen, because that is where the install actually happens.

### Android 8+ unknown-sources step

The first clone may stop at **One permission first**. Android requires the
in-profile CloneBox to be allowed to install apps:

- Tap **Allow installs**.
- Turn on **Allow from this source** for CloneBox.
- Go back. The clone continues automatically.

This is a one-time toggle per profile.

---

## Removing clones and the profile

- **Remove one clone:** open CloneBox from the Work tab of your launcher, then
  tap **Remove** on that app. Your personal copy is untouched.
- **Remove everything:** open that same Work-tab CloneBox and tap
  **Remove work profile**. This deletes the profile, every clone and all data
  inside it. Personal apps and data are not affected.

Uninstalling the personal CloneBox does **not** remove the work profile or its
clones. Remove the profile first if you want a clean uninstall, otherwise the
profile stays behind (with its own copy of CloneBox) until you remove it in
Settings.

---

## Privacy

- The manifest has **no `INTERNET` permission**. CloneBox cannot upload your app
  list, your usage, or anything else, even if it wanted to.
- Cloning is entirely local: APK in, APK out, through Android's installer.
- No analytics, no ads, no network code at all.
- The only permissions requested are `REQUEST_INSTALL_PACKAGES` (to hand APKs
  to the system installer inside the profile) and `INTERACT_ACROSS_PROFILES`
  (to open the profile's copy of CloneBox).

---

## Limitations, stated plainly

- **One work profile per phone.** If your employer manages one, or another
  app created one, CloneBox cannot create a second. Android has no concept of
  "three copies" outside root or OEM dual-app features.
- **Some apps refuse to run in a work profile.** A few banking, DRM and
  anti-cheat apps detect managed profiles, or disable themselves there. That is
  the app's choice, not something a no-root cloner can bypass.
- **Some phone makers block installing copies.** MIUI and a few other skins
  restrict installing an app that is already installed in another user. The
  install fails with Android's own error; CloneBox reports it.
- **Cloned apps keep the same name and icon**, distinguished only by Android's
  work badge. Renaming clones or giving each its own icon requires repackaging
  and resigning the APK, which breaks signature checks and updates.
- **Notifications show the work badge**, and some apps' notifications get
  grouped under "Work".
- **Updates are independent.** Updating the personal app does not update the
  clone, and vice versa. Re-clone after a big update if you want the new
  version in the profile.
- **Removing the profile deletes its data** — logins included. There is no
  built-in backup.
- **System apps are filtered out** of the personal list unless they have been
  updated (which most preinstalled Google apps have). Cloning core system apps
  is not useful and often fails.

---

## Building from source

The project is plain Java and framework views: no AndroidX, no Gradle, no
Kotlin. `build.ps1` drives `aapt2`, `javac`, `d8`, `zipalign` and `apksigner`
directly.

You need:

- JDK 17 (a JDK, not just a JRE)
- Android SDK platform `android-34`
- Android SDK build-tools 34.0.0 (30+ probably works)

```powershell
.\build.ps1 -SdkRoot "C:\Android\Sdk" -JdkRoot "C:\Program Files\Java\jdk-17"
```

The APK lands in `build\CloneBox-1.0.0.apk`.

Options:

```powershell
# Sign with your own key instead of the generated debug key
.\build.ps1 -SdkRoot ... -JdkRoot ... `
  -Keystore .\my-release.jks -StorePass secret -KeyAlias clonebox -KeyPass secret

# Bump the version
.\build.ps1 -SdkRoot ... -JdkRoot ... -VersionName 1.1.0 -VersionCode 2
```

Without `-Keystore`, the script creates `.keystore\clonebox.jks`, a local debug
key. That is fine for sideloading, but it is **not** a Play-ready signing key
and it is not secret. Keep it if you want future builds to upgrade over this
one; delete it and Android will refuse to update (signature mismatch).

### Project layout

```
clonebox/
  build.ps1                     raw SDK build, no Gradle
  app/src/main/
    AndroidManifest.xml         components, permissions, cross-profile setup
    java/io/clonebox/
      MainActivity.java         personal + profile UI
      CloneRequestActivity.java profile-side installer + open requests
      FinalizeActivity.java     provisioning hand-off (API 26+)
      CloneAdminReceiver.java   device-admin receiver
      ProfileManager.java       provisioning, discovery, cross-profile intents
      AppAdapter.java           app list rendering
      InstalledApp.java         one launchable app
    res/                        theme, layouts, drawables, strings
```

### How the two copies talk

The personal copy starts an implicit `io.clonebox.action.CLONE` activity intent.
The profile owner registers cross-profile intent filters in both directions, so
Android resolves that intent against the copy of `CloneRequestActivity` inside
the work profile. That activity streams the APK into a `PackageInstaller`
session. An `io.clonebox.action.OPEN` filter does the same for launching an
existing clone. Nothing is exposed to the network and no custom broadcast
receiver is used.

The profile owner also enables the freshly provisioned profile and lifts the
default "no unknown sources" restriction. Without those two steps Android keeps
the new profile disabled, so the personal app cannot even see it.

---

## Status

Built with `aapt2`, `d8` and `apksigner` (v3 signature, minSdk 28, targetSdk
34), and exercised on a physical **OnePlus CPH2717 running Android 16 (SDK
36)**. Provisioning, profile discovery, the cross-profile clone request and the
profile-side installer screen were verified on that device.

The first clone asks for the one-time **Allow from this source** toggle inside
the work profile. Some OEMs hijack the standard Settings intent for that page
(OnePlus does); CloneBox pins the intent to the real Settings package so the
correct work-profile page opens.

This is still a sideload app, not a Play Store build. If a step stops, the
on-screen text names the exact step, and the profile can be removed from
Settings at any time.
