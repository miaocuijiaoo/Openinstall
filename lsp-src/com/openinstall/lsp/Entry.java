package com.openinstall.lsp;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Binder;
import android.os.Build;
import android.text.TextUtils;
import android.util.SparseArray;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModule;
import io.github.libxposed.api.XposedModuleInterface;

/**
 * InxLocker-style hooks for Openinstall (standalone package com.miaocuijiao.installer).
 *
 * In system_server:
 *   1. ActivityStarter.execute - redirect install / uninstall / CONFIRM_INSTALL
 *      intents to Openinstall's exported activities.
 *   2. PackageInstallerSession.checkUserActionRequirement - sessions created by
 *      Openinstall need no extra system confirmation.
 *   3. PackageInstallerService.setPermissionsResult - let Openinstall approve
 *      sessions that belong to other apps (reached via CONFIRM_INSTALL).
 *   4. OplusPackageInstallInterceptManager bypass for ColorOS.
 *   5. Android 14+ READ_INSTALLED_SESSION_PATHS / resolevedBaseCodePath fix.
 *
 * Log tag: OpeninstallLsp (adb logcat -s OpeninstallLsp).
 */
public final class Entry extends XposedModule {

    private static final String TAG = "OpeninstallLsp";
    private static final String TARGET_PKG = "com.miaocuijiao.installer";

    private static final String PROMPT_ACTIVITY = "com.android.packageinstaller.PromptActivity";
    private static final String CONFIRM_ACTIVITY = "com.android.packageinstaller.ConfirmActivity";
    private static final String UNINSTALL_ACTIVITY = "com.android.packageinstaller.UninstallActivity";

    private static final String ACTION_CONFIRM_INSTALL = "android.content.pm.action.CONFIRM_INSTALL";
    private static final String ACTION_CONFIRM_PERMISSIONS = "android.content.pm.action.CONFIRM_PERMISSIONS";
    private static final String ACTION_CONFIRM_PRE_APPROVAL = "android.content.pm.action.CONFIRM_PRE_APPROVAL";
    private static final String ACTION_INSTALL_PACKAGE = "android.intent.action.INSTALL_PACKAGE";

    private static final boolean INTERCEPT_UNINSTALL = true;
    private static final boolean INTERCEPT_SESSION_INSTALL = true;
    private static final boolean FIX_PERMISSIONS = true;
    private static final boolean BYPASS_COLOROS = true;

    private static final Set<String> SYSTEM_INSTALLER_PKGS = new HashSet<>(Arrays.asList(
            "com.android.packageinstaller",
            "com.google.android.packageinstaller"
    ));

    private static final ThreadLocal<Boolean> FIXING_PERMISSIONS = new ThreadLocal<>();

    @Override
    public void onModuleLoaded(XposedModuleInterface.ModuleLoadedParam param) {
        log("loaded in " + param.getProcessName() + " system=" + param.isSystemServer());
    }

    @Override
    public void onSystemServerStarting(XposedModuleInterface.SystemServerStartingParam param) {
        ClassLoader cl = param.getClassLoader();
        log("system_server starting");
        try {
            hookActivityStarter(cl);
        } catch (Throwable t) {
            log("hookActivityStarter failed", t);
        }
        try {
            hookSession(cl);
        } catch (Throwable t) {
            log("hookSession failed", t);
        }
        try {
            hookSetPermissionsResult(cl);
        } catch (Throwable t) {
            log("hookSetPermissionsResult failed", t);
        }
        try {
            hookPermissionFix(cl);
        } catch (Throwable t) {
            log("hookPermissionFix failed", t);
        }
        try {
            hookColorOs(cl);
        } catch (Throwable t) {
            log("hookColorOs failed", t);
        }
        markReady();
    }

