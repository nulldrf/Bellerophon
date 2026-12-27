package io.github.nulldrf.bellerophon;

import android.content.SharedPreferences;
import android.util.Log;

import androidx.annotation.NonNull;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import io.github.libxposed.api.XposedModule;

/**
 * Bellerophon — Modern libxposed API 102 module for Samsung One UI (services.jar).
 *
 * Strictly scoped to system_server only; detaches immediately if ever loaded in any
 * other process. Targets exclusively Samsung Chimera and SLMK (BGSlotManager /
 * CameraKillModeManager). Cache freezing compatible: never hooks cgroup/SIGSTOP
 * freezer, CachedAppOptimizer, ProcessList.setOomAdj, or signal dispatch.
 *
 * Supports live RemotePreferences updates and fail-safe API 102 hot reload inside
 * system_server.
 */
public class BellerophonModule extends XposedModule {
    private static final String TAG = "Bellerophon";

    private volatile boolean inSystemServer = false;
    private volatile ClassLoader systemClassLoader;
    private volatile SharedPreferences remotePrefs;
    private SharedPreferences.OnSharedPreferenceChangeListener prefsListener;

    // Preserved stock BGSlotManager values so disabling tuning restores stock limits live
    private volatile int stockCachedMax = -1;
    private volatile int stockEmptyMax = -1;

    // Live cached config (updated instantly via RemotePreferences listener)
    private volatile boolean masterEnabled = Prefs.DEF_MASTER_ENABLED;
    private volatile int chimeraMode = Prefs.DEF_CHIMERA_MODE;
    private volatile int chimeraTargetFreeMb = Prefs.DEF_CHIMERA_TARGET_FREE_MB;
    private volatile int chimeraProtectedCount = Prefs.DEF_CHIMERA_PROTECTED_COUNT;
    private volatile boolean blockQuickReclaim = Prefs.DEF_BLOCK_QUICK_RECLAIM;
    private volatile boolean blockDeviceIdle = Prefs.DEF_BLOCK_DEVICE_IDLE;
    private volatile boolean slmkTuneSlots = Prefs.DEF_SLMK_TUNE_SLOTS;
    private volatile int slmkCachedMax = Prefs.DEF_SLMK_CACHED_MAX;
    private volatile int slmkEmptyMax = Prefs.DEF_SLMK_EMPTY_MAX;
    private volatile boolean slmkBlockSlotShrink = Prefs.DEF_SLMK_BLOCK_SLOT_SHRINK;
    private volatile boolean slmkBlockCamKillBoost = Prefs.DEF_SLMK_BLOCK_CAM_KILL_BOOST;
    private volatile boolean vmLockWatermark = Prefs.DEF_VM_LOCK_WATERMARK;
    private volatile int vmWatermarkScale = Prefs.DEF_VM_WATERMARK_SCALE;
    private volatile boolean vmLockSwappiness = Prefs.DEF_VM_LOCK_SWAPPINESS;
    private volatile int vmSwappiness = Prefs.DEF_VM_SWAPPINESS;

    private static boolean isSystemServerProcess(String processName) {
        return "system_server".equals(processName) || "android".equals(processName);
    }

    @Override
    public void onModuleLoaded(@NonNull ModuleLoadedParam param) {
        String proc = param.getProcessName();
        if (!isSystemServerProcess(proc)) {
            log(Log.WARN, TAG, "Loaded in non-system_server process (" + proc + "); detaching");
            try {
                detach();
            } catch (Throwable ignored) {
            }
            return;
        }
        this.inSystemServer = true;
        log(Log.INFO, TAG, "Loaded in system_server (process=" + proc
                + ", framework=" + getFrameworkName()
                + ", api=" + getApiVersion() + ")");
        initRemotePrefs();
    }

    @Override
    public void onSystemServerStarting(@NonNull SystemServerStartingParam param) {
        this.inSystemServer = true;
        this.systemClassLoader = param.getClassLoader();
        initRemotePrefs();
        log(Log.INFO, TAG, "onSystemServerStarting: installing Chimera & SLMK hooks");
        Set<String> installed = installAllHooks(this.systemClassLoader, false);
        log(Log.INFO, TAG, "onSystemServerStarting: installed " + installed.size() + " hooks");
    }

