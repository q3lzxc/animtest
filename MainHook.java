package com.smoothanim.mod;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XSharedPreferences;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * SmoothAnim: Samsung One UI uygulama aç/kapat animasyonlarını hızlandırır.
 *
 * Yaptıkları:
 *  1) system_server: WindowManagerService.getAnimationScale -> pencere/geçiş/animator ölçeği
 *  2) Launcher + SystemUI + system_server: ValueAnimator.getDurationScale ölçeği
 *  3) Launcher + system_server: Animation.getDuration süresini kısaltır
 *  4) (Opsiyonel) Launcher'da arka plan blur'unu kapatır, geçiş sırasında GPU yükü azalır
 *
 * Her hook ayrı try/catch içinde; One UI sürümünde bulunamayan biri diğerlerini bozmaz.
 * Sonuçlar LSPosed günlüğünde "SmoothAnim:" ön ekiyle görünür.
 */
public class MainHook implements IXposedHookLoadPackage {

    private static final String MODULE_PKG = "com.smoothanim.mod";
    private static final String PREFS_NAME = "settings";

    private static final String PKG_SYSTEM = "android";
    private static final String PKG_SYSTEMUI = "com.android.systemui";
    private static final String PKG_LAUNCHER = "com.sec.android.app.launcher";

    private static volatile XSharedPreferences prefs;
    private static long lastCheck = 0;

    private static XSharedPreferences prefs() {
        XSharedPreferences p = prefs;
        if (p == null) {
            p = new XSharedPreferences(MODULE_PKG, PREFS_NAME);
            p.makeWorldReadable();
            prefs = p;
        } else {
            long now = System.currentTimeMillis();
            // dosya değişikliği kontrolünü en fazla saniyede bir yap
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

    /** Yüzde değeri (10..100) -> çarpan. 70 => animasyon %30 daha kısa. */
    private static float factor(String key) {
        int pct = prefs().getInt(key, 70);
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
                        if (base <= 0f) return; // kullanıcı animasyonları kapatmışsa dokunma
                        int which = (Integer) param.args[0]; // 0 pencere, 1 geçiş, 2 animator
                        String key = which == 0 ? "window_pct"
                                : which == 1 ? "transition_pct" : "animator_pct";
                        param.setResult(base * factor(key));
                    } catch (Throwable ignored) { }
                }
            });
            log("WMS.getAnimationScale hook OK");
        } catch (Throwable t) {
            log("WMS.getAnimationScale hook BAŞARISIZ: " + t);
        }
    }

    // ------------------------------------------------------------------ 2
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
                                param.setResult(base * factor("animator_pct"));
                            } catch (Throwable ignored) { }
                        }
                    });
            log("ValueAnimator.getDurationScale hook OK (" + lpparam.packageName + ")");
        } catch (Throwable t) {
            log("ValueAnimator.getDurationScale hook BAŞARISIZ: " + t);
        }
    }

    // ------------------------------------------------------------------ 3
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
                                long nd = (long) (d * factor("transition_pct"));
                                param.setResult(Math.max(nd, 60L));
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
