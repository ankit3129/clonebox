package io.clonebox;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.os.Process;
import android.os.UserHandle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The screen you see on both sides of the profile boundary.
 *
 * Personal side: explains/sets up the work profile and lets you pick an app to
 * clone. Work side (this copy is the profile owner): lists the clones living in
 * the profile and can remove the profile entirely.
 */
public class MainActivity extends Activity implements AppAdapter.Listener {

    private static final int REQ_PROVISION = 41;
    private static final int REQ_UNINSTALL = 42;
    private static final String PREFS = "clonebox";
    private static final String KEY_PROVISIONING = "provisioning_started";

    private ListView list;
    private AppAdapter adapter;
    private View headerView;
    private View profileFooter;
    private FrameLayout cardHost;
    private TextView eyebrow;
    private TextView headline;
    private TextView blurb;
    private TextView sectionTitle;
    private TextView sectionCount;
    private TextView statusPill;
    private EditText search;

    private List<InstalledApp> allItems = new ArrayList<>();
    private Set<String> inProfile = new HashSet<>();
    private String emptyMessage = "";
    private boolean profileOwner;
    private UserHandle workProfile;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        list = findViewById(R.id.list);

        headerView = getLayoutInflater().inflate(R.layout.view_header, list, false);
        list.addHeaderView(headerView, null, false);

        profileFooter = getLayoutInflater().inflate(R.layout.view_profile_footer, list, false);
        profileFooter.findViewById(R.id.remove_profile)
                .setOnClickListener(v -> confirmRemoveProfile());
        list.addFooterView(profileFooter, null, false);

        eyebrow = headerView.findViewById(R.id.eyebrow);
        headline = headerView.findViewById(R.id.headline);
        blurb = headerView.findViewById(R.id.blurb);
        sectionTitle = headerView.findViewById(R.id.section_title);
        sectionCount = headerView.findViewById(R.id.section_count);
        statusPill = findViewById(R.id.status_pill);
        cardHost = headerView.findViewById(R.id.card_host);
        search = headerView.findViewById(R.id.search);

        adapter = new AppAdapter(this, this);
        list.setAdapter(adapter);