    /** Publishes a readable system property so the app UI can tell whether
     *  this module is actually loaded in system_server. Cleared on reboot. */
    private void markReady() {
        final String key = "sys." + TARGET_PKG + ".lsp.ready";
        try {
            Class<?> sp = Class.forName("android.os.SystemProperties");
            Method set = sp.getMethod("set", String.class, String.class);
            set.invoke(null, key, "1");
            log("marked " + key + "=1");
            return;
        } catch (Throwable t) {
            log("SystemProperties.set failed, trying setprop", t);
        }
        try {
            Runtime.getRuntime().exec(new String[]{"setprop", key, "1"});
        } catch (Throwable t) {
            log("setprop failed", t);
        }
    }

    @Override
    public void onPackageReady(XposedModuleInterface.PackageReadyParam param) {
        if (!param.isFirstPackage()) return;
        ClassLoader cl = param.getClassLoader();
        if (cl == null) cl = Entry.class.getClassLoader();
        log("package ready, hooking app process: " + param.getPackageName());
        try {
            hookAppProcess(cl);
        } catch (Throwable t) {
            log("hookAppProcess failed", t);
        }
    }

    /* ------------------------------------------------------------------ */
    /* ActivityStarter: redirect install / uninstall / session confirms    */
    /* ------------------------------------------------------------------ */

    private void hookActivityStarter(ClassLoader cl) throws Throwable {
        String targetClassName = Build.VERSION.SDK_INT >= 29
                ? "com.android.server.wm.ActivityStarter"
                : "com.android.server.am.ActivityStarter";
        Class<?> targetClass = Class.forName(targetClassName, false, cl);

        if (Build.VERSION.SDK_INT >= 28) {
            Method method = findMethodByNames(targetClass, "execute");
            if (method == null) {
                log("ActivityStarter.execute not found");
                return;
            }
            log("hooking " + method);
            hook(method).setPriority(XposedInterface.PRIORITY_DEFAULT).intercept(chain -> {
                try {
                    Object thisObj = chain.getThisObject();
                    Object request = getField(thisObj, "mRequest");
                    if (request != null) {
                        Field intentField = findField(request.getClass(), "intent");
                        if (intentField != null) {
                            Object value = intentField.get(request);
                            if (value instanceof Intent) {
                                Intent intent = (Intent) value;
                                boolean fromTask = false;
                                try {
                                    Object rt = getField(request, "resultTo");
                                    Object caller = getField(request, "caller");
                                    fromTask = rt != null || caller != null;
                                } catch (Throwable ignored) { }
                                if (redirectIntent(intent, "ActivityStarter.execute", fromTask)) {
                                    intentField.set(request, intent);
                                }
                            }
                        }
                    }
                } catch (Throwable t) {
                    log("ActivityStarter.execute hook error", t);
                }
                return chain.proceed();
            });
        } else {
            Method method = findMethodByNameWithIntent(targetClass, "startActivityMayWait");
            if (method == null) {
                log("ActivityStarter.startActivityMayWait not found");
                return;
            }
            log("hooking " + method);
            hook(method).setPriority(XposedInterface.PRIORITY_DEFAULT).intercept(chain -> {
                try {
                    for (Object arg : chain.getArgs()) {
                        if (arg instanceof Intent) {
                            redirectIntent((Intent) arg, "ActivityStarter.startActivityMayWait");
                        }
                    }
                } catch (Throwable t) {
                    log("startActivityMayWait hook error", t);
                }
                return chain.proceed();
            });
        }
    }

