package io.github.nulldrf.bellerophon;

import android.util.Log;

import androidx.annotation.NonNull;

import java.lang.reflect.Executable;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import io.github.libxposed.api.XposedModule;

/**
 * Bellerophon — Modern libxposed API 102 module for Samsung One UI (services.jar).
 *
 * Targets exclusively Samsung Chimera and SLMK (BGSlotManager / CameraKillModeManager)
 * without touching freezer, OOM adjuster, or signal hooks used by Cirno.
 *
 * Supports API 102 hot reload inside system_server after the initial boot.
 */
public class BellerophonModule extends XposedModule {
    private static final String TAG = "Bellerophon";

    // Target SLMK/DHA process slot limits (ActivityManager max_cached_processes = cached + empty)
    private static final int TARGET_CACHED_MAX = 32;
    private static final int TARGET_EMPTY_MAX = 48;

    private volatile ClassLoader systemClassLoader;

    @Override
    public void onModuleLoaded(@NonNull ModuleLoadedParam param) {
        log(Log.INFO, TAG, "Loaded in process=" + param.getProcessName()
                + " framework=" + getFrameworkName()
                + " api=" + getApiVersion());
    }

    @Override
    public void onSystemServerStarting(@NonNull SystemServerStartingParam param) {
        this.systemClassLoader = param.getClassLoader();
        log(Log.INFO, TAG, "onSystemServerStarting: installing Chimera & SLMK hooks");
        installAllHooks(this.systemClassLoader, false);
    }

    @Override
    public boolean onHotReloading(@NonNull HotReloadingParam param) {
        // systemClassLoader is owned by system_server (not the old module ClassLoader),
        // so passing it across generations is safe and preserves access to system classes.
        param.setSavedInstanceState(this.systemClassLoader);
        log(Log.INFO, TAG, "onHotReloading: handing off systemClassLoader to new generation");
        return true;
    }

    @Override
    public void onHotReloaded(@NonNull HotReloadedParam param) {
        Object saved = param.getSavedInstanceState();
        if (saved instanceof ClassLoader) {
            this.systemClassLoader = (ClassLoader) saved;
        }
        if (this.systemClassLoader == null) {
            log(Log.WARN, TAG, "onHotReloaded: systemClassLoader is null, unhooking old hooks");
            for (HookHandle oldHandle : param.getOldHookHandles()) {
                try {
                    oldHandle.unhook();
                } catch (Throwable ignored) {
                }
            }
            return;
        }

        log(Log.INFO, TAG, "onHotReloaded: atomically replacing hooks in system_server");
        Set<Executable> replacedExecutables = installAllHooks(this.systemClassLoader, true);

        // Unhook any old hooks that are no longer present in this generation
        for (HookHandle oldHandle : param.getOldHookHandles()) {
            try {
                if (!replacedExecutables.contains(oldHandle.getExecutable())) {
                    oldHandle.unhook();
                }
            } catch (Throwable ignored) {
            }
        }

        // Apply updated BGSlotManager limits immediately to the live system_server instance
        applyBgSlotLimitsNow(this.systemClassLoader);
    }

