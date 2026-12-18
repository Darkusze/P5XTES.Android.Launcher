package dev.allofus.fusioncore.hooks;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.util.Log;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;

public final class ActivityManagerHooks {
    private ActivityManagerHooks() {}

    public static void install(Context fusionContext, Context gameContext)
            throws ReflectiveOperationException {
        Class<?> manager = Class.forName(Build.VERSION.SDK_INT >= 26
                ? "android.app.ActivityManager" : "android.app.ActivityManagerNative");
        Field singletonField = manager.getDeclaredField(Build.VERSION.SDK_INT >= 26
                ? "IActivityManagerSingleton" : "gDefault");
        singletonField.setAccessible(true);
        Object singleton = singletonField.get(null);
        Class<?> singletonClass = Class.forName("android.util.Singleton");
        Method get = singletonClass.getDeclaredMethod("get");
        get.setAccessible(true);
        Object original = get.invoke(singleton);
        Class<?> service = Class.forName("android.app.IActivityManager");
        String hostPackage = fusionContext.getPackageName();
        String gamePackage = gameContext.getPackageName();
        Object proxy = Proxy.newProxyInstance(ActivityManagerHooks.class.getClassLoader(),
                new Class<?>[] {service}, (object, method, args) -> {
                    String name = method.getName();
                    if ((name.equals("getIntentSender") || name.equals("getIntentSenderWithFeature"))
                            && args != null) {
                        boolean cloned = false;
                        if (args.length > 1 && gamePackage.equals(args[1])) {
                            args = args.clone();
                            cloned = true;
                            args[1] = hostPackage;
                            Log.d("ActivityManagerHooks", "PendingIntent owner: " + gamePackage
                                    + " -> " + hostPackage);
                        }
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            int flagsIndex = findIntentSenderFlagsIndex(method);
                            if (flagsIndex >= 0 && flagsIndex < args.length && args[flagsIndex] instanceof Integer flags) {
                                int mutabilityMask = PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_MUTABLE;
                                if ((flags & mutabilityMask) == 0) {
                                    if (!cloned) {
                                        args = args.clone();
                                    }
                                    args[flagsIndex] = flags | PendingIntent.FLAG_IMMUTABLE;
                                    Log.d("ActivityManagerHooks", "Added FLAG_IMMUTABLE to PendingIntent (" + name + ")");
                                }
                            }
                        }
                    }
                    if (name.equals("getHistoricalProcessExitReasons")
                            && args != null && args.length > 0 && gamePackage.equals(args[0])) {
                        args = args.clone();
                        args[0] = hostPackage;
                        Log.d("ActivityManagerHooks", "Process exit history owner: "
                                + gamePackage + " -> " + hostPackage);
                    }
                    try {
                        return method.invoke(original, args);
                    } catch (InvocationTargetException error) {
                        throw error.getCause();
                    }
                });
        Field instance = singletonClass.getDeclaredField("mInstance");
        instance.setAccessible(true);
        instance.set(singleton, proxy);
    }

    /**
     * In IActivityManager.getIntentSender* across Android 12+, the int flags parameter sits
     * directly after (Intent[] intents, String[] resolvedTypes).
     */
    private static int findIntentSenderFlagsIndex(Method method) {
        Class<?>[] paramTypes = method.getParameterTypes();
        for (int i = 0; i + 2 < paramTypes.length; i++) {
            if (paramTypes[i] == Intent[].class && paramTypes[i + 2] == int.class) {
                return i + 2;
            }
        }
        return -1;
    }
}