    private void hookAppProcess(ClassLoader cl) {
        try {
            Class<?> cw = Class.forName("android.content.ContextWrapper", false, cl);
            Method start = cw.getDeclaredMethod("startActivity", Intent.class);
            hook(start).setPriority(XposedInterface.PRIORITY_DEFAULT).intercept(chain -> {
                try {
                    Object thisObj = chain.getThisObject();
                    if (thisObj instanceof Context
                            && TARGET_PKG.equals(((Context) thisObj).getPackageName())) {
                        return chain.proceed();
                    }
                    Object arg = chain.getArg(0);
                    if (arg instanceof Intent) redirectIntent((Intent) arg, "ContextWrapper.startActivity");
                } catch (Throwable t) {
                    log("ContextWrapper.startActivity hook error", t);
                }
                return chain.proceed();
            });
        } catch (Throwable t) {
            log("hook ContextWrapper.startActivity failed", t);
        }

        try {
            Class<?> act = Class.forName("android.app.Activity", false, cl);
            Method start = act.getDeclaredMethod("startActivity", Intent.class);
            hook(start).setPriority(XposedInterface.PRIORITY_DEFAULT).intercept(chain -> {
                try {
                    Object thisObj = chain.getThisObject();
                    if (thisObj instanceof Context
                            && TARGET_PKG.equals(((Context) thisObj).getPackageName())) {
                        return chain.proceed();
                    }
                    Object arg = chain.getArg(0);
                    if (arg instanceof Intent) redirectIntent((Intent) arg, "Activity.startActivity");
                } catch (Throwable t) {
                    log("Activity.startActivity hook error", t);
                }
                return chain.proceed();
            });
        } catch (Throwable t) {
            log("hook Activity.startActivity failed", t);
        }

        try {
            Class<?> act = Class.forName("android.app.Activity", false, cl);
            Method start = act.getDeclaredMethod("startActivityForResult",
                    Intent.class, int.class);
            hook(start).setPriority(XposedInterface.PRIORITY_DEFAULT).intercept(chain -> {
                try {
                    Object thisObj = chain.getThisObject();
                    if (thisObj instanceof Context
                            && TARGET_PKG.equals(((Context) thisObj).getPackageName())) {
                        return chain.proceed();
                    }
                    Object arg = chain.getArg(0);
                    if (arg instanceof Intent) redirectIntent((Intent) arg, "Activity.startActivityForResult");
                } catch (Throwable t) {
                    log("Activity.startActivityForResult hook error", t);
                }
                return chain.proceed();
            });
        } catch (Throwable t) {
            log("hook Activity.startActivityForResult failed", t);
        }
    }

    private boolean redirectIntent(Intent intent, String source) {
        return redirectIntent(intent, source, true);
    }

    private boolean redirectIntent(Intent intent, String source, boolean fromTask) {
        try {
            if (intent == null) return false;
            String action = intent.getAction();
            if (action == null) return false;
            if (!isAllowedAction(action)) return false;
            if (isTargetIntent(intent)) return false;

            ComponentName component = intent.getComponent();
            if (component != null
                    && !SYSTEM_INSTALLER_PKGS.contains(component.getPackageName())) {
                return false;
            }
            if ((Intent.ACTION_VIEW.equals(action)
                    || Intent.ACTION_SEND.equals(action)
                    || Intent.ACTION_SEND_MULTIPLE.equals(action))
                    && !isApkIntent(intent)) {
                return false;
            }

            String targetActivity;
            if (Intent.ACTION_DELETE.equals(action)
                    || Intent.ACTION_UNINSTALL_PACKAGE.equals(action)) {
                if (!INTERCEPT_UNINSTALL) return false;
                targetActivity = UNINSTALL_ACTIVITY;
            } else if (ACTION_CONFIRM_INSTALL.equals(action)
                    || ACTION_CONFIRM_PERMISSIONS.equals(action)
                    || ACTION_CONFIRM_PRE_APPROVAL.equals(action)) {
                if (!INTERCEPT_SESSION_INSTALL) return false;
                targetActivity = CONFIRM_ACTIVITY;
            } else {
                targetActivity = PROMPT_ACTIVITY;
            }

            if (component != null
                    && TARGET_PKG.equals(component.getPackageName())
                    && targetActivity.equals(component.getClassName())) {
                return false;
            }

            intent.setComponent(null);
            intent.setPackage(null);
            intent.setComponent(new ComponentName(TARGET_PKG, targetActivity));
            if (fromTask) {
                // The calling app's own intent often carries NEW_TASK / NEW_DOCUMENT
                // (Via, QQ, browsers do). Those flags would put our sheet in a
                // separate task, so it covers the screen instead of floating over
                // the caller. Strip them and launch inside the caller's task.
                intent.setFlags(intent.getFlags()
                        & ~(Intent.FLAG_ACTIVITY_NEW_TASK
                            | Intent.FLAG_ACTIVITY_MULTIPLE_TASK
                            | Intent.FLAG_ACTIVITY_NEW_DOCUMENT
                            | Intent.FLAG_ACTIVITY_CLEAR_TASK
                            | Intent.FLAG_ACTIVITY_TASK_ON_HOME));
                intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP
                        | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } else {
                // No caller task (service/broadcast/notification): need NEW_TASK.
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                        | Intent.FLAG_ACTIVITY_CLEAR_TOP
                        | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            }
            log(source + " redirect " + action + " -> " + targetActivity
                    + " data=" + intent.getData());
            return true;
        } catch (Throwable t) {
            log("redirectIntent failed", t);
            return false;
        }
    }

