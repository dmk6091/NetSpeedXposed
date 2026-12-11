package com.dmk.ostweaks;

import android.os.IBinder;

import java.lang.reflect.Method;

/**
 * Run as root through app_process (started by DataSimTile):
 *   CLASSPATH=<this apk> app_process / com.dmk.ostweaks.DataSimTool <subId>
 * Sets the default data subscription through the system's ISub service, the same call
 * Settings makes when you pick a data SIM. Prints "ok" or the error.
 */
public final class DataSimTool {
    public static void main(String[] args) {
        try {
            int sub = Integer.parseInt(args[0]);
            Class<?> sm = Class.forName("android.os.ServiceManager");
            IBinder b = (IBinder) sm.getMethod("getService", String.class).invoke(null, "isub");
            Object isub = Class.forName("com.android.internal.telephony.ISub$Stub")
                    .getMethod("asInterface", IBinder.class).invoke(null, b);
            Method set = null;
            for (Method m : isub.getClass().getMethods()) {
                if (m.getName().equals("setDefaultDataSubId") && m.getParameterTypes().length == 1) set = m;
            }
            if (set == null) { System.out.println("no setDefaultDataSubId"); return; }
            set.invoke(isub, sub);
            System.out.println("ok");
        } catch (Throwable t) {
            Throwable c = t.getCause() != null ? t.getCause() : t;
            System.out.println("error " + c);
        }
    }
}
