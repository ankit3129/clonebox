package io.clonebox;

import android.app.admin.DeviceAdminReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * The admin component Android needs before it will let CloneBox own a work profile.
 * It requests no device-wide policies; see res/xml/device_admin.xml.
 */
public class CloneAdminReceiver extends DeviceAdminReceiver {

    @Override
    public void onProfileProvisioningComplete(Context context, Intent intent) {
        super.onProfileProvisioningComplete(context, intent);
        // On Android 8+ the system uses FinalizeActivity instead. Calling this is
        // harmless and covers devices that still deliver the broadcast.
        ProfileManager.ensureProfileSetUp(context);
    }
}
