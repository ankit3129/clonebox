package io.clonebox;

import android.app.Activity;
import android.os.Bundle;

/**
 * Android launches this inside the new work profile when provisioning succeeds,
 * and keeps the setup UI on screen until it finishes. That makes it the right
 * place to configure the profile-owner copy of CloneBox exactly once.
 */
public class FinalizeActivity extends Activity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ProfileManager.ensureProfileSetUp(this);
        finish();
    }
}
