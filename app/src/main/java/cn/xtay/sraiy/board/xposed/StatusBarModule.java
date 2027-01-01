package cn.xtay.sraiy.board.xposed;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.Build;
import android.util.Log;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModule;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

/**
 * Modern libxposed API 102 module entry.
 * Scope: com.android.systemui + cn.xtay.sraiy.
 *
 * SystemUI process:
 *   hooks ColorOS 16/17 PhoneStatusBarView.onFinishInflate and injects a transparent
 *   child View drawing partner status text immediately left of the camera cutout.
 *
 * Sraiy process (without modifying Sraiy):
 *   observes Sraiy's outgoing status broadcasts (ACTION_STATUS_UPDATE / RESP_STATUS)
 *   and forwards them straight to the SystemUI hook receiver. This removes any
 *   dependency on the board App process staying alive/receiving background broadcasts.
 *   It only observes broadcasts already sent by Sraiy; no Sraiy credentials/MQTT are touched.
 */
public final class StatusBarModule extends XposedModule {
    private static final String TAG = "SraiyStatusBar";
    private static final String SYSTEM_UI = "com.android.systemui";
    private static final String SRAIY_PACKAGE = "cn.xtay.sraiy";
    private static final String BOARD_PACKAGE = "cn.xtay.sraiy.board";
    private static final String ACTION_STATUS_PUSH = "cn.xtay.sraiy.board.STATUS_PUSH";
    private static final String ACTION_REQ_PUSH = "cn.xtay.sraiy.board.REQ_PUSH";
    private static final String ACTION_STATUS_UPDATE = "cn.xtay.sraiy.ACTION_STATUS_UPDATE";
    private static final String ACTION_RESP_STATUS = "cn.xtay.sraiy.api.RESP_STATUS";
    private static final String ACTION_REQ_STATUS = "cn.xtay.sraiy.api.REQ_STATUS";

    private boolean isSystemUi = false;
    private boolean isSraiy = false;
    private boolean sysUiInitialized = false;
    private boolean sraiyInitialized = false;

    static volatile String latestJson = "";
    static volatile boolean latestOnline = true;
    static volatile long latestUpdate = 0L;
    private static volatile CameraLeftStatusView currentView;
    private static volatile boolean receiverRegistered = false;
    private static volatile long lastForwardAt = 0L;
    private static volatile int lastForwardHash = 0;