    private Set<Executable> installAllHooks(ClassLoader cl, boolean isHotReload) {
        Set<Executable> hooked = new HashSet<>();

        // 1. Chimera: Disable aggressive & conservative policy kills
        hookChimeraExecutePolicy(cl, "com.android.server.chimera.AggressivePolicyHandler",
                "chimera_aggressive_exec", hooked);
        hookChimeraExecutePolicy(cl, "com.android.server.chimera.ConservativePolicyHandler",
                "chimera_conservative_exec", hooked);

        // 2. Chimera: Disable QuickReclaim pre-kills (Camera / Big Games) & Doze idle kills
        try {
            Class<?> policyHandlerClass = cl.loadClass("com.android.server.chimera.PolicyHandler");

            Method quickKill = policyHandlerClass.getDeclaredMethod(
                    "quickKill", List.class, String.class, long.class, boolean.class);
            hook(quickKill)
                    .setId("chimera_quick_kill")
                    .setExceptionMode(ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        log(Log.DEBUG, TAG, "Blocked Chimera quickKill for " + chain.getArg(1));
                        return null;
                    });
            hooked.add(quickKill);

            Method onDeviceIdle = policyHandlerClass.getDeclaredMethod("onDeviceIdle");
            hook(onDeviceIdle)
                    .setId("chimera_device_idle")
                    .setExceptionMode(ExceptionMode.PROTECTIVE)
                    .intercept(chain -> null);
            hooked.add(onDeviceIdle);

            log(Log.INFO, TAG, "Hooked Chimera PolicyHandler (quickKill + onDeviceIdle)");
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "Failed to hook Chimera PolicyHandler", t);
        }

        // 3. SLMK / BGSlotManager: Raise cached & empty slot limits and block Camera/HighRes shrink
        try {
            Class<?> bgSlotClass = cl.loadClass("com.android.server.bgslotmanager.BGSlotManager");

            Field originCachedMaxField = bgSlotClass.getDeclaredField("originCachedMax");
            originCachedMaxField.setAccessible(true);
            Field originEmptyMaxField = bgSlotClass.getDeclaredField("originEmptyMax");
            originEmptyMaxField.setAccessible(true);
            Field bgSlotStateField = bgSlotClass.getDeclaredField("BGSlotState");
            bgSlotStateField.setAccessible(true);

            Method changeBGSlot = bgSlotClass.getDeclaredMethod("changeBGSlot");
            hook(changeBGSlot)
                    .setId("slmk_change_bg_slot")
                    .setExceptionMode(ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        Object self = chain.getThisObject();
                        if (self != null) {
                            originCachedMaxField.setInt(self, TARGET_CACHED_MAX);
                            originEmptyMaxField.setInt(self, TARGET_EMPTY_MAX);
                            bgSlotStateField.setInt(self, 0);
                        }
                        return chain.proceed();
                    });
            hooked.add(changeBGSlot);

            hookNoOp(bgSlotClass, "setCameraBGSlot", "slmk_camera_bg_slot", hooked);
            hookNoOp(bgSlotClass, "setHighResBGSlot", "slmk_highres_bg_slot", hooked);

            log(Log.INFO, TAG, "Hooked BGSlotManager (cachedMax=" + TARGET_CACHED_MAX
                    + ", emptyMax=" + TARGET_EMPTY_MAX + ", hotReload=" + isHotReload + ")");
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "Failed to hook BGSlotManager", t);
        }

        // 4. SLMK / CameraKillModeManager: Disable LMKD camera kill boost (opcode 13) & bg reduction
        try {
            Class<?> camKillClass = cl.loadClass("com.android.server.bgslotmanager.CameraKillModeManager");

            Method doLmkdCam = camKillClass.getDeclaredMethod("doLmkdCameraKillMode", int.class, String.class);
            hook(doLmkdCam)
                    .setId("slmk_cam_lmkd_boost")
                    .setExceptionMode(ExceptionMode.PROTECTIVE)
                    .intercept(chain -> null);
            hooked.add(doLmkdCam);

            Method doReduceBg = camKillClass.getDeclaredMethod("doReduceBackgroundCached", int.class, String.class);
            hook(doReduceBg)
                    .setId("slmk_cam_reduce_bg")
                    .setExceptionMode(ExceptionMode.PROTECTIVE)
                    .intercept(chain -> null);
            hooked.add(doReduceBg);

            log(Log.INFO, TAG, "Hooked CameraKillModeManager (disabled LMKD camera kill boost)");
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "Failed to hook CameraKillModeManager", t);
        }

        return hooked;
    }

    private void hookChimeraExecutePolicy(ClassLoader cl, String className, String id, Set<Executable> hooked) {
        try {
            Class<?> policyClass = cl.loadClass(className);
            Class<?> triggerSourceClass = cl.loadClass("com.android.server.chimera.ChimeraCommonUtil$TriggerSource");
            Method executePolicy = policyClass.getDeclaredMethod("executePolicy", triggerSourceClass, int.class);
            hook(executePolicy)
                    .setId(id)
                    .setExceptionMode(ExceptionMode.PROTECTIVE)
                    .intercept(chain -> 0);
            hooked.add(executePolicy);
            log(Log.INFO, TAG, "Hooked " + className + ".executePolicy");
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "Failed to hook " + className + ".executePolicy", t);
        }
    }

    private void hookNoOp(Class<?> clazz, String methodName, String id, Set<Executable> hooked) {
        try {
            Method m = clazz.getDeclaredMethod(methodName);
            hook(m)
                    .setId(id)
                    .setExceptionMode(ExceptionMode.PROTECTIVE)
                    .intercept(chain -> null);
            hooked.add(m);
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "Failed to hook " + clazz.getSimpleName() + "." + methodName, t);
        }
    }

    private void applyBgSlotLimitsNow(ClassLoader cl) {
        try {
            Class<?> dhaClass = cl.loadClass("com.android.server.am.DynamicHiddenApp");
            Object dha = dhaClass.getDeclaredMethod("getInstance").invoke(null);
            if (dha == null) {
                return;
            }
            Object bgSlot = dhaClass.getDeclaredMethod("getBGSlotManagerInstance").invoke(dha);
            if (bgSlot == null) {
                return;
            }
            Method changeBGSlot = bgSlot.getClass().getDeclaredMethod("changeBGSlot");
            getInvoker(changeBGSlot).invoke(bgSlot);
            log(Log.INFO, TAG, "Re-applied BGSlotManager limits live after hot reload");
        } catch (Throwable t) {
            log(Log.WARN, TAG, "Could not live-apply BGSlotManager limits on hot reload", t);
        }
    }
}
