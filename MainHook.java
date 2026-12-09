package com.smoothanim.mod;

import android.os.Handler;
import android.os.Looper;

import java.lang.reflect.Method;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XSharedPreferences;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * SmoothAnim v3: uygulama açılırken animasyon ile uygulamanın yüklenmesinin
 * aynı anda işlemciyi yarıştırması yüzünden oluşan kasmayı azaltır.
 *
 *  1) (Deneysel, varsayılan KAPALI) Launcher'dan başlatılan uygulamanın asıl açılışı
 *     (realStartActivityLocked) animasyon süresi kadar ertelenir: önce animasyon oynar,
 *     sonra uygulama açılır.
 *  2) system_server: uygulama başlatılırken kısa süreli güç artırma (power boost) ister.
 *  (Eski) Başlangıç penceresini kapatma seçeneği: varsayılan kapalı, animasyonu geciktirir.
 *  3) Opsiyonel: animasyon süre ölçekleri (varsayılan %100 = stok, dokunmaz).
 *  4) Opsiyonel: Launcher arka plan blur'unu kapatır.
 *
 * Her hook ayrı try/catch içinde. LSPosed günlüğünde "SmoothAnim:" satırlarına bak.
 */
public class MainHook implements IXposedHookLoadPackage {

    private static final String MODULE_PKG = "com.smoothanim.mod";
    private static final String PREFS_NAME = "settings";

    private static final String PKG_SYSTEM = "android";
    private static final String PKG_SYSTEMUI = "com.android.systemui";
    private static final String PKG_LAUNCHER = "com.sec.android.app.launcher";

    private static volatile XSharedPreferences prefs;
    private static long lastCheck = 0;

    private static volatile Object powerInternal;
    private static volatile boolean powerLookupFailed = false;
    private static long lastBoost = 0;

    private static XSharedPreferences prefs() {
        XSharedPreferences p = prefs;
        if (p == null) {
            p = new XSharedPreferences(MODULE_PKG, PREFS_NAME);
            p.makeWorldReadable();
            prefs = p;
        } else {
            long now = System.currentTimeMillis();
            if (now - lastCheck > 1000) {
                lastCheck = now;
                if (p.hasFileChanged()) p.reload();
            }
        }
        return p;
    }

    private static boolean enabled() {
        return prefs().getBoolean("enabled", true);
    }