        search.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                renderList();
            }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        profileOwner = ProfileManager.isProfileOwner(this);
        if (profileOwner) {
            // Re-assert the cross-profile filter and the request component. This is
            // cheap and recovers from an app update or a cleared component state.
            ProfileManager.ensureProfileSetUp(this);
        }
        refresh();
    }

    private void refresh() {
        boolean supported = ProfileManager.isSupported(this);
        workProfile = profileOwner ? Process.myUserHandle() : ProfileManager.ourProfile(this);

        inProfile = new HashSet<>();
        emptyMessage = getString(R.string.no_apps);

        if (profileOwner) {
            eyebrow.setText(R.string.eyebrow_work);
            headline.setText(R.string.profile_headline);
            blurb.setText(R.string.profile_blurb);
            sectionTitle.setText(R.string.section_clones);
            search.setHint(R.string.search_clones);
            setPill(R.string.status_work, false);
            showProfileCard();
            profileFooter.setVisibility(View.VISIBLE);
            allItems = ProfileManager.apps(this, Process.myUserHandle(), true);
            emptyMessage = getString(R.string.profile_empty);
        } else {
            eyebrow.setText(R.string.eyebrow_personal);
            headline.setText(R.string.headline);
            blurb.setText(R.string.blurb);
            sectionTitle.setText(R.string.section_apps);
            search.setHint(R.string.search_hint);
            profileFooter.setVisibility(View.GONE);
            allItems = ProfileManager.apps(this, Process.myUserHandle(), true);

            if (!supported) {
                setPill(R.string.status_off, true);
                showNotice(getString(R.string.not_supported_title),
                        getString(R.string.not_supported_body));
            } else if (workProfile != null) {
                setPill(R.string.status_on, false);
                showReadyCard();
                inProfile = packagesIn(workProfile);
            } else {
                boolean foreign = !ProfileManager.otherProfiles(this).isEmpty();
                boolean canProvision = ProfileManager.canProvision(this);
                setPill(R.string.status_setup, true);
                if (prefs().getBoolean(KEY_PROVISIONING, false) && foreign && !canProvision) {
                    showNotice(getString(R.string.finishing_title),
                            getString(R.string.finishing_body),
                            R.string.refresh, this::refresh);
                } else {
                    showSetupCard(foreign, !canProvision);
                }
            }
        }

        sectionCount.setText(getString(R.string.count_apps, allItems.size()));
        renderList();
    }

    private Set<String> packagesIn(UserHandle user) {
        Set<String> packages = new HashSet<>();
        for (InstalledApp app : ProfileManager.apps(this, user, true)) {
            packages.add(app.packageName);
        }
        return packages;
    }

    private void renderList() {
        String query = search.getText().toString().trim().toLowerCase(Locale.ROOT);
        List<InstalledApp> shown = new ArrayList<>();

        if (allItems.isEmpty()) {
            shown.add(InstalledApp.message(emptyMessage));
        } else if (query.isEmpty()) {
            shown.addAll(allItems);
        } else {
            for (InstalledApp app : allItems) {
                if (app.label.toLowerCase(Locale.ROOT).contains(query)
                        || app.packageName.toLowerCase(Locale.ROOT).contains(query)) {
                    shown.add(app);
                }
            }
            if (shown.isEmpty()) {
                shown.add(InstalledApp.message(getString(R.string.no_matches)));
            }
        }

        adapter.submit(shown, profileOwner, inProfile);
    }

    private void setPill(int text, boolean warn) {
        statusPill.setText(text);
        statusPill.setTextColor(getColor(warn ? R.color.warn : R.color.accent));
        statusPill.setBackgroundResource(warn ? R.drawable.bg_soft_warn : R.drawable.bg_pill);
    }

    private View inflateCard(int layout) {
        cardHost.removeAllViews();
        View card = getLayoutInflater().inflate(layout, cardHost, false);
        cardHost.addView(card);
        return card;
    }

    private void showSetupCard(boolean foreignProfile, boolean provisioningUnavailable) {
        View card = inflateCard(R.layout.view_card_setup);

        TextView extra = card.findViewById(R.id.setup_extra);
        int extraText = 0;
        if (foreignProfile) {
            extraText = R.string.setup_extra_foreign;
        } else if (provisioningUnavailable) {
            extraText = R.string.setup_extra_unavailable;
        }
        if (extraText != 0) {
            extra.setText(extraText);
            extra.setVisibility(View.VISIBLE);
        } else {
            extra.setVisibility(View.GONE);
        }

        TextView settings = card.findViewById(R.id.setup_settings);
        if (foreignProfile) {
            settings.setVisibility(View.VISIBLE);
            settings.setOnClickListener(v -> openSettings());
        } else {
            settings.setVisibility(View.GONE);
        }

        card.findViewById(R.id.setup_button).setOnClickListener(v -> startProvisioning());
    }

    private void openSettings() {
        try {
            startActivity(new Intent(android.provider.Settings.ACTION_SETTINGS));
        } catch (Throwable t) {
            toast(R.string.provisioning_failed_body);
        }
    }

    private void showReadyCard() {
        View card = inflateCard(R.layout.view_card_ready);
        card.findViewById(R.id.open_clones_button).setOnClickListener(v -> {
            if (workProfile != null && ProfileManager.openProfileCopy(this, workProfile)) {
                return;
            }
            if (workProfile != null
                    && ProfileManager.launch(this, workProfile, getPackageName())) {
                return;
            }
            toast(R.string.open_clones_hint);
        });
    }

    private void showProfileCard() {
        inflateCard(R.layout.view_card_profile);
    }

    private void showNotice(String title, String body) {
        showNotice(title, body, 0, null);
    }

    private void showNotice(String title, String body, int actionLabel, Runnable action) {
        View card = inflateCard(R.layout.view_card_notice);
        ((TextView) card.findViewById(R.id.notice_title)).setText(title);
        ((TextView) card.findViewById(R.id.notice_body)).setText(body);

        TextView actionView = card.findViewById(R.id.notice_action);
        if (actionLabel != 0 && action != null) {
            actionView.setText(actionLabel);
            actionView.setVisibility(View.VISIBLE);
            actionView.setOnClickListener(v -> action.run());
        } else {
            actionView.setVisibility(View.GONE);
        }
    }

    private SharedPreferences prefs() {
        return getSharedPreferences(PREFS, MODE_PRIVATE);
    }

    private void startProvisioning() {
        prefs().edit().putBoolean(KEY_PROVISIONING, true).apply();
        try {
            startActivityForResult(ProfileManager.provisioningIntent(this), REQ_PROVISION);
        } catch (Throwable t) {
            prefs().edit().putBoolean(KEY_PROVISIONING, false).apply();
            new AlertDialog.Builder(this)
                    .setTitle(R.string.provisioning_failed)
                    .setMessage(R.string.provisioning_failed_body)
                    .setPositiveButton(R.string.close, null)
                    .show();
        }
    }

    @Override
    public void onPrimary(InstalledApp app) {
        if (app == null || app.isMessage()) {
            return;
        }

        if (profileOwner) {
            launchHere(app);
            return;
        }

        if (workProfile == null) {
            refresh();
            if (workProfile == null) {
                toast(R.string.setup_needed);
            }
            return;
        }

        if (inProfile.contains(app.packageName)) {
            launchInWork(app);
        } else {
            sendCloneRequest(app);
        }
    }

    @Override
    public void onRemove(InstalledApp app) {
        if (app == null || app.isMessage()) {
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle(app.label)
                .setMessage(R.string.remove_clone_body)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.action_remove, (dialog, which) -> {
                    Intent intent = new Intent(
                            Intent.ACTION_DELETE, Uri.parse("package:" + app.packageName));
                    intent.putExtra(Intent.EXTRA_RETURN_RESULT, true);
                    try {
                        startActivityForResult(intent, REQ_UNINSTALL);
                    } catch (Throwable t) {
                        toast(R.string.remove_failed);
                    }
                })
                .show();
    }

    private void launchHere(InstalledApp app) {
        Intent launch = getPackageManager().getLaunchIntentForPackage(app.packageName);
        if (launch == null) {
            toast(R.string.cannot_open);
            return;
        }
        try {
            startActivity(launch);
        } catch (Throwable t) {
            toast(R.string.cannot_open);
        }
    }

    private void launchInWork(InstalledApp app) {
        // The profile copy can always start its own apps; going through it is
        // more reliable than asking Android to launch across profiles directly.
        try {
            startActivity(ProfileManager.openRequest(app.packageName));
            return;
        } catch (Throwable ignored) {
            // Fall through to the platform cross-profile launchers.
        }
        if (workProfile != null
                && ProfileManager.launch(this, workProfile, app.packageName)) {
            return;
        }
        toast(R.string.cannot_open);
    }

    private void sendCloneRequest(InstalledApp app) {
        try {
            startActivity(ProfileManager.cloneRequest(this, app));
        } catch (ActivityNotFoundException e) {
            toast(R.string.clone_unavailable);
        } catch (Throwable t) {
            toast(R.string.clone_unavailable);
        }
    }

    private void confirmRemoveProfile() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.remove_profile)
                .setMessage(R.string.remove_profile_body)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.remove_profile_confirm, (dialog, which) -> {
                    try {
                        ProfileManager.dpm(this).wipeData(0);
                        toast(R.string.profile_removed);
                    } catch (Throwable t) {
                        toast(R.string.remove_work_failed);
                    }
                })
                .show();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PROVISION) {
            refresh();
            if (workProfile != null) {
                prefs().edit().putBoolean(KEY_PROVISIONING, false).apply();
            } else if (resultCode != RESULT_OK) {
                prefs().edit().putBoolean(KEY_PROVISIONING, false).apply();
                toast(R.string.provisioning_cancelled);
            }
        } else if (requestCode == REQ_UNINSTALL) {
            refresh();
        }
    }

    private void toast(int res) {
        Toast.makeText(this, res, Toast.LENGTH_LONG).show();
    }
}
