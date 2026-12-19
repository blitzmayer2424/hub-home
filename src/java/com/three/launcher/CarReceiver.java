package com.three.launcher;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Ignition on/off ("zhonghong.accon"/"zhonghong.accoff", sent by ATOTO's own software), boot, and the day/night brightness alarm. */
public class CarReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        String a = i == null ? null : i.getAction();
        if (a == null) return;
        if ("zhonghong.accoff".equals(a)) { Aa.accOff(c); return; }                // AA goodbye (Car tab switch, off by default)
        if ("zhonghong.accon".equals(a) || Intent.ACTION_BOOT_COMPLETED.equals(a)) Kbd.restore(c);   // keep Hub Keyboard selected
        if (Car.ACTION_BRIGHT.equals(a)) Car.applyBrightness(c);
        else if ("zhonghong.accon".equals(a) || Intent.ACTION_BOOT_COMPLETED.equals(a)) {
            Car.onWake(c);
            Aa.accOn(c, Intent.ACTION_BOOT_COMPLETED.equals(a));                    // only undoes our own goodbye, same HUR process only
        }
    }
}