    /** Yüzde (10..100) -> çarpan. 100 = stok. */
    private static float factor(String key) {
        int pct = prefs().getInt(key, 100);
        if (pct < 10) pct = 10;
        if (pct > 100) pct = 100;
        return pct / 100f;
    }

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) {
        final String pkg = lpparam.packageName;
        if (!PKG_SYSTEM.equals(pkg) && !PKG_SYSTEMUI.equals(pkg) && !PKG_LAUNCHER.equals(pkg)) {
            return;
        }
        log("yüklendi: " + pkg);

        if (PKG_SYSTEM.equals(pkg)) {
            hookStartingWindow(lpparam);
            hookDelayedStart(lpparam);
            hookLaunchBoost(lpparam);
            hookWindowManagerScales(lpparam);
        }
        hookValueAnimatorScale(lpparam);

        if (PKG_SYSTEM.equals(pkg) || PKG_LAUNCHER.equals(pkg)) {
            hookAnimationDuration(lpparam);
        }
        if (PKG_LAUNCHER.equals(pkg)) {
            hookBlur(lpparam);
        }
    }

    // ------------------------------------------------------------------ 1
    private void hookStartingWindow(XC_LoadPackage.LoadPackageParam lpparam) {
        try {
            Class<?> ar = XposedHelpers.findClass(
                    "com.android.server.wm.ActivityRecord", lpparam.classLoader);

            XC_MethodHook skip = new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    try {
                        if (!enabled()) return;
                        if (!prefs().getBoolean("kill_starting_window", false)) return;
                        Class<?> rt = ((Method) param.method).getReturnType();
                        if (rt == boolean.class) {
                            param.setResult(false);
                        } else if (rt == void.class) {
                            param.setResult(null);
                        }
                    } catch (Throwable ignored) { }
                }
            };

            int n = 0;
            n += XposedBridge.hookAllMethods(ar, "showStartingWindow", skip).size();
            n += XposedBridge.hookAllMethods(ar, "addStartingWindow", skip).size();
            log("ActivityRecord starting window: " + n + " metod hooklandı"
                    + (n == 0 ? " (BULUNAMADI)" : ""));
        } catch (Throwable t) {
            log("starting window hook BAŞARISIZ: " + t);
        }
    }

    // ------------------------------------------------------------------ 1b
    private static final ThreadLocal<Boolean> IN_DELAYED = new ThreadLocal<Boolean>();
    private static Handler delayHandler;

    private static synchronized Handler handler() {
        if (delayHandler == null) delayHandler = new Handler(Looper.getMainLooper());
        return delayHandler;
    }

    private void hookDelayedStart(XC_LoadPackage.LoadPackageParam lpparam) {
        try {
            Class<?> sup = XposedHelpers.findClass(
                    "com.android.server.wm.ActivityTaskSupervisor", lpparam.classLoader);

            int n = XposedBridge.hookAllMethods(sup, "realStartActivityLocked", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(final MethodHookParam param) {
                    try {
                        if (!enabled()) return;
                        if (!prefs().getBoolean("delay_start", false)) return;
                        if (Boolean.TRUE.equals(IN_DELAYED.get())) return;
                        if (param.args.length < 1 || param.args[0] == null) return;

                        final Object r = param.args[0];
                        String from = (String) XposedHelpers.getObjectField(r, "launchedFromPackage");
                        if (!PKG_LAUNCHER.equals(from)) return; // sadece ana ekrandan açılanlar

                        final Object sv = param.thisObject;
                        final Object service = XposedHelpers.getObjectField(sv, "mService");
                        final Object lock = XposedHelpers.getObjectField(service, "mGlobalLock");
                        final Method m = (Method) param.method;
                        final Object[] args = param.args.clone();

                        int delay = prefs().getInt("delay_ms", 250);
                        if (delay < 50) delay = 50;
                        if (delay > 800) delay = 800;

                        handler().postDelayed(new Runnable() {
                            @Override
                            public void run() {
                                try {
                                    synchronized (lock) {
                                        if (XposedHelpers.getBooleanField(r, "finishing")) return;
                                        IN_DELAYED.set(Boolean.TRUE);
                                        try {
                                            XposedBridge.invokeOriginalMethod(m, sv, args);
                                        } finally {
                                            IN_DELAYED.remove();
                                        }
                                    }
                                } catch (Throwable t) {
                                    log("ertelenmiş başlatma hatası: " + t);
                                }
                            }
                        }, delay);

                        param.setResult(m.getReturnType() == boolean.class ? (Object) Boolean.TRUE : null);
                    } catch (Throwable t) {
                        log("delay_start hatası (orijinal çalışır): " + t);
                    }
                }
            }).size();
            log("realStartActivityLocked erteleme hook: " + n
                    + (n == 0 ? " (BULUNAMADI)" : ""));
        } catch (Throwable t) {
            log("delay_start hook BAŞARISIZ: " + t);
        }
    }

    // ------------------------------------------------------------------ 2
    private void hookLaunchBoost(XC_LoadPackage.LoadPackageParam lpparam) {
        try {
            Class<?> starter = XposedHelpers.findClass(
                    "com.android.server.wm.ActivityStarter", lpparam.classLoader);
            final ClassLoader cl = lpparam.classLoader;

            int n = XposedBridge.hookAllMethods(starter, "execute", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    try {
                        if (!enabled()) return;
                        if (!prefs().getBoolean("launch_boost", true)) return;
                        long now = System.currentTimeMillis();
                        if (now - lastBoost < 300) return;
                        lastBoost = now;
                        boost(cl);
                    } catch (Throwable ignored) { }
                }
            }).size();
            log("ActivityStarter.execute boost hook: " + n
                    + (n == 0 ? " (BULUNAMADI)" : ""));
        } catch (Throwable t) {
            log("launch boost hook BAŞARISIZ: " + t);
        }
    }

    private static void boost(ClassLoader cl) {
        if (powerLookupFailed) return;
        try {
            Object pm = powerInternal;
            if (pm == null) {
                Class<?> ls = XposedHelpers.findClass("com.android.server.LocalServices", cl);
                Class<?> pmi = XposedHelpers.findClass("android.os.PowerManagerInternal", cl);
                pm = XposedHelpers.callStaticMethod(ls, "getService", pmi);
                if (pm == null) {
                    powerLookupFailed = true;
                    log("PowerManagerInternal bulunamadı, boost devre dışı");
                    return;
                }
                powerInternal = pm;
            }
            // Boost.INTERACTION = 0, 800 ms
            XposedHelpers.callMethod(pm, "setPowerBoost", 0, 800);
        } catch (Throwable t) {
            powerLookupFailed = true;
            log("boost çağrısı BAŞARISIZ, devre dışı: " + t);
        }
    }

    // ------------------------------------------------------------------ 3
    private void hookWindowManagerScales(XC_LoadPackage.LoadPackageParam lpparam) {
        try {
            Class<?> wms = XposedHelpers.findClass(
                    "com.android.server.wm.WindowManagerService", lpparam.classLoader);
            XposedBridge.hookAllMethods(wms, "getAnimationScale", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        if (!enabled() || param.args.length < 1) return;
                        Object r = param.getResult();
                        if (!(r instanceof Float)) return;
                        float base = (Float) r;
                        if (base <= 0f) return;
                        int which = (Integer) param.args[0]; // 0 pencere, 1 geçiş, 2 animator
                        String key = which == 0 ? "window_pct"
                                : which == 1 ? "transition_pct" : "animator_pct";
                        float f = factor(key);
                        if (f >= 1f) return;
                        param.setResult(base * f);
                    } catch (Throwable ignored) { }
                }
            });
            log("WMS.getAnimationScale hook OK");
        } catch (Throwable t) {
            log("WMS.getAnimationScale hook BAŞARISIZ: " + t);
        }
    }

    private void hookValueAnimatorScale(XC_LoadPackage.LoadPackageParam lpparam) {
        try {
            XposedHelpers.findAndHookMethod("android.animation.ValueAnimator",
                    lpparam.classLoader, "getDurationScale", new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            try {
                                if (!enabled()) return;
                                Object r = param.getResult();
                                if (!(r instanceof Float)) return;
                                float base = (Float) r;
                                if (base <= 0f) return;
                                float f = factor("animator_pct");
                                if (f >= 1f) return;
                                param.setResult(base * f);
                            } catch (Throwable ignored) { }
                        }
                    });
            log("ValueAnimator.getDurationScale hook OK (" + lpparam.packageName + ")");
        } catch (Throwable t) {
            log("ValueAnimator.getDurationScale hook BAŞARISIZ: " + t);
        }
    }

    private void hookAnimationDuration(XC_LoadPackage.LoadPackageParam lpparam) {
        try {
            XposedHelpers.findAndHookMethod("android.view.animation.Animation",
                    lpparam.classLoader, "getDuration", new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            try {
                                if (!enabled()) return;
                                Object r = param.getResult();
                                if (!(r instanceof Long)) return;
                                long d = (Long) r;
                                if (d <= 0) return;
                                float f = factor("transition_pct");
                                if (f >= 1f) return;
                                param.setResult(Math.max((long) (d * f), 60L));
                            } catch (Throwable ignored) { }
                        }
                    });
            log("Animation.getDuration hook OK (" + lpparam.packageName + ")");
        } catch (Throwable t) {
            log("Animation.getDuration hook BAŞARISIZ: " + t);
        }
    }

    // ------------------------------------------------------------------ 4
    private void hookBlur(XC_LoadPackage.LoadPackageParam lpparam) {
        try {
            Class<?> tx = XposedHelpers.findClass(
                    "android.view.SurfaceControl$Transaction", lpparam.classLoader);
            XposedBridge.hookAllMethods(tx, "setBackgroundBlurRadius", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    try {
                        if (!enabled()) return;
                        if (!prefs().getBoolean("reduce_blur", false)) return;
                        if (param.args.length >= 2 && param.args[1] instanceof Integer) {
                            param.args[1] = 0;
                        }
                    } catch (Throwable ignored) { }
                }
            });
            log("Transaction.setBackgroundBlurRadius hook OK");
        } catch (Throwable t) {
            log("blur hook BAŞARISIZ: " + t);
        }
    }

    private static void log(String s) {
        XposedBridge.log("SmoothAnim: " + s);
    }
}
