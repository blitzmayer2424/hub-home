package com.three.launcher;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Ignition on ("zhonghong.accon", sent by ATOTO's own software), boot, and the day/night brightness alarm. */
public class CarReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        String a = i == null ? null : i.getAction();
        if (a == null) return;
        if ("zhonghong.accon".equals(a) || Intent.ACTION_BOOT_COMPLETED.equals(a)) Kbd.restore(c);   // keep Hub Keyboard selected
        if (Car.ACTION_BRIGHT.equals(a)) Car.applyBrightness(c);
        else if ("zhonghong.accon".equals(a) || Intent.ACTION_BOOT_COMPLETED.equals(a)) Car.onWake(c);
    }
}
