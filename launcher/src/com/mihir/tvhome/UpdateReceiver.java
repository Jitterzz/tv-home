package com.mihir.tvhome;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.widget.Toast;

/**
 * Hears how an update from the TV went. When Android wants the person to confirm, it opens Android's own install
 * screen (allowed: this app is the home screen). When the update doesn't install, it says why and Home's Update
 * pill offers it again. On success Android restarts Home on the new version, so there's nothing to do.
 */
public class UpdateReceiver extends BroadcastReceiver {
    interface Listener { void onUpdateFailed(String why, boolean cancelled); }

    /** Home, while it's open. */
    static volatile Listener listener;

    @Override
    @SuppressWarnings("deprecation")
    public void onReceive(Context context, Intent intent) {
        int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        if (status == PackageInstaller.STATUS_SUCCESS) return;
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
            if (confirm != null) {
                confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                try {
                    context.startActivity(confirm);
                    return;
                } catch (RuntimeException ignored) { }
            }
            fail(context, "Android didn't show its install screen. Try the update again.", false);
        } else if (status == PackageInstaller.STATUS_FAILURE_ABORTED) {
            fail(context, "Update cancelled", true);
        } else if (status == PackageInstaller.STATUS_FAILURE_CONFLICT) {
            fail(context, "This update is signed with a different key, so it can't install over this one. "
                    + "Run TV-KIT.bat on the PC once; updates from the TV work after that.", false);
        } else if (status == PackageInstaller.STATUS_FAILURE_STORAGE) {
            fail(context, "Not enough space on the TV for the update", false);
        } else {
            String msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
            fail(context, "The update didn't install" + (msg == null || msg.isEmpty() ? "" : ": " + msg), false);
        }
    }

    private static void fail(Context context, String why, boolean cancelled) {
        Toast.makeText(context, why, Toast.LENGTH_LONG).show();
        Listener l = listener;
        if (l != null) l.onUpdateFailed(why, cancelled);
    }
}
