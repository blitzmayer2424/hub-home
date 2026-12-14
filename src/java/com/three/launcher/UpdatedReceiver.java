package com.three.launcher;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** After Hub Home updates itself, reopen it so the user lands back where they were. */
public class UpdatedReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        if (!Intent.ACTION_MY_PACKAGE_REPLACED.equals(i.getAction())) return;
        Intent open = new Intent(c, MainActivity.class);
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try { c.startActivity(open); } catch (Exception ignored) {}
    }
}