    @Override
    public boolean onHotReloading(@NonNull HotReloadingParam param) {
        if (!this.inSystemServer || this.systemClassLoader == null) {
            log(Log.WARN, TAG, "onHotReloading: rejecting hot reload (inSystemServer="
                    + this.inSystemServer + ", hasClassLoader=" + (this.systemClassLoader != null) + ")");
            return false;
        }
        try {
            // Unregister module-classloader listener before retiring old generation
            unregisterPrefsListener();
            // Only pass bootstrap / system_server objects (never old module-classloader objects)
            param.setSavedInstanceState(new Object[]{
                    this.systemClassLoader,
                    this.stockCachedMax,
                    this.stockEmptyMax
            });
            log(Log.INFO, TAG, "onHotReloading: state saved, ready to hand off to new generation");
            return true;
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "onHotReloading: failed to prepare state, canceling hot reload", t);
            return false;
        }
    }

    @Override
    public void onHotReloaded(@NonNull HotReloadedParam param) {
        List<HookHandle> oldHandles = param.getOldHookHandles();
        try {
            String proc = param.getProcessName();
            if (!isSystemServerProcess(proc)) {
                log(Log.WARN, TAG, "onHotReloaded in non-system_server process (" + proc + "); cleaning up and detaching");
                unhookAllSafely(oldHandles);
                try {
                    detach();
                } catch (Throwable ignored) {
                }
                return;
            }
            this.inSystemServer = true;

            // 1. Restore saved state from previous generation
            Object saved = param.getSavedInstanceState();
            if (saved instanceof Object[] arr && arr.length >= 3) {
                if (arr[0] instanceof ClassLoader cl) {
                    this.systemClassLoader = cl;
                }
                if (arr[1] instanceof Integer c) {
                    this.stockCachedMax = c;
                }
                if (arr[2] instanceof Integer e) {
                    this.stockEmptyMax = e;
                }
            } else if (saved instanceof ClassLoader cl) {
                this.systemClassLoader = cl;
            }

            // 2. Fallback: recover system_server ClassLoader from an existing hook handle if needed
            if (this.systemClassLoader == null && oldHandles != null) {
                for (HookHandle oldHandle : oldHandles) {
                    try {
                        ClassLoader recovered = oldHandle.getExecutable().getDeclaringClass().getClassLoader();
                        if (recovered != null) {
                            this.systemClassLoader = recovered;
                            log(Log.WARN, TAG, "onHotReloaded: recovered systemClassLoader from old HookHandle");
                            break;
                        }
                    } catch (Throwable ignored) {
                    }
                }
            }

            if (this.systemClassLoader == null) {
                log(Log.ERROR, TAG, "onHotReloaded: unable to obtain systemClassLoader; unhooking old hooks safely");
                unhookAllSafely(oldHandles);
                return;
            }

            // 3. Reconnect RemotePreferences and atomically replace hooks by stable ID
            initRemotePrefs();
            log(Log.INFO, TAG, "onHotReloaded: atomically replacing hooks in system_server");
            Set<String> installedIds = installAllHooks(this.systemClassLoader, true);

            if (installedIds.isEmpty()) {
                log(Log.ERROR, TAG, "onHotReloaded: 0 hooks installed; cleaning up old hooks to avoid stale generation");
                unhookAllSafely(oldHandles);
                return;
            }

            // 4. Unhook any old hooks whose IDs are no longer installed in this generation
            if (oldHandles != null) {
                int cleaned = 0;
                for (HookHandle oldHandle : oldHandles) {
                    try {
                        String oldId = oldHandle.getId();
                        if (oldId == null || !installedIds.contains(oldId)) {
                            oldHandle.unhook();
                            cleaned++;
                        }
                    } catch (Throwable ignored) {
                    }
                }
                log(Log.INFO, TAG, "onHotReloaded: active=" + installedIds.size()
                        + ", retiredStale=" + cleaned);
            }

            // 5. Re-apply live BGSlotManager limits & VM sysctls safely
            applyBgSlotLimitsNow(this.systemClassLoader);
            applyVmSysctlsNow();
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "onHotReloaded: unexpected error, unhooking old handles to protect system_server", t);
            unhookAllSafely(oldHandles);
        }
    }

    private static void unhookAllSafely(List<HookHandle> handles) {
        if (handles == null) {
            return;
        }
        for (HookHandle handle : handles) {
            try {
                handle.unhook();
            } catch (Throwable ignored) {
            }
        }
    }

    private void initRemotePrefs() {
        if (this.remotePrefs != null) {
            return;
        }
        if ((getFrameworkProperties() & PROP_CAP_REMOTE) == 0L) {
            log(Log.WARN, TAG, "Framework does not advertise PROP_CAP_REMOTE; using defaults");
            return;
        }
        try {
            SharedPreferences sp = getRemotePreferences(Prefs.GROUP);
            this.remotePrefs = sp;
            reloadPrefs(sp);
            this.prefsListener = (sharedPreferences, key) -> {
                reloadPrefs(sharedPreferences);
                log(Log.INFO, TAG, "Live config updated (key=" + key + "): master=" + masterEnabled
                        + " chimeraMode=" + chimeraMode
                        + " targetFreeMb=" + chimeraTargetFreeMb
                        + " protectedCount=" + chimeraProtectedCount
                        + " slmkSlots=" + slmkCachedMax + "/" + slmkEmptyMax
                        + " vmWatermark=" + vmLockWatermark + "(" + vmWatermarkScale + ")"
                        + " vmSwappiness=" + vmLockSwappiness + "(" + vmSwappiness + ")");
                if (this.systemClassLoader != null
                        && (key == null
                        || Prefs.KEY_MASTER_ENABLED.equals(key)
                        || Prefs.KEY_SLMK_TUNE_SLOTS.equals(key)
                        || Prefs.KEY_SLMK_CACHED_MAX.equals(key)
                        || Prefs.KEY_SLMK_EMPTY_MAX.equals(key)
                        || Prefs.KEY_SLMK_BLOCK_SLOT_SHRINK.equals(key))) {
                    applyBgSlotLimitsNow(this.systemClassLoader);
                }
                if (key == null
                        || Prefs.KEY_MASTER_ENABLED.equals(key)
                        || Prefs.KEY_VM_LOCK_WATERMARK.equals(key)
                        || Prefs.KEY_VM_WATERMARK_SCALE.equals(key)
                        || Prefs.KEY_VM_LOCK_SWAPPINESS.equals(key)
                        || Prefs.KEY_VM_SWAPPINESS.equals(key)) {
                    applyVmSysctlsNow();
                }
            };
            sp.registerOnSharedPreferenceChangeListener(this.prefsListener);
        } catch (Throwable t) {
            log(Log.WARN, TAG, "RemotePreferences unavailable, using defaults", t);
        }
    }

    private void unregisterPrefsListener() {
        try {
            if (this.remotePrefs != null && this.prefsListener != null) {
                this.remotePrefs.unregisterOnSharedPreferenceChangeListener(this.prefsListener);
            }
        } catch (Throwable ignored) {
        }
        this.prefsListener = null;
        this.remotePrefs = null;
    }

    private void reloadPrefs(SharedPreferences sp) {
        if (sp == null) {
            return;
        }
        this.masterEnabled = sp.getBoolean(Prefs.KEY_MASTER_ENABLED, Prefs.DEF_MASTER_ENABLED);
        this.chimeraMode = sp.getInt(Prefs.KEY_CHIMERA_MODE, Prefs.DEF_CHIMERA_MODE);
        this.chimeraTargetFreeMb = clamp(
                sp.getInt(Prefs.KEY_CHIMERA_TARGET_FREE_MB, Prefs.DEF_CHIMERA_TARGET_FREE_MB),
                Prefs.MIN_CHIMERA_TARGET_FREE_MB, Prefs.MAX_CHIMERA_TARGET_FREE_MB);
        this.chimeraProtectedCount = clamp(
                sp.getInt(Prefs.KEY_CHIMERA_PROTECTED_COUNT, Prefs.DEF_CHIMERA_PROTECTED_COUNT),
                Prefs.MIN_CHIMERA_PROTECTED_COUNT, Prefs.MAX_CHIMERA_PROTECTED_COUNT);
        this.blockQuickReclaim = sp.getBoolean(Prefs.KEY_BLOCK_QUICK_RECLAIM, Prefs.DEF_BLOCK_QUICK_RECLAIM);
        this.blockDeviceIdle = sp.getBoolean(Prefs.KEY_BLOCK_DEVICE_IDLE, Prefs.DEF_BLOCK_DEVICE_IDLE);
        this.slmkTuneSlots = sp.getBoolean(Prefs.KEY_SLMK_TUNE_SLOTS, Prefs.DEF_SLMK_TUNE_SLOTS);
        this.slmkCachedMax = clamp(
                sp.getInt(Prefs.KEY_SLMK_CACHED_MAX, Prefs.DEF_SLMK_CACHED_MAX),
                Prefs.MIN_SLMK_CACHED_MAX, Prefs.MAX_SLMK_CACHED_MAX);
        this.slmkEmptyMax = clamp(
                sp.getInt(Prefs.KEY_SLMK_EMPTY_MAX, Prefs.DEF_SLMK_EMPTY_MAX),
                Prefs.MIN_SLMK_EMPTY_MAX, Prefs.MAX_SLMK_EMPTY_MAX);
        this.slmkBlockSlotShrink = sp.getBoolean(Prefs.KEY_SLMK_BLOCK_SLOT_SHRINK, Prefs.DEF_SLMK_BLOCK_SLOT_SHRINK);
        this.slmkBlockCamKillBoost = sp.getBoolean(Prefs.KEY_SLMK_BLOCK_CAM_KILL_BOOST, Prefs.DEF_SLMK_BLOCK_CAM_KILL_BOOST);
        this.vmLockWatermark = sp.getBoolean(Prefs.KEY_VM_LOCK_WATERMARK, Prefs.DEF_VM_LOCK_WATERMARK);
        this.vmWatermarkScale = clamp(
                sp.getInt(Prefs.KEY_VM_WATERMARK_SCALE, Prefs.DEF_VM_WATERMARK_SCALE),
                Prefs.MIN_VM_WATERMARK_SCALE, Prefs.MAX_VM_WATERMARK_SCALE);
        this.vmLockSwappiness = sp.getBoolean(Prefs.KEY_VM_LOCK_SWAPPINESS, Prefs.DEF_VM_LOCK_SWAPPINESS);
        this.vmSwappiness = clamp(
                sp.getInt(Prefs.KEY_VM_SWAPPINESS, Prefs.DEF_VM_SWAPPINESS),
                Prefs.MIN_VM_SWAPPINESS, Prefs.MAX_VM_SWAPPINESS);
    }

    private static int clamp(int val, int min, int max) {
        return Math.max(min, Math.min(max, val));
    }

    private Set<String> installAllHooks(ClassLoader cl, boolean isHotReload) {
        Set<String> installedIds = new HashSet<>();

        // 1. Chimera Policy Execution (Disable vs Tame vs Stock)
        hookChimeraExecutePolicy(cl, "com.android.server.chimera.AggressivePolicyHandler",
                "chimera_aggressive_exec", installedIds);
        hookChimeraExecutePolicy(cl, "com.android.server.chimera.ConservativePolicyHandler",
                "chimera_conservative_exec", installedIds);

        // 2. Chimera Strategy Tuning (active in Tame mode)
        hookChimeraStrategy(cl, installedIds);

        // 3. Chimera QuickReclaim, DeviceIdle, and PMM Critical kills
        try {
            Class<?> policyHandlerClass = cl.loadClass("com.android.server.chimera.PolicyHandler");

            // Skip pre-opening pidFds on Home press when QuickReclaim blocking is active
            try {
                Method filterQuickReclaim = policyHandlerClass.getDeclaredMethod("filterAppListForQuickReclaim");
                hook(filterQuickReclaim)
                        .setId("chimera_filter_quick_reclaim")
                        .setExceptionMode(ExceptionMode.PROTECTIVE)
                        .intercept(chain -> {
                            if (masterEnabled && blockQuickReclaim) {
                                return null;
                            }
                            return chain.proceed();
                        });
                installedIds.add("chimera_filter_quick_reclaim");
            } catch (Throwable t) {
                log(Log.WARN, TAG, "filterAppListForQuickReclaim not found (skipping)", t);
            }

            Method clearQuickReclaim = null;
            try {
                clearQuickReclaim = policyHandlerClass.getDeclaredMethod("clearQuickReclaimFields");
            } catch (Throwable ignored) {
            }
            final Method clearQuickReclaimMethod = clearQuickReclaim;

            Method quickKill = policyHandlerClass.getDeclaredMethod(
                    "quickKill", List.class, String.class, long.class, boolean.class);
            hook(quickKill)
                    .setId("chimera_quick_kill")
                    .setExceptionMode(ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        if (masterEnabled && blockQuickReclaim) {
                            // Close any already-opened pidFds to prevent fd leaks
                            if (clearQuickReclaimMethod != null && chain.getThisObject() != null) {
                                try {
                                    getInvoker(clearQuickReclaimMethod).invoke(chain.getThisObject());
                                } catch (Throwable ignored) {
                                }
                            }
                            log(Log.DEBUG, TAG, "Blocked Chimera quickKill for " + chain.getArg(1));
                            return null;
                        }
                        return chain.proceed();
                    });
            installedIds.add("chimera_quick_kill");

            Method onDeviceIdle = policyHandlerClass.getDeclaredMethod("onDeviceIdle");
            hook(onDeviceIdle)
                    .setId("chimera_device_idle")
                    .setExceptionMode(ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        if (masterEnabled && blockDeviceIdle) {
                            return null;
                        }
                        return chain.proceed();
                    });
            installedIds.add("chimera_device_idle");

            try {
                Method handlePmmCritical = policyHandlerClass.getDeclaredMethod("handlePMMCritical");
                hook(handlePmmCritical)
                        .setId("chimera_pmm_critical")
                        .setExceptionMode(ExceptionMode.PROTECTIVE)
                        .intercept(chain -> {
                            if (masterEnabled && chimeraMode == Prefs.MODE_CHIMERA_DISABLE) {
                                return null;
                            }
                            return chain.proceed();
                        });
                installedIds.add("chimera_pmm_critical");
            } catch (Throwable t) {
                log(Log.WARN, TAG, "handlePMMCritical not found (skipping)", t);
            }

            log(Log.INFO, TAG, "Hooked Chimera PolicyHandler");
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "Failed to hook Chimera PolicyHandler", t);
        }

        // 4. SLMK / BGSlotManager (tunable cached & empty slots + clean restore + block shrink)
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
                            if (stockCachedMax < 0) {
                                stockCachedMax = originCachedMaxField.getInt(self);
                                stockEmptyMax = originEmptyMaxField.getInt(self);
                            }
                            if (masterEnabled && slmkTuneSlots) {
                                originCachedMaxField.setInt(self, slmkCachedMax);
                                originEmptyMaxField.setInt(self, slmkEmptyMax);
                                if (slmkBlockSlotShrink) {
                                    bgSlotStateField.setInt(self, 0);
                                }
                            } else if (stockCachedMax > 0 && stockEmptyMax > 0) {
                                originCachedMaxField.setInt(self, stockCachedMax);
                                originEmptyMaxField.setInt(self, stockEmptyMax);
                            }
                        }
                        return chain.proceed();
                    });
            installedIds.add("slmk_change_bg_slot");

            // Guard against ART inlining final method changeBGSlot() into its callers
            try {
                deoptimize(bgSlotClass.getDeclaredMethod("setBonusMaxCachedAppsPerSwap"));
            } catch (Throwable ignored) {
            }

            hookConditionalNoOp(bgSlotClass, "setCameraBGSlot", "slmk_camera_bg_slot", installedIds,
                    () -> masterEnabled && slmkBlockSlotShrink);
            hookConditionalNoOp(bgSlotClass, "setHighResBGSlot", "slmk_highres_bg_slot", installedIds,
                    () -> masterEnabled && slmkBlockSlotShrink);

            log(Log.INFO, TAG, "Hooked BGSlotManager (cachedMax=" + slmkCachedMax
                    + ", emptyMax=" + slmkEmptyMax + ", hotReload=" + isHotReload + ")");
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "Failed to hook BGSlotManager", t);
        }

        // 5. SLMK / CameraKillModeManager (block LMKD camera kill boost opcode 13)
        try {
            Class<?> camKillClass = cl.loadClass("com.android.server.bgslotmanager.CameraKillModeManager");

            Method doLmkdCam = camKillClass.getDeclaredMethod("doLmkdCameraKillMode", int.class, String.class);
            hook(doLmkdCam)
                    .setId("slmk_cam_lmkd_boost")
                    .setExceptionMode(ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        if (masterEnabled && slmkBlockCamKillBoost) {
                            return null;
                        }
                        return chain.proceed();
                    });
            installedIds.add("slmk_cam_lmkd_boost");

            Method doReduceBg = camKillClass.getDeclaredMethod("doReduceBackgroundCached", int.class, String.class);
            hook(doReduceBg)
                    .setId("slmk_cam_reduce_bg")
                    .setExceptionMode(ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        if (masterEnabled && slmkBlockCamKillBoost) {
                            return null;
                        }
                        return chain.proceed();
                    });
            installedIds.add("slmk_cam_reduce_bg");

            log(Log.INFO, TAG, "Hooked CameraKillModeManager");
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "Failed to hook CameraKillModeManager", t);
        }

        // 6. Kernel VM / CustomEFKManager (block dynamic watermark_scale_factor overrides)
        try {
            Class<?> efkClass = cl.loadClass("com.android.server.bgslotmanager.CustomEFKManager");

            Method runDecEfk = efkClass.getDeclaredMethod("runDecEFKBoost", String.class);
            hook(runDecEfk)
                    .setId("vm_efk_dec_boost")
                    .setExceptionMode(ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        if (masterEnabled && vmLockWatermark) {
                            return null;
                        }
                        return chain.proceed();
                    });
            installedIds.add("vm_efk_dec_boost");

            Method getCurWm = efkClass.getDeclaredMethod("getCurWatermarkFactorScale", int.class);
            hook(getCurWm)
                    .setId("vm_efk_get_watermark")
                    .setExceptionMode(ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        if (masterEnabled && vmLockWatermark) {
                            return null;
                        }
                        return chain.proceed();
                    });
            installedIds.add("vm_efk_get_watermark");

            hookConditionalNoOp(efkClass, "restoreWatermarkScaleFactor", "vm_efk_restore_wm", installedIds,
                    () -> masterEnabled && vmLockWatermark);
            hookConditionalNoOp(efkClass, "setWatermarkScaleFactorDecreaseBoost", "vm_efk_dec_wm", installedIds,
                    () -> masterEnabled && vmLockWatermark);

            log(Log.INFO, TAG, "Hooked CustomEFKManager (watermark_scale_factor lock)");
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "Failed to hook CustomEFKManager", t);
        }

        // 7. Kernel VM / KillPolicyManager$SwappinessController (block dynamic swappiness overrides)
        try {
            Class<?> swapCtrlClass = cl.loadClass("com.android.server.am.KillPolicyManager$SwappinessController");
            Method setSwapVal = swapCtrlClass.getDeclaredMethod("setValue", int.class);
            hook(setSwapVal)
                    .setId("vm_kpm_swappiness")
                    .setExceptionMode(ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        if (masterEnabled && vmLockSwappiness) {
                            return null;
                        }
                        return chain.proceed();
                    });
            installedIds.add("vm_kpm_swappiness");
            log(Log.INFO, TAG, "Hooked KillPolicyManager$SwappinessController.setValue");
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "Failed to hook SwappinessController", t);
        }

        // 8. Apply locked VM sysctls once DynamicHiddenApp finishes post-boot init
        try {
            Class<?> dhaClass = cl.loadClass("com.android.server.am.DynamicHiddenApp");
            Method postBoot = dhaClass.getDeclaredMethod("initDHAPostBoot");
            hook(postBoot)
                    .setId("vm_dha_post_boot")
                    .setExceptionMode(ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        Object res = chain.proceed();
                        applyVmSysctlsNow();
                        return res;
                    });
            installedIds.add("vm_dha_post_boot");
        } catch (Throwable t) {
            log(Log.WARN, TAG, "Failed to hook DynamicHiddenApp.initDHAPostBoot", t);
        }

        return installedIds;
    }

    private void hookChimeraExecutePolicy(ClassLoader cl, String className, String id, Set<String> installedIds) {
        try {
            Class<?> policyClass = cl.loadClass(className);
            Class<?> triggerSourceClass = cl.loadClass("com.android.server.chimera.ChimeraCommonUtil$TriggerSource");
            Method executePolicy = policyClass.getDeclaredMethod("executePolicy", triggerSourceClass, int.class);
            hook(executePolicy)
                    .setId(id)
                    .setExceptionMode(ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        if (masterEnabled && chimeraMode == Prefs.MODE_CHIMERA_DISABLE) {
                            return 0;
                        }
                        return chain.proceed();
                    });
            installedIds.add(id);
            log(Log.INFO, TAG, "Hooked " + className + ".executePolicy");
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "Failed to hook " + className + ".executePolicy", t);
        }
    }

    private void hookChimeraStrategy(ClassLoader cl, Set<String> installedIds) {
        try {
            Class<?> strategyClass = cl.loadClass("com.android.server.chimera.ChimeraStrategy");

            Method getFreeMemTarget = strategyClass.getDeclaredMethod("getFreeMemTarget", long.class);
            hook(getFreeMemTarget)
                    .setId("chimera_target_free")
                    .setExceptionMode(ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        if (masterEnabled && chimeraMode == Prefs.MODE_CHIMERA_TAME) {
                            return ((long) chimeraTargetFreeMb) * 1024L;
                        }
                        return chain.proceed();
                    });
            installedIds.add("chimera_target_free");

            Method getProtectedHome = strategyClass.getDeclaredMethod("getProtectedCountOnHomeTrigger");
            hook(getProtectedHome)
                    .setId("chimera_protected_home")
                    .setExceptionMode(ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        if (masterEnabled && chimeraMode == Prefs.MODE_CHIMERA_TAME) {
                            return chimeraProtectedCount;
                        }
                        return chain.proceed();
                    });
            installedIds.add("chimera_protected_home");

            Method getProtectedLmkd = strategyClass.getDeclaredMethod("getProtectedCountOnLmkdTrigger");
            hook(getProtectedLmkd)
                    .setId("chimera_protected_lmkd")
                    .setExceptionMode(ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        if (masterEnabled && chimeraMode == Prefs.MODE_CHIMERA_TAME) {
                            return chimeraProtectedCount;
                        }
                        return chain.proceed();
                    });
            installedIds.add("chimera_protected_lmkd");

            log(Log.INFO, TAG, "Hooked ChimeraStrategy (Tame mode targetFree & protectedCount)");
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "Failed to hook ChimeraStrategy", t);
        }
    }

    private interface Condition {
        boolean test();
    }

    private void hookConditionalNoOp(Class<?> clazz, String methodName, String id,
                                     Set<String> installedIds, Condition shouldBlock) {
        try {
            Method m = clazz.getDeclaredMethod(methodName);
            hook(m)
                    .setId(id)
                    .setExceptionMode(ExceptionMode.PROTECTIVE)
                    .intercept(chain -> shouldBlock.test() ? null : chain.proceed());
            installedIds.add(id);
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "Failed to hook " + clazz.getSimpleName() + "." + methodName, t);
        }
    }

    private void applyBgSlotLimitsNow(ClassLoader cl) {
        if (!this.masterEnabled && this.stockCachedMax < 0) {
            return;
        }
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
            // Only apply if BGSlotManager.mDynamicHiddenApp has finished boot init
            Field dhaField = bgSlot.getClass().getDeclaredField("mDynamicHiddenApp");
            dhaField.setAccessible(true);
            if (dhaField.get(bgSlot) == null) {
                return;
            }
            Method changeBGSlot = bgSlot.getClass().getDeclaredMethod("changeBGSlot");
            getInvoker(changeBGSlot).invoke(bgSlot);
            log(Log.INFO, TAG, "Re-applied BGSlotManager limits live");
        } catch (Throwable t) {
            log(Log.WARN, TAG, "Could not live-apply BGSlotManager limits", t);
        }
    }

    private void applyVmSysctlsNow() {
        if (!this.masterEnabled) {
            return;
        }
        if (this.vmLockWatermark) {
            setSystemProperty("sys.sysctl.watermark_scale_factor", Integer.toString(this.vmWatermarkScale));
        }
        if (this.vmLockSwappiness) {
            setSystemProperty("sys.sysctl.swappiness", Integer.toString(this.vmSwappiness));
        }
    }

    private void setSystemProperty(String key, String value) {
        try {
            Class<?> spClass = Class.forName("android.os.SystemProperties");
            Method setMethod = spClass.getDeclaredMethod("set", String.class, String.class);
            setMethod.invoke(null, key, value);
            log(Log.INFO, TAG, "Set " + key + "=" + value);
        } catch (Throwable t) {
            log(Log.WARN, TAG, "Failed to set " + key + "=" + value, t);
        }
    }
}