    private static boolean isAllowedAction(String action) {
        return Intent.ACTION_VIEW.equals(action)
                || ACTION_INSTALL_PACKAGE.equals(action)
                || ACTION_CONFIRM_INSTALL.equals(action)
                || ACTION_CONFIRM_PERMISSIONS.equals(action)
                || ACTION_CONFIRM_PRE_APPROVAL.equals(action)
                || Intent.ACTION_DELETE.equals(action)
                || Intent.ACTION_UNINSTALL_PACKAGE.equals(action)
                || Intent.ACTION_SEND.equals(action)
                || Intent.ACTION_SEND_MULTIPLE.equals(action);
    }

    private static boolean isTargetIntent(Intent intent) {
        ComponentName c = intent.getComponent();
        if (c != null && TARGET_PKG.equals(c.getPackageName())) return true;
        return TARGET_PKG.equals(intent.getPackage());
    }

    private static boolean isApkIntent(Intent intent) {
        String type = intent.getType();
        if ("application/vnd.android.package-archive".equals(type)) return true;
        Uri data = intent.getData();
        if (data != null && isApkUri(data.toString())) return true;
        android.content.ClipData clip = intent.getClipData();
        if (clip != null) {
            for (int i = 0; i < clip.getItemCount(); i++) {
                Uri uri = clip.getItemAt(i).getUri();
                if (uri != null && isApkUri(uri.toString())) return true;
            }
        }
        return false;
    }

    private static boolean isApkUri(String value) {
        if (value == null) return false;
        String s = value.toLowerCase();
        if (!s.startsWith("file://") && !s.startsWith("content://")) return false;
        return s.endsWith(".apk") || s.endsWith(".apks") || s.endsWith(".apk.1");
    }

    /* ------------------------------------------------------------------ */
    /* PackageInstallerSession.checkUserActionRequirement(session, sender) */
    /* ------------------------------------------------------------------ */

    private void hookSession(ClassLoader cl) throws Throwable {
        Class<?> cls = Class.forName("com.android.server.pm.PackageInstallerSession", false, cl);
        Method target = null;
        for (Method m : cls.getDeclaredMethods()) {
            if (!"checkUserActionRequirement".equals(m.getName())) continue;
            Class<?>[] p = m.getParameterTypes();
            if (p.length == 2 && p[0] == cls) {
                target = m;
                break;
            }
        }
        if (target == null) {
            log("checkUserActionRequirement not found");
            return;
        }
        target.setAccessible(true);
        log("hooking " + target);
        hook(target).setPriority(XposedInterface.PRIORITY_DEFAULT).intercept(chain -> {
            Object session = chain.getArg(0);
            if (session != null && isOurInstaller(session)) {
                log("skip confirmation for " + packageOf(session));
                return Boolean.FALSE;
            }
            return chain.proceed();
        });
    }