    private static final BroadcastReceiver PUSH_RECEIVER = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (intent == null || !ACTION_STATUS_PUSH.equals(intent.getAction())) return;
            String json = intent.getStringExtra("status_json");
            if (json == null || json.isEmpty() || json.length() > 12000) return;
            boolean online = intent.getBooleanExtra("is_online", true);
            long ts = intent.getLongExtra("last_update", 0L);
            latestJson = json;
            latestOnline = online;
            latestUpdate = ts;
            CameraLeftStatusView v = currentView;
            if (v != null) {
                try { v.post(() -> { try { v.updateStatus(json, online, ts); } catch (Throwable ignored) { } }); } catch (Throwable ignored) { }
            }
        }
    };

    @Override public void onModuleLoaded(ModuleLoadedParam param) {
        try {
            String proc = param.getProcessName();
            boolean systemServer = param.isSystemServer();
            isSystemUi = !systemServer && SYSTEM_UI.equals(proc);
            isSraiy = !systemServer && SRAIY_PACKAGE.equals(proc);
            Log.i(TAG, "module loaded in " + proc + " systemUi=" + isSystemUi + " sraiy=" + isSraiy);
        } catch (Throwable t) {
            isSystemUi = false; isSraiy = false;
        }
    }

    @Override public void onPackageReady(PackageReadyParam param) {
        try {
            if (param == null || !param.isFirstPackage()) return;
            String pkg = param.getPackageName();
            if (isSystemUi && !sysUiInitialized && SYSTEM_UI.equals(pkg)) {
                sysUiInitialized = true;
                installSystemUiHook(param.getClassLoader());
            } else if (isSraiy && !sraiyInitialized && SRAIY_PACKAGE.equals(pkg)) {
                sraiyInitialized = true;
                installSraiyBridge(param.getClassLoader());
            }
        } catch (Throwable t) {
            Log.w(TAG, "onPackageReady error: " + t);
        }
    }

    // ==================== SystemUI hook ====================

    private void installSystemUiHook(ClassLoader loader) {
        try {
            Class<?> bar = Class.forName("com.android.systemui.statusbar.phone.PhoneStatusBarView", false, loader);
            Method finish = findMethod(bar, "onFinishInflate");
            if (finish == null) {
                Log.w(TAG, "PhoneStatusBarView.onFinishInflate not found");
                return;
            }
            finish.setAccessible(true);
            hook(finish).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(chain -> {
                Object result = chain.proceed();
                try {
                    Object self = chain.getThisObject();
                    if (self instanceof ViewGroup) attachToBar((ViewGroup) self);
                } catch (Throwable t) {
                    Log.w(TAG, "attach failed: " + t);
                }
                return result;
            });
            Log.i(TAG, "PhoneStatusBarView hook installed");
            installAppearanceHooks(loader);
        } catch (Throwable t) {
            Log.e(TAG, "SystemUI hook install failed", t);
        }
    }

    /** Event-driven appearance sync hooks: no polling loop, only react to real SystemUI view changes. */
    private void installAppearanceHooks(ClassLoader loader) {
        int count = 0;
        try {
            Class<?> viewCls = Class.forName("android.view.View", false, loader);
            count += hookAppearanceMethod(viewCls.getDeclaredMethod("setVisibility", int.class));
            count += hookAppearanceMethod(viewCls.getDeclaredMethod("setAlpha", float.class));
        } catch (Throwable t) { Log.w(TAG, "View appearance hooks unavailable: " + t); }
        try {
            Class<?> tvCls = Class.forName("android.widget.TextView", false, loader);
            count += hookAppearanceMethod(tvCls.getDeclaredMethod("setTextColor", int.class));
            try {
                count += hookAppearanceMethod(tvCls.getDeclaredMethod("setTextColor", android.content.res.ColorStateList.class));
            } catch (Throwable ignored) { }
        } catch (Throwable t) { Log.w(TAG, "TextView color hooks unavailable: " + t); }
        Log.i(TAG, "appearance sync hooks installed=" + count);
    }

    private int hookAppearanceMethod(Method m) {
        try {
            m.setAccessible(true);
            hook(m).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(chain -> {
                Object result = chain.proceed();
                try {
                    CameraLeftStatusView v = currentView;
                    if (v != null && chain.getThisObject() != v) v.requestSync();
                } catch (Throwable ignored) { }
                return result;
            });
            return 1;
        } catch (Throwable t) {
            Log.w(TAG, "appearance hook failed: " + m + " " + t);
            return 0;
        }
    }

    private static Method findMethod(Class<?> type, String name) {
        for (Class<?> k = type; k != null; k = k.getSuperclass()) {
            try {
                return k.getDeclaredMethod(name);
            } catch (NoSuchMethodException ignored) { }
        }
        return null;
    }

    private static void attachToBar(ViewGroup bar) {
        if (bar == null) return;
        try {
            if (bar.findViewWithTag("sraiy_camera_left_status") != null) return;
            Context ctx = bar.getContext().getApplicationContext();
            registerPushReceiver(ctx);
            CameraLeftStatusView view = new CameraLeftStatusView(bar.getContext());
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            try {
                bar.addView(view, lp);
            } catch (Throwable first) {
                bar.addView(view, new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            }
            currentView = view;
            String json = latestJson;
            if (json != null && !json.isEmpty()) view.updateStatus(json, latestOnline, latestUpdate);
            Log.i(TAG, "camera-left status view attached to " + bar.getClass().getName());
            requestSraiyStatus(ctx);
            requestBoardPush(ctx);
        } catch (Throwable t) {
            Log.w(TAG, "attachToBar error: " + t);
        }
    }

    private static synchronized void registerPushReceiver(Context ctx) {
        if (receiverRegistered || ctx == null) return;
        try {
            IntentFilter f = new IntentFilter(ACTION_STATUS_PUSH);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ctx.registerReceiver(PUSH_RECEIVER, f, Context.RECEIVER_EXPORTED);
            } else {
                ctx.registerReceiver(PUSH_RECEIVER, f);
            }
            receiverRegistered = true;
            Log.i(TAG, "SystemUI push receiver registered");
        } catch (Throwable t) {
            Log.w(TAG, "register receiver error: " + t);
        }
    }

    private static void requestSraiyStatus(Context ctx) {
        try {
            Intent req = new Intent(ACTION_REQ_STATUS);
            req.setPackage(SRAIY_PACKAGE);
            ctx.sendBroadcast(req);
        } catch (Throwable t) {
            Log.w(TAG, "request Sraiy status error: " + t);
        }
    }

    private static void requestBoardPush(Context ctx) {
        try {
            Intent req = new Intent(ACTION_REQ_PUSH);
            req.setPackage(BOARD_PACKAGE);
            ctx.sendBroadcast(req);
        } catch (Throwable t) {
            Log.w(TAG, "request board push error: " + t);
        }
    }

    // ==================== Sraiy process bridge (zero Sraiy modification) ====================

    private void installSraiyBridge(ClassLoader loader) {
        int count = 0;
        try {
            // Hook both ContextWrapper (virtual calls on Application/Receiver contexts) and ContextImpl (base implementation).
            String[] classes = new String[]{"android.content.ContextWrapper", "android.content.ContextImpl"};
            for (String cn : classes) {
                Class<?> cls;
                try { cls = Class.forName(cn, false, loader); } catch (Throwable t) { continue; }
                for (Method m : cls.getDeclaredMethods()) {
                    if (!"sendBroadcast".equals(m.getName())) continue;
                    Class<?>[] pts = m.getParameterTypes();
                    if (pts.length == 0 || pts[0] != Intent.class) continue;
                    if (Modifier.isAbstract(m.getModifiers()) || Modifier.isNative(m.getModifiers())) continue;
                    try {
                        m.setAccessible(true);
                        hook(m).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(chain -> {
                            Object result = chain.proceed();
                            try {
                                Object self = chain.getThisObject();
                                Object arg = chain.getArg(0);
                                if (self instanceof Context && arg instanceof Intent) {
                                    forwardSraiyBroadcast((Context) self, (Intent) arg);
                                }
                            } catch (Throwable ignored) { }
                            return result;
                        });
                        count++;
                    } catch (Throwable t) {
                        Log.w(TAG, "hook " + cn + "." + m.getName() + " failed: " + t);
                    }
                }
            }
            Log.i(TAG, "Sraiy broadcast bridge installed, hooks=" + count);
            installCompanionPartnerFix(loader);
        } catch (Throwable t) {
            Log.e(TAG, "Sraiy bridge install failed", t);
        }
    }

    /**
     * 2.4.x Sraiy's CompanionApiReceiver still reads partner id from prefs key
     * "bound_status_cache"/"bounded_device_id", but Sraiy 2.4.0+ no longer writes that
     * legacy cache key (it uses CredentialStore.partnerId). Without this sync,
     * CMD_HEART / CMD_LOCATION return early because partnerId is empty.
     * This hook only fills the missing legacy pref from Sraiy's own CredentialStore;
     * no Sraiy APK change, no credential is logged or sent anywhere.
     */
    private void installCompanionPartnerFix(ClassLoader loader) {
        try {
            Class<?> cls = Class.forName("cn.xtay.sraiy.api.CompanionApiReceiver", false, loader);
            Method onReceive = cls.getDeclaredMethod("onReceive", Context.class, Intent.class);
            onReceive.setAccessible(true);
            hook(onReceive).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(chain -> {
                try {
                    Object c = chain.getArg(0);
                    if (c instanceof Context) syncCompanionPartnerPref((Context) c, loader);
                } catch (Throwable t) {
                    Log.w(TAG, "sync companion partner pref failed: " + t);
                }
                return chain.proceed();
            });
            Log.i(TAG, "CompanionApiReceiver partner pref sync hook installed");
        } catch (Throwable t) {
            Log.w(TAG, "CompanionApiReceiver hook unavailable: " + t);
        }
    }

    private static void syncCompanionPartnerPref(Context ctx, ClassLoader loader) {
        try {
            Context app = ctx.getApplicationContext();
            if (app == null) app = ctx;
            Class<?> credStore = Class.forName("cn.xtay.sraiy.net.CredentialStore", false, loader);
            Object instance = credStore.getField("INSTANCE").get(null);
            Method load = credStore.getMethod("load", Context.class);
            Object cred = load.invoke(instance, app);
            if (cred == null) return;
            Object pidObj = cred.getClass().getMethod("getPartnerId").invoke(cred);
            if (!(pidObj instanceof String)) return;
            String partner = ((String) pidObj).trim();
            if (partner.isEmpty()) return;
            SharedPreferences prefs = app.getSharedPreferences("bound_status_cache", Context.MODE_PRIVATE);
            String old = prefs.getString("bounded_device_id", "");
            if (!partner.equals(old)) {
                prefs.edit().putString("bounded_device_id", partner).apply();
                Log.i(TAG, "synced bounded_device_id for companion API");
            }
        } catch (Throwable t) {
            Log.w(TAG, "syncCompanionPartnerPref error: " + t);
        }
    }

    private static void forwardSraiyBroadcast(Context ctx, Intent intent) {
        try {
            if (ctx == null || intent == null) return;
            String action = intent.getAction();
            if (!ACTION_STATUS_UPDATE.equals(action) && !ACTION_RESP_STATUS.equals(action)) return;
            // Only the copy sent to Sraiy's own package (or an implicit broadcast) is forwarded; board-targeted copy is ignored.
            String pkg = intent.getPackage();
            if (pkg != null && !SRAIY_PACKAGE.equals(pkg)) return;
            String json = ACTION_STATUS_UPDATE.equals(action) ? intent.getStringExtra("status_json") : intent.getStringExtra("data");
            if (json == null || json.isEmpty() || json.length() > 12000) return;
            boolean online = intent.getBooleanExtra("is_online", true);
            long ts = intent.getLongExtra("last_update", 0L);
            int hash = (action + "|" + json).hashCode();
            long now = System.currentTimeMillis();
            if (hash == lastForwardHash && now - lastForwardAt < 250L) return;
            lastForwardHash = hash;
            lastForwardAt = now;
            Intent out = new Intent(ACTION_STATUS_PUSH);
            out.setPackage(SYSTEM_UI);
            out.putExtra("status_json", json);
            out.putExtra("is_online", online);
            out.putExtra("last_update", ts);
            ctx.sendBroadcast(out);
            Log.d(TAG, "forwarded " + action + " to SystemUI");
        } catch (Throwable t) {
            Log.w(TAG, "forwardSraiyBroadcast error: " + t);
        }
    }
}