    private static boolean isOurInstaller(Object session) {
        if (session == null) return false;
        String name = null;
        Object src = findFieldValue(session, "mInstallSource");
        if (src != null) {
            Object n = findFieldValue(src, "mInstallerPackageName");
            if (n instanceof String) name = (String) n;
        }
        if (name == null) {
            Object n = invokeNoArg(session, "getInstallerPackageName");
            if (n instanceof String) name = (String) n;
        }
        if (name == null) {
            Object n = findFieldValue(session, "mOriginalInstallerPackageName");
            if (n instanceof String) name = (String) n;
        }
        if (name == null) {
            Object params = findFieldValue(session, "params");
            if (params != null) {
                Object n = findFieldValue(params, "installerPackageName");
                if (n instanceof String) name = (String) n;
            }
        }
        if (TARGET_PKG.equals(name)) return true;
        Object uid = findFieldValue(session, "mInstallerUid");
        if (uid instanceof Integer && isTargetUid((Integer) uid)) return true;
        return false;
    }

    private static String packageOf(Object session) {
        Object p = findFieldValue(session, "mPackageName");
        return p == null ? "?" : String.valueOf(p);
    }

    /* ------------------------------------------------------------------ */
    /* Let Openinstall approve sessions owned by other apps                */
    /* ------------------------------------------------------------------ */

    private void hookSetPermissionsResult(ClassLoader cl) throws Throwable {
        Class<?> cls = Class.forName("com.android.server.pm.PackageInstallerService", false, cl);
        Method target = findMethod(cls, "setPermissionsResult", int.class, boolean.class);
        if (target == null) {
            log("PackageInstallerService.setPermissionsResult not found");
            return;
        }
        target.setAccessible(true);
        log("hooking " + target);
        hook(target).setPriority(XposedInterface.PRIORITY_DEFAULT).intercept(chain -> {
            try {
                int callingUid = Binder.getCallingUid();
                if (isTargetUid(callingUid)) {
                    int sessionId = ((Number) chain.getArg(0)).intValue();
                    boolean accepted = Boolean.TRUE.equals(chain.getArg(1));
                    Object service = chain.getThisObject();
                    Object sessions = findFieldValue(service, "mSessions");
                    Object session = null;
                    if (sessions instanceof SparseArray) {
                        session = ((SparseArray<?>) sessions).get(sessionId);
                    }
                    if (session != null) {
                        Method approve = findMethod(session.getClass(),
                                "setPermissionsResult", boolean.class);
                        if (approve != null) {
                            approve.setAccessible(true);
                            approve.invoke(session, accepted);
                            log("bypass permission check for session " + sessionId
                                    + " accepted=" + accepted);
                            return null;
                        }
                    }
                    log("session " + sessionId + " not found for approval");
                    return null;
                }
            } catch (Throwable t) {
                log("setPermissionsResult hook error", t);
            }
            return chain.proceed();
        });
    }

    /* ------------------------------------------------------------------ */
    /* Android 14+ session path permission fix (InxLocker fix_permissions) */
    /* ------------------------------------------------------------------ */

    private void hookPermissionFix(ClassLoader cl) throws Throwable {
        if (!FIX_PERMISSIONS) return;
        try {
            Class<?> sessionClass = Class.forName(
                    "com.android.server.pm.PackageInstallerSession", false, cl);
            Method generate = null;
            for (Method m : sessionClass.getDeclaredMethods()) {
                if ("generateInfoInternal".equals(m.getName())) {
                    generate = m;
                    break;
                }
            }
            if (generate != null) {
                generate.setAccessible(true);
                log("hooking " + generate);
                hook(generate).setPriority(XposedInterface.PRIORITY_DEFAULT).intercept(chain -> {
                    Object thisObj = chain.getThisObject();
                    boolean ours = isOurInstaller(thisObj);
                    if (ours) FIXING_PERMISSIONS.set(Boolean.TRUE);
                    Object result;
                    try {
                        result = chain.proceed();
                    } finally {
                        if (ours) FIXING_PERMISSIONS.remove();
                    }
                    if (ours && result != null) {
                        try {
                            Field pathField = findField(result.getClass(), "resolvedBaseCodePath");
                            if (pathField != null) {
                                Object current = pathField.get(result);
                                if (current == null || ((String) current).isEmpty()) {
                                    Object base = findFieldValue(thisObj, "mResolvedBaseFile");
                                    if (base instanceof java.io.File) {
                                        pathField.set(result, ((java.io.File) base).getAbsolutePath());
                                        log("patched resolvedBaseCodePath=" + base);
                                    }
                                }
                            }
                        } catch (Throwable t) {
                            log("generateInfoInternal patch failed", t);
                        }
                    }
                    return result;
                });
            }
        } catch (Throwable t) {
            log("generateInfoInternal hook failed", t);
        }

        try {
            Class<?> ctxImpl = Class.forName("android.app.ContextImpl", false, cl);
            Method check = ctxImpl.getDeclaredMethod("checkCallingOrSelfPermission", String.class);
            check.setAccessible(true);
            log("hooking " + check);
            hook(check).setPriority(XposedInterface.PRIORITY_DEFAULT).intercept(chain -> {
                try {
                    Object perm = chain.getArg(0);
                    if (Boolean.TRUE.equals(FIXING_PERMISSIONS.get())
                            && "android.permission.READ_INSTALLED_SESSION_PATHS".equals(perm)) {
                        return 0;
                    }
                } catch (Throwable ignored) { }
                return chain.proceed();
            });
        } catch (Throwable t) {
            log("ContextImpl permission hook failed", t);
        }
    }

    /* ------------------------------------------------------------------ */
    /* ColorOS install intercept bypass                                    */
    /* ------------------------------------------------------------------ */

    private void hookColorOs(ClassLoader cl) {
        if (!BYPASS_COLOROS) return;
        try {
            Class<?> cls = Class.forName(
                    "com.android.server.pm.OplusPackageInstallInterceptManager", false, cl);
            String[] methods = {
                    "handleForAdbSessionInstaller",
                    "allowInterceptAdbInstallInInstallStage",
                    "allowInterceptSilentInstallerInStallStage"
            };
            for (String name : methods) {
                for (Method m : cls.getDeclaredMethods()) {
                    if (!name.equals(m.getName())) continue;
                    if (m.getReturnType() != boolean.class) continue;
                    m.setAccessible(true);
                    log("hooking ColorOS " + m);
                    hook(m).setPriority(XposedInterface.PRIORITY_DEFAULT).intercept(chain -> {
                        log("bypass ColorOS " + name);
                        return Boolean.FALSE;
                    });
                    break;
                }
            }
        } catch (ClassNotFoundException e) {
            log("OplusPackageInstallInterceptManager not found, skip ColorOS bypass");
        } catch (Throwable t) {
            log("ColorOS bypass hook failed", t);
        }

        // ColorOS AppStartConfirm: only skip the confirmation when the target
        // Activity belongs to Openinstall, leaving confirmations for all other
        // apps intact. A null Pair means 'no confirmation needed'.
        try {
            Class<?> cls = Class.forName(
                    "com.android.server.wm.OplusAppStartConfirmManager", false, cl);
            Method target = null;
            for (Method m : cls.getDeclaredMethods()) {
                if ("checkStartActivityForConfirm".equals(m.getName())) {
                    target = m;
                    break;
                }
            }
            if (target == null) {
                log("OplusAppStartConfirmManager.checkStartActivityForConfirm not found");
                return;
            }
            target.setAccessible(true);
            log("hooking " + target);
            hook(target).setPriority(XposedInterface.PRIORITY_DEFAULT).intercept(chain -> {
                try {
                    boolean ours = false;
                    for (Object arg : chain.getArgs()) {
                        if (arg instanceof android.content.pm.ActivityInfo) {
                            android.content.pm.ActivityInfo ai = (android.content.pm.ActivityInfo) arg;
                            if (ai.applicationInfo != null
                                    && TARGET_PKG.equals(ai.applicationInfo.packageName)) {
                                ours = true;
                                break;
                            }
                        }
                        if (arg instanceof Intent) {
                            Intent in = (Intent) arg;
                            ComponentName cn = in.getComponent();
                            if (cn != null && TARGET_PKG.equals(cn.getPackageName())) {
                                ours = true;
                                break;
                            }
                            if (TARGET_PKG.equals(in.getPackage())) {
                                ours = true;
                                break;
                            }
                        }
                    }
                    if (ours) {
                        log("skip AppStartConfirm for " + TARGET_PKG);
                        return null;
                    }
                } catch (Throwable t) {
                    log("AppStartConfirm target check error", t);
                }
                return chain.proceed();
            });
        } catch (Throwable t) {
            log("AppStartConfirm hook failed", t);
        }
    }

    /* ------------------------------------------------------------------ */
    /* helpers                                                             */
    /* ------------------------------------------------------------------ */

    private static boolean isTargetUid(int uid) {
        if (uid < 0) return false;
        try {
            Context ctx = systemContext();
            if (ctx == null) return false;
            String[] pkgs = ctx.getPackageManager().getPackagesForUid(uid);
            if (pkgs != null) {
                for (String p : pkgs) {
                    if (TARGET_PKG.equals(p)) return true;
                }
            }
        } catch (Throwable ignored) { }
        return false;
    }

    private static Context systemContext() {
        try {
            Class<?> at = Class.forName("android.app.ActivityThread");
            Object thread = at.getMethod("currentActivityThread").invoke(null);
            if (thread == null) return null;
            Object ctx = at.getMethod("getSystemContext").invoke(thread);
            return ctx instanceof Context ? (Context) ctx : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Field findField(Class<?> clazz, String name) {
        Class<?> c = clazz;
        while (c != null) {
            try {
                Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                return f;
            } catch (NoSuchFieldException e) {
                c = c.getSuperclass();
            } catch (Throwable ignored) {
                return null;
            }
        }
        return null;
    }

    private static Object findFieldValue(Object target, String name) {
        if (target == null) return null;
        try {
            Field f = findField(target.getClass(), name);
            return f == null ? null : f.get(target);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Object getField(Object target, String name) {
        return findFieldValue(target, name);
    }

    private static Method findMethod(Class<?> cls, String name, Class<?>... params) {
        try {
            Method m = cls.getDeclaredMethod(name, params);
            m.setAccessible(true);
            return m;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Method findMethodByNames(Class<?> cls, String... names) {
        for (String name : names) {
            for (Method m : cls.getDeclaredMethods()) {
                if (name.equals(m.getName()) && m.getParameterCount() == 0) {
                    m.setAccessible(true);
                    return m;
                }
            }
        }
        return null;
    }

    private static Method findMethodByNameWithIntent(Class<?> cls, String name) {
        for (Method m : cls.getDeclaredMethods()) {
            if (!name.equals(m.getName())) continue;
            for (Class<?> p : m.getParameterTypes()) {
                if (p == Intent.class) {
                    m.setAccessible(true);
                    return m;
                }
            }
        }
        return null;
    }

    private static Object invokeNoArg(Object target, String name) {
        if (target == null) return null;
        try {
            Method m = target.getClass().getMethod(name);
            m.setAccessible(true);
            return m.invoke(target);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private void log(String msg) {
        try {
            log(4, TAG, msg);
        } catch (Throwable ignored) {
            android.util.Log.i(TAG, msg);
        }
    }

    private void log(String msg, Throwable t) {
        try {
            log(4, TAG, msg, t);
        } catch (Throwable ignored) {
            android.util.Log.i(TAG, msg, t);
        }
    }
}
