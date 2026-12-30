package io.github.nulldrf.bellerophon;

import android.content.SharedPreferences;
import android.os.Build;
import android.util.Log;

import androidx.annotation.NonNull;

import java.io.File;
import java.lang.reflect.Constructor;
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
 * DynamicHiddenApp / CameraKillModeManager / CustomEFKManager / KillPolicyManager).
 * Verified across Android 11–17 (One UI 3–9) services.jar layouts.
 * Cache freezing compatible: never hooks cgroup/SIGSTOP freezer, CachedAppOptimizer,
 * ProcessList.setOomAdj, or signal dispatch.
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

    // Preserved ChimeraStrategy instance & stock fields for Android 15-17 (One UI 7-9 R8-inlined getters)
    private volatile boolean useStrategyFieldFallback = false;
    private volatile Object chimeraStrategyInstance;
    private volatile long stockMemFreeTarget = -1L;
    private volatile int stockProtectedHome = -1;
    private volatile int stockProtectedLmkd = -1;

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

    // Samsung ProcessList.setLmkdParameter wire IDs (frozen across Android 11-17 / One UI 3-9)
    private static final int LMK_PARAM_ENABLE_CMARBINFREE_SUB = 11;
    private static final int LMK_PARAM_FREELIMIT_VAL = 14;
    private static final int LMK_PARAM_PSI_MEDIUM_TH = 16;
    private static final int LMK_PARAM_PSI_CRITICAL_TH = 17;
    private static final int LMK_PARAM_SET_BG_KEEPING = 19; // Android 13+ (API 33 / One UI 5+) only

    // Independent per-option touched flags so enabling one option never overwrites untouched LMKD params
    private volatile boolean lmkdBgKeepingTouched = false;
    private volatile boolean lmkdCmaSubTouched = false;
    private volatile boolean lmkdFreelimitTouched = false;
    private volatile boolean lmkdPsiMediumTouched = false;
    private volatile boolean lmkdPsiCriticalTouched = false;

    private volatile boolean vmLockWatermark = Prefs.DEF_VM_LOCK_WATERMARK;
    private volatile int vmWatermarkScale = Prefs.DEF_VM_WATERMARK_SCALE;
    private volatile boolean vmLockSwappiness = Prefs.DEF_VM_LOCK_SWAPPINESS;
    private volatile int vmSwappiness = Prefs.DEF_VM_SWAPPINESS;
    private volatile boolean lmkdBgKeeping = Prefs.DEF_LMKD_BG_KEEPING;
    private volatile boolean lmkdDisableCmaSub = Prefs.DEF_LMKD_DISABLE_CMA_SUB;
    private volatile boolean lmkdTuneFreelimit = Prefs.DEF_LMKD_TUNE_FREELIMIT;
    private volatile int lmkdFreelimitVal = Prefs.DEF_LMKD_FREELIMIT_VAL;
    private volatile boolean lmkdTunePsiMedium = Prefs.DEF_LMKD_TUNE_PSI_MEDIUM;
    private volatile int lmkdPsiMediumMs = Prefs.DEF_LMKD_PSI_MEDIUM_MS;
    private volatile boolean lmkdTunePsiCritical = Prefs.DEF_LMKD_TUNE_PSI_CRITICAL;
    private volatile int lmkdPsiCriticalMs = Prefs.DEF_LMKD_PSI_CRITICAL_MS;

    @Override
    public void onModuleLoaded(@NonNull ModuleLoadedParam param) {
        if (!param.isSystemServer()) {
            log(Log.WARN, TAG, "Loaded in non-system_server process (" + param.getProcessName() + "); detaching");
            try {
                detach();
            } catch (Throwable ignored) {
            }
            return;
        }
        this.inSystemServer = true;
        log(Log.INFO, TAG, "Loaded in system_server (process=" + param.getProcessName()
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
                    this.stockEmptyMax,
                    this.chimeraStrategyInstance,
                    this.stockMemFreeTarget,
                    this.stockProtectedHome,
                    this.stockProtectedLmkd,
                    this.lmkdBgKeepingTouched,
                    this.lmkdCmaSubTouched,
                    this.lmkdFreelimitTouched,
                    this.lmkdPsiMediumTouched,
                    this.lmkdPsiCriticalTouched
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
            if (!param.isSystemServer()) {
                log(Log.WARN, TAG, "onHotReloaded in non-system_server process (" + param.getProcessName() + "); cleaning up and detaching");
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
                if (arr.length >= 7) {
                    this.chimeraStrategyInstance = arr[3];
                    if (arr[4] instanceof Long target) {
                        this.stockMemFreeTarget = target;
                    }
                    if (arr[5] instanceof Integer home) {
                        this.stockProtectedHome = home;
                    }
                    if (arr[6] instanceof Integer lmkd) {
                        this.stockProtectedLmkd = lmkd;
                    }
                }
                if (arr.length >= 10) {
                    if (arr[7] instanceof Boolean b) {
                        this.lmkdBgKeepingTouched = b;
                    }
                    if (arr[8] instanceof Boolean b) {
                        this.lmkdCmaSubTouched = b;
                    }
                    if (arr[9] instanceof Boolean b) {
                        this.lmkdFreelimitTouched = b;
                    }
                }
                if (arr.length >= 12) {
                    if (arr[10] instanceof Boolean b) {
                        this.lmkdPsiMediumTouched = b;
                    }
                    if (arr[11] instanceof Boolean b) {
                        this.lmkdPsiCriticalTouched = b;
                    }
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

            // 5. Re-apply live BGSlotManager limits, ChimeraStrategy fields (A15/16), VM sysctls & Native LMKD
            applyBgSlotLimitsNow(this.systemClassLoader);
            applyChimeraStrategyFieldsNow();
            applyVmSysctlsNow(this.systemClassLoader);
            applyLmkdParamsNow(this.systemClassLoader);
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
                        + " vmSwappiness=" + vmLockSwappiness + "(" + vmSwappiness + ")"
                        + " lmkdBgKeep=" + lmkdBgKeeping
                        + " lmkdNoCmaSub=" + lmkdDisableCmaSub
                        + " lmkdFreelimit=" + lmkdTuneFreelimit + "(" + lmkdFreelimitVal + ")"
                        + " lmkdPsiMed=" + lmkdTunePsiMedium + "(" + lmkdPsiMediumMs + "ms)"
                        + " lmkdPsiCrit=" + lmkdTunePsiCritical + "(" + lmkdPsiCriticalMs + "ms)");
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
                        || Prefs.KEY_CHIMERA_MODE.equals(key)
                        || Prefs.KEY_CHIMERA_TARGET_FREE_MB.equals(key)
                        || Prefs.KEY_CHIMERA_PROTECTED_COUNT.equals(key)) {
                    applyChimeraStrategyFieldsNow();
                }
                if (key == null
                        || Prefs.KEY_MASTER_ENABLED.equals(key)
                        || Prefs.KEY_VM_LOCK_WATERMARK.equals(key)
                        || Prefs.KEY_VM_WATERMARK_SCALE.equals(key)
                        || Prefs.KEY_VM_LOCK_SWAPPINESS.equals(key)
                        || Prefs.KEY_VM_SWAPPINESS.equals(key)) {
                    applyVmSysctlsNow(this.systemClassLoader);
                }
                if (this.systemClassLoader != null
                        && (key == null
                        || Prefs.KEY_MASTER_ENABLED.equals(key)
                        || Prefs.KEY_LMKD_BG_KEEPING.equals(key)
                        || Prefs.KEY_LMKD_DISABLE_CMA_SUB.equals(key)
                        || Prefs.KEY_LMKD_TUNE_FREELIMIT.equals(key)
                        || Prefs.KEY_LMKD_FREELIMIT_VAL.equals(key)
                        || Prefs.KEY_LMKD_TUNE_PSI_MEDIUM.equals(key)
                        || Prefs.KEY_LMKD_PSI_MEDIUM_MS.equals(key)
                        || Prefs.KEY_LMKD_TUNE_PSI_CRITICAL.equals(key)
                        || Prefs.KEY_LMKD_PSI_CRITICAL_MS.equals(key))) {
                    applyLmkdParamsNow(this.systemClassLoader);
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
        this.lmkdBgKeeping = sp.getBoolean(Prefs.KEY_LMKD_BG_KEEPING, Prefs.DEF_LMKD_BG_KEEPING);
        this.lmkdDisableCmaSub = sp.getBoolean(Prefs.KEY_LMKD_DISABLE_CMA_SUB, Prefs.DEF_LMKD_DISABLE_CMA_SUB);
        this.lmkdTuneFreelimit = sp.getBoolean(Prefs.KEY_LMKD_TUNE_FREELIMIT, Prefs.DEF_LMKD_TUNE_FREELIMIT);
        this.lmkdFreelimitVal = clamp(
                sp.getInt(Prefs.KEY_LMKD_FREELIMIT_VAL, Prefs.DEF_LMKD_FREELIMIT_VAL),
                Prefs.MIN_LMKD_FREELIMIT_VAL, Prefs.MAX_LMKD_FREELIMIT_VAL);
        this.lmkdTunePsiMedium = sp.getBoolean(Prefs.KEY_LMKD_TUNE_PSI_MEDIUM, Prefs.DEF_LMKD_TUNE_PSI_MEDIUM);
        this.lmkdPsiMediumMs = clamp(
                sp.getInt(Prefs.KEY_LMKD_PSI_MEDIUM_MS, Prefs.DEF_LMKD_PSI_MEDIUM_MS),
                Prefs.MIN_LMKD_PSI_MEDIUM_MS, Prefs.MAX_LMKD_PSI_MEDIUM_MS);
        this.lmkdTunePsiCritical = sp.getBoolean(Prefs.KEY_LMKD_TUNE_PSI_CRITICAL, Prefs.DEF_LMKD_TUNE_PSI_CRITICAL);
        this.lmkdPsiCriticalMs = clamp(
                sp.getInt(Prefs.KEY_LMKD_PSI_CRITICAL_MS, Prefs.DEF_LMKD_PSI_CRITICAL_MS),
                Prefs.MIN_LMKD_PSI_CRITICAL_MS, Prefs.MAX_LMKD_PSI_CRITICAL_MS);
    }

    private static int clamp(int val, int min, int max) {
        return Math.max(min, Math.min(max, val));
    }

    private Set<String> installAllHooks(ClassLoader cl, boolean isHotReload) {
        Set<String> installedIds = new HashSet<>();

        // 1. Chimera Policy Execution (Disable vs Tame vs Stock)
        // Android 12-16: com.android.server.chimera.{Aggressive,Conservative}PolicyHandler
        // Android 11 (One UI 3): com.android.server.ipm.chimera.ChimeraPolicyHandler
        boolean hookedModernChimera = false;
        hookedModernChimera |= hookChimeraExecutePolicy(cl, "com.android.server.chimera.AggressivePolicyHandler",
                "chimera_aggressive_exec", installedIds);
        hookedModernChimera |= hookChimeraExecutePolicy(cl, "com.android.server.chimera.ConservativePolicyHandler",
                "chimera_conservative_exec", installedIds);
        if (!hookedModernChimera) {
            hookLegacyA11Chimera(cl, installedIds);
        }

        // 2. Chimera Strategy Tuning (active in Tame mode — Android 11-16)
        hookChimeraStrategy(cl, installedIds);

        // 3. Chimera QuickReclaim, DeviceIdle, and PMM Critical / QuotaKill (Android 12-16)
        if (hookedModernChimera) {
            try {
                Class<?> policyHandlerClass = cl.loadClass("com.android.server.chimera.PolicyHandler");

                Method clearQuickReclaim = null;
                try {
                    clearQuickReclaim = policyHandlerClass.getDeclaredMethod("clearQuickReclaimFields");
                } catch (Throwable ignored) {
                }
                final Method clearQuickReclaimMethod = clearQuickReclaim;

                // QuickReclaim: Android 13-14 have filterAppListForQuickReclaim + quickKill;
                // Android 15-16 (One UI 7-8) R8-inlined both into onAppLaunchIntent(String);
                // Android 12 does not have QuickReclaim.
                boolean hookedA14QuickReclaim = false;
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
                } catch (NoSuchMethodException ignored) {
                } catch (Throwable t) {
                    log(Log.WARN, TAG, "filterAppListForQuickReclaim hook failed (skipping)", t);
                }

                try {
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
                    hookedA14QuickReclaim = true;
                } catch (NoSuchMethodException ignored) {
                }

                if (!hookedA14QuickReclaim) {
                    try {
                        Method onAppLaunch = policyHandlerClass.getDeclaredMethod("onAppLaunchIntent", String.class);
                        hook(onAppLaunch)
                                .setId("chimera_on_app_launch_intent")
                                .setExceptionMode(ExceptionMode.PROTECTIVE)
                                .intercept(chain -> {
                                    if (masterEnabled && blockQuickReclaim) {
                                        if (clearQuickReclaimMethod != null && chain.getThisObject() != null) {
                                            try {
                                                getInvoker(clearQuickReclaimMethod).invoke(chain.getThisObject());
                                            } catch (Throwable ignored) {
                                            }
                                        }
                                        log(Log.DEBUG, TAG, "Blocked Chimera QuickReclaim onAppLaunchIntent for " + chain.getArg(0));
                                        return null;
                                    }
                                    return chain.proceed();
                                });
                        installedIds.add("chimera_on_app_launch_intent");
                        log(Log.INFO, TAG, "Hooked PolicyHandler.onAppLaunchIntent (One UI 7/8 QuickReclaim)");
                    } catch (NoSuchMethodException ignored) {
                    } catch (Throwable t) {
                        log(Log.WARN, TAG, "QuickReclaim hook unavailable on this firmware", t);
                    }
                }

                // Android 13-16: onDeviceIdle() (absent on Android 12)
                try {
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
                } catch (NoSuchMethodException ignored) {
                } catch (Throwable t) {
                    log(Log.WARN, TAG, "onDeviceIdle hook failed (skipping)", t);
                }

                // Android 12-14: handlePMMCritical()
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
                } catch (NoSuchMethodException ignored) {
                } catch (Throwable t) {
                    log(Log.WARN, TAG, "handlePMMCritical hook failed (skipping)", t);
                }

                // Android 15-16 (One UI 7/8): onQuotaKill(boolean) bypasses executePolicy
                try {
                    Method onQuotaKill = policyHandlerClass.getDeclaredMethod("onQuotaKill", boolean.class);
                    hook(onQuotaKill)
                            .setId("chimera_quota_kill")
                            .setExceptionMode(ExceptionMode.PROTECTIVE)
                            .intercept(chain -> {
                                if (masterEnabled && chimeraMode == Prefs.MODE_CHIMERA_DISABLE) {
                                    return null;
                                }
                                return chain.proceed();
                            });
                    installedIds.add("chimera_quota_kill");
                    log(Log.INFO, TAG, "Hooked PolicyHandler.onQuotaKill (One UI 7/8)");
                } catch (NoSuchMethodException ignored) {
                } catch (Throwable t) {
                    log(Log.WARN, TAG, "onQuotaKill hook failed (skipping)", t);
                }

                log(Log.INFO, TAG, "Hooked Chimera PolicyHandler");
            } catch (Throwable t) {
                log(Log.ERROR, TAG, "Failed to hook Chimera PolicyHandler", t);
            }
        }

        // 4. SLMK Slots: BGSlotManager (Android 13-16) or DynamicHiddenApp (Android 11-12)
        boolean hookedBgSlotManager = false;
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
                            } else if (stockCachedMax > 0 && stockEmptyMax > 0) {
                                originCachedMaxField.setInt(self, stockCachedMax);
                                originEmptyMaxField.setInt(self, stockEmptyMax);
                            }
                            if (masterEnabled && slmkBlockSlotShrink) {
                                bgSlotStateField.setInt(self, 0);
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

            // Optional on One UI 7/8 (R8-inlined; BGSlotState=0 in changeBGSlot already guards shrink)
            hookOptionalConditionalNoOp(bgSlotClass, "setCameraBGSlot", "slmk_camera_bg_slot", installedIds,
                    () -> masterEnabled && slmkBlockSlotShrink);
            hookOptionalConditionalNoOp(bgSlotClass, "setHighResBGSlot", "slmk_highres_bg_slot", installedIds,
                    () -> masterEnabled && slmkBlockSlotShrink);

            hookedBgSlotManager = true;
            log(Log.INFO, TAG, "Hooked BGSlotManager (cachedMax=" + slmkCachedMax
                    + ", emptyMax=" + slmkEmptyMax + ", hotReload=" + isHotReload + ")");
        } catch (ClassNotFoundException ignored) {
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "Failed to hook BGSlotManager", t);
        }

        if (!hookedBgSlotManager) {
            // Android 11-12 (One UI 3-4): SLMK slots live directly in DynamicHiddenApp
            try {
                Class<?> dhaClass = cl.loadClass("com.android.server.am.DynamicHiddenApp");
                Field maxCachedField = dhaClass.getDeclaredField("MAX_CACHED_APPS");
                maxCachedField.setAccessible(true);
                Field maxEmptyField = dhaClass.getDeclaredField("MAX_EMPTY_APPS");
                maxEmptyField.setAccessible(true);

                Method updateDefaultCachedMax = dhaClass.getDeclaredMethod("updateDefaultCachedMAX");
                hook(updateDefaultCachedMax)
                        .setId("slmk_dha_update_cached_max")
                        .setExceptionMode(ExceptionMode.PROTECTIVE)
                        .intercept(chain -> {
                            if (stockCachedMax < 0) {
                                stockCachedMax = maxCachedField.getInt(null);
                                stockEmptyMax = maxEmptyField.getInt(null);
                            }
                            if (masterEnabled && slmkTuneSlots) {
                                maxCachedField.setInt(null, slmkCachedMax);
                                maxEmptyField.setInt(null, slmkEmptyMax);
                            } else if (stockCachedMax > 0 && stockEmptyMax > 0) {
                                maxCachedField.setInt(null, stockCachedMax);
                                maxEmptyField.setInt(null, stockEmptyMax);
                            }
                            return chain.proceed();
                        });
                installedIds.add("slmk_dha_update_cached_max");

                hookOptionalConditionalNoOp(dhaClass, "setResCached", "slmk_dha_res_cached", installedIds,
                        () -> masterEnabled && slmkBlockSlotShrink);

                log(Log.INFO, TAG, "Hooked DynamicHiddenApp.updateDefaultCachedMAX (One UI 3/4 SLMK slots)");
            } catch (Throwable t) {
                log(Log.ERROR, TAG, "Failed to hook legacy DynamicHiddenApp SLMK slots", t);
            }
        }

        // 5. SLMK Camera Kill Mode: CameraKillModeManager (Android 13-16) or DynamicHiddenApp$1 (Android 11-12)
        boolean hookedCamKillManager = false;
        try {
            Class<?> camKillClass = cl.loadClass("com.android.server.bgslotmanager.CameraKillModeManager");
            boolean hookedA14Cam = false;

            try {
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
                hookedA14Cam = true;
            } catch (NoSuchMethodException ignored) {
            }

            try {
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
                hookedA14Cam = true;
            } catch (NoSuchMethodException ignored) {
            }

            if (!hookedA14Cam) {
                // Android 15-16 (One UI 7/8): both methods R8-inlined into onCameraDeviceStateChanged
                Method onCamState = camKillClass.getDeclaredMethod(
                        "onCameraDeviceStateChanged", String.class, int.class, int.class, String.class);
                hook(onCamState)
                        .setId("slmk_cam_device_state")
                        .setExceptionMode(ExceptionMode.PROTECTIVE)
                        .intercept(chain -> {
                            if (masterEnabled && slmkBlockCamKillBoost) {
                                return null;
                            }
                            return chain.proceed();
                        });
                installedIds.add("slmk_cam_device_state");
                log(Log.INFO, TAG, "Hooked CameraKillModeManager.onCameraDeviceStateChanged (One UI 7/8)");
            } else {
                log(Log.INFO, TAG, "Hooked CameraKillModeManager");
            }
            hookedCamKillManager = true;
        } catch (ClassNotFoundException ignored) {
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "Failed to hook CameraKillModeManager", t);
        }

        if (!hookedCamKillManager) {
            // Android 11-12 (One UI 3-4): camera kill boost lives in DynamicHiddenApp$1.onCameraDeviceStateChanged
            try {
                Class<?> dhaCamClass = cl.loadClass("com.android.server.am.DynamicHiddenApp$1");
                Method onCamState = dhaCamClass.getDeclaredMethod(
                        "onCameraDeviceStateChanged", String.class, int.class, int.class, String.class);
                hook(onCamState)
                        .setId("slmk_dha_cam_device_state")
                        .setExceptionMode(ExceptionMode.PROTECTIVE)
                        .intercept(chain -> {
                            if (masterEnabled && slmkBlockCamKillBoost) {
                                return null;
                            }
                            return chain.proceed();
                        });
                installedIds.add("slmk_dha_cam_device_state");
                log(Log.INFO, TAG, "Hooked DynamicHiddenApp$1.onCameraDeviceStateChanged (One UI 3/4)");
            } catch (Throwable t) {
                log(Log.WARN, TAG, "Camera kill callback not found on this firmware", t);
            }
        }

        // 6. Kernel VM / CustomEFKManager (block dynamic watermark_scale_factor overrides — Android 13-16)
        try {
            Class<?> efkClass = cl.loadClass("com.android.server.bgslotmanager.CustomEFKManager");
            boolean hookedA14Efk = false;

            try {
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

                // Android 14 takes (int); Android 13 takes ()
                Method getCurWm = null;
                try {
                    getCurWm = efkClass.getDeclaredMethod("getCurWatermarkFactorScale", int.class);
                } catch (NoSuchMethodException ignored) {
                    try {
                        getCurWm = efkClass.getDeclaredMethod("getCurWatermarkFactorScale");
                    } catch (NoSuchMethodException ignored2) {
                    }
                }
                if (getCurWm != null) {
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
                }

                hookOptionalConditionalNoOp(efkClass, "restoreWatermarkScaleFactor", "vm_efk_restore_wm", installedIds,
                        () -> masterEnabled && vmLockWatermark);
                hookOptionalConditionalNoOp(efkClass, "setWatermarkScaleFactorDecreaseBoost", "vm_efk_dec_wm", installedIds,
                        () -> masterEnabled && vmLockWatermark);
                hookedA14Efk = true;
                log(Log.INFO, TAG, "Hooked CustomEFKManager (watermark_scale_factor lock)");
            } catch (NoSuchMethodException ignored) {
            }

            if (!hookedA14Efk) {
                // Android 15-16 (One UI 7/8): CustomEFKManager methods were R8-inlined into
                // ActivityManagerPerformance$MainHandler (guarded by isBlockDecEFK),
                // CustomEFKManager$1.onFinish ($r8$classId == 1), and WatermarkScaleTimer.
                try {
                    Class<?> wmTimerClass = cl.loadClass(
                            "com.android.server.bgslotmanager.CustomEFKManager$WatermarkScaleTimer");
                    Method onTick = wmTimerClass.getDeclaredMethod("onTick", long.class);
                    hook(onTick)
                            .setId("vm_efk_wm_timer_tick")
                            .setExceptionMode(ExceptionMode.PROTECTIVE)
                            .intercept(chain -> (masterEnabled && vmLockWatermark) ? null : chain.proceed());
                    installedIds.add("vm_efk_wm_timer_tick");

                    Method onFinish = wmTimerClass.getDeclaredMethod("onFinish");
                    hook(onFinish)
                            .setId("vm_efk_wm_timer_finish")
                            .setExceptionMode(ExceptionMode.PROTECTIVE)
                            .intercept(chain -> (masterEnabled && vmLockWatermark) ? null : chain.proceed());
                    installedIds.add("vm_efk_wm_timer_finish");
                } catch (Throwable t) {
                    log(Log.WARN, TAG, "Failed to hook CustomEFKManager$WatermarkScaleTimer", t);
                }

                try {
                    Class<?> anonTimerClass = cl.loadClass("com.android.server.bgslotmanager.CustomEFKManager$1");
                    Field classIdField = anonTimerClass.getDeclaredField("$r8$classId");
                    classIdField.setAccessible(true);
                    Method anonFinish = anonTimerClass.getDeclaredMethod("onFinish");
                    hook(anonFinish)
                            .setId("vm_efk_anon_finish")
                            .setExceptionMode(ExceptionMode.PROTECTIVE)
                            .intercept(chain -> {
                                if (masterEnabled && vmLockWatermark && chain.getThisObject() != null) {
                                    if (classIdField.getInt(chain.getThisObject()) == 1) {
                                        return null;
                                    }
                                }
                                return chain.proceed();
                            });
                    installedIds.add("vm_efk_anon_finish");
                } catch (Throwable t) {
                    log(Log.WARN, TAG, "Failed to hook CustomEFKManager$1.onFinish", t);
                }

                log(Log.INFO, TAG, "Hooked CustomEFKManager timers (One UI 7/8 watermark_scale_factor lock)");
            }
        } catch (ClassNotFoundException ignored) {
            log(Log.INFO, TAG, "CustomEFKManager absent (One UI 3/4 uses direct sysctl only)");
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "Failed to hook CustomEFKManager", t);
        }

        // 7. Kernel VM / KillPolicyManager (block dynamic swappiness overrides — Android 11-16)
        boolean hookedA14Swappiness = false;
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
            hookedA14Swappiness = true;
            log(Log.INFO, TAG, "Hooked KillPolicyManager$SwappinessController.setValue");
        } catch (NoSuchMethodException ignored) {
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "Failed to hook SwappinessController", t);
        }

        if (!hookedA14Swappiness) {
            // Android 15-16 (One UI 7/8): SwappinessController.setValue was R8-inlined into KillPolicyManager.changePolicy
            try {
                Class<?> kpmClass = cl.loadClass("com.android.server.am.KillPolicyManager");
                Class<?> kpmStateClass = cl.loadClass("com.android.server.am.KillPolicyManager$KpmState");
                Field swapCtrlField = kpmClass.getDeclaredField("mSwappinessController");
                swapCtrlField.setAccessible(true);
                Field curValField = cl.loadClass("com.android.server.am.KillPolicyManager$SwappinessController")
                        .getDeclaredField("mCurrentValue");
                curValField.setAccessible(true);

                Method changePolicy = kpmClass.getDeclaredMethod("changePolicy", kpmStateClass);
                hook(changePolicy)
                        .setId("vm_kpm_change_policy")
                        .setExceptionMode(ExceptionMode.PROTECTIVE)
                        .intercept(chain -> {
                            Object res = chain.proceed();
                            if (masterEnabled && vmLockSwappiness) {
                                setSystemProperty("sys.sysctl.swappiness", Integer.toString(vmSwappiness));
                                Object self = chain.getThisObject();
                                if (self != null) {
                                    try {
                                        Object ctrl = swapCtrlField.get(self);
                                        if (ctrl != null) {
                                            curValField.setInt(ctrl, vmSwappiness);
                                        }
                                    } catch (Throwable ignored) {
                                    }
                                }
                            }
                            return res;
                        });
                installedIds.add("vm_kpm_change_policy");
                log(Log.INFO, TAG, "Hooked KillPolicyManager.changePolicy (One UI 7/8 swappiness lock)");
            } catch (Throwable t) {
                log(Log.ERROR, TAG, "Failed to hook KillPolicyManager.changePolicy", t);
            }
        }

        // 8. Apply locked VM sysctls & opt-in Native LMKD params once boot init finishes
        boolean hookedPostBoot = false;
        try {
            Class<?> dhaClass = cl.loadClass("com.android.server.am.DynamicHiddenApp");
            Method postBoot = dhaClass.getDeclaredMethod("initDHAPostBoot");
            hook(postBoot)
                    .setId("vm_dha_post_boot")
                    .setExceptionMode(ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        Object res = chain.proceed();
                        applyVmSysctlsNow(cl);
                        applyLmkdParamsNow(cl);
                        return res;
                    });
            installedIds.add("vm_dha_post_boot");
            hookedPostBoot = true;
        } catch (NoSuchMethodException ignored) {
        } catch (Throwable t) {
            log(Log.WARN, TAG, "Failed to hook DynamicHiddenApp.initDHAPostBoot", t);
        }

        if (!hookedPostBoot) {
            // Android 11-12 & Android 15-16: hook ActivityManagerService.finishBooting
            try {
                Class<?> amsClass = cl.loadClass("com.android.server.am.ActivityManagerService");
                Method finishBooting = amsClass.getDeclaredMethod("finishBooting");
                hook(finishBooting)
                        .setId("vm_ams_finish_booting")
                        .setExceptionMode(ExceptionMode.PROTECTIVE)
                        .intercept(chain -> {
                            Object res = chain.proceed();
                            applyVmSysctlsNow(cl);
                            applyLmkdParamsNow(cl);
                            return res;
                        });
                installedIds.add("vm_ams_finish_booting");
                log(Log.INFO, TAG, "Hooked ActivityManagerService.finishBooting (post-boot VM/LMKD lock)");
            } catch (Throwable t) {
                log(Log.WARN, TAG, "Failed to hook ActivityManagerService.finishBooting", t);
            }
        }

        return installedIds;
    }

    private boolean hookChimeraExecutePolicy(ClassLoader cl, String className, String id, Set<String> installedIds) {
        try {
            Class<?> policyClass = cl.loadClass(className);
            Class<?> triggerSourceClass = cl.loadClass("com.android.server.chimera.ChimeraCommonUtil$TriggerSource");
            Method executePolicy = policyClass.getDeclaredMethod("executePolicy", triggerSourceClass, int.class);
            final boolean returnsVoid = executePolicy.getReturnType() == void.class;
            hook(executePolicy)
                    .setId(id)
                    .setExceptionMode(ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        if (this.useStrategyFieldFallback && this.chimeraStrategyInstance == null && chain.getThisObject() != null) {
                            captureStrategyFromPolicyHandler(chain.getThisObject());
                        }
                        if (masterEnabled && chimeraMode == Prefs.MODE_CHIMERA_DISABLE) {
                            return returnsVoid ? null : 0;
                        }
                        return chain.proceed();
                    });
            installedIds.add(id);
            log(Log.INFO, TAG, "Hooked " + className + ".executePolicy (returns=" + (returnsVoid ? "void" : "int") + ")");
            return true;
        } catch (ClassNotFoundException ignored) {
            return false;
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "Failed to hook " + className + ".executePolicy", t);
            return false;
        }
    }

    private void hookLegacyA11Chimera(ClassLoader cl, Set<String> installedIds) {
        try {
            Class<?> policyClass = cl.loadClass("com.android.server.ipm.chimera.ChimeraPolicyHandler");
            Class<?> triggerSourceClass = cl.loadClass(
                    "com.android.server.ipm.chimera.ChimeraPolicyHandler$TriggerSource");
            Method executePolicy = policyClass.getDeclaredMethod("executePolicy", triggerSourceClass);
            hook(executePolicy)
                    .setId("chimera_a11_exec")
                    .setExceptionMode(ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        if (masterEnabled && chimeraMode == Prefs.MODE_CHIMERA_DISABLE) {
                            return null;
                        }
                        return chain.proceed();
                    });
            installedIds.add("chimera_a11_exec");

            hookOptionalConditionalNoOp(policyClass, "handlePMMCritical", "chimera_a11_pmm_critical",
                    installedIds, () -> masterEnabled && chimeraMode == Prefs.MODE_CHIMERA_DISABLE);

            log(Log.INFO, TAG, "Hooked ipm.chimera.ChimeraPolicyHandler (One UI 3)");
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "Failed to hook Android 11 ipm.chimera.ChimeraPolicyHandler", t);
        }
    }

    private void hookChimeraStrategy(ClassLoader cl, Set<String> installedIds) {
        try {
            Class<?> strategyClass;
            try {
                strategyClass = cl.loadClass("com.android.server.chimera.ChimeraStrategy");
            } catch (ClassNotFoundException ignored) {
                strategyClass = cl.loadClass("com.android.server.ipm.chimera.ChimeraStrategy");
            }

            // Android 11-14: hook the three strategy getter methods directly
            try {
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

                this.useStrategyFieldFallback = false;
                log(Log.INFO, TAG, "Hooked " + strategyClass.getName() + " (Tame mode targetFree & protectedCount)");
                return;
            } catch (NoSuchMethodException ignored) {
            }

            // Android 15 (One UI 7) & Android 16 (One UI 8): ChimeraStrategy getters (and on A16
            // even ChimeraStrategy.<init>) are R8-inlined; callers read fields directly.
            // Hook PolicyHandler.<init> to capture PolicyHandler.mChimeraStrategy on both A15 & A16.
            this.useStrategyFieldFallback = true;
            Class<?> policyHandlerClass = cl.loadClass("com.android.server.chimera.PolicyHandler");
            Constructor<?>[] ctors = policyHandlerClass.getDeclaredConstructors();
            if (ctors.length > 0) {
                hook(ctors[0])
                        .setId("chimera_strategy_ctor")
                        .setExceptionMode(ExceptionMode.PROTECTIVE)
                        .intercept(chain -> {
                            Object res = chain.proceed();
                            Object self = chain.getThisObject();
                            if (self != null) {
                                captureStrategyFromPolicyHandler(self);
                            }
                            return res;
                        });
                installedIds.add("chimera_strategy_ctor");
                log(Log.INFO, TAG, "Hooked PolicyHandler.<init> (One UI 7/8 field-based Tame mode)");
            }
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "Failed to hook ChimeraStrategy", t);
        }
    }

    private void captureStrategyFromPolicyHandler(Object policyHandler) {
        if (policyHandler == null || this.chimeraStrategyInstance != null) {
            return;
        }
        try {
            Class<?> cls = policyHandler.getClass();
            Field strategyField = null;
            while (cls != null && strategyField == null) {
                try {
                    strategyField = cls.getDeclaredField("mChimeraStrategy");
                } catch (NoSuchFieldException ignored) {
                    cls = cls.getSuperclass();
                }
            }
            if (strategyField == null) {
                return;
            }
            strategyField.setAccessible(true);
            Object strategy = strategyField.get(policyHandler);
            if (strategy != null) {
                this.chimeraStrategyInstance = strategy;
                captureStockChimeraStrategyFields(strategy);
                applyChimeraStrategyFieldsNow();
            }
        } catch (Throwable t) {
            log(Log.WARN, TAG, "Could not capture mChimeraStrategy from PolicyHandler", t);
        }
    }

    private void captureStockChimeraStrategyFields(Object strategy) {
        if (strategy == null || this.stockMemFreeTarget >= 0L) {
            return;
        }
        try {
            Class<?> cls = strategy.getClass();
            Field fTarget = cls.getDeclaredField("mMemFreeTarget");
            fTarget.setAccessible(true);
            Field fHome = cls.getDeclaredField("mProtectedCountOnHomeTrigger");
            fHome.setAccessible(true);
            Field fLmkd = cls.getDeclaredField("mProtectedCountOnLmkdTrigger");
            fLmkd.setAccessible(true);
            this.stockMemFreeTarget = fTarget.getLong(strategy);
            this.stockProtectedHome = fHome.getInt(strategy);
            this.stockProtectedLmkd = fLmkd.getInt(strategy);
        } catch (Throwable t) {
            log(Log.WARN, TAG, "Could not capture stock ChimeraStrategy fields", t);
        }
    }

    private void applyChimeraStrategyFieldsNow() {
        Object strategy = this.chimeraStrategyInstance;
        if (strategy == null) {
            return;
        }
        try {
            Class<?> cls = strategy.getClass();
            Field fTarget = cls.getDeclaredField("mMemFreeTarget");
            fTarget.setAccessible(true);
            Field fHome = cls.getDeclaredField("mProtectedCountOnHomeTrigger");
            fHome.setAccessible(true);
            Field fLmkd = cls.getDeclaredField("mProtectedCountOnLmkdTrigger");
            fLmkd.setAccessible(true);

            if (this.masterEnabled && this.chimeraMode == Prefs.MODE_CHIMERA_TAME) {
                fTarget.setLong(strategy, ((long) this.chimeraTargetFreeMb) * 1024L);
                fHome.setInt(strategy, this.chimeraProtectedCount);
                fLmkd.setInt(strategy, this.chimeraProtectedCount);
                log(Log.INFO, TAG, "Applied ChimeraStrategy fields (targetFreeMb=" + this.chimeraTargetFreeMb
                        + ", protectedCount=" + this.chimeraProtectedCount + ")");
            } else if (this.stockMemFreeTarget >= 0L) {
                fTarget.setLong(strategy, this.stockMemFreeTarget);
                fHome.setInt(strategy, this.stockProtectedHome);
                fLmkd.setInt(strategy, this.stockProtectedLmkd);
                log(Log.INFO, TAG, "Restored stock ChimeraStrategy fields");
            }
        } catch (Throwable t) {
            log(Log.WARN, TAG, "Could not update ChimeraStrategy fields", t);
        }
    }

    private interface Condition {
        boolean test();
    }

    private void hookOptionalConditionalNoOp(Class<?> clazz, String methodName, String id,
                                             Set<String> installedIds, Condition shouldBlock) {
        try {
            Method m = clazz.getDeclaredMethod(methodName);
            hook(m)
                    .setId(id)
                    .setExceptionMode(ExceptionMode.PROTECTIVE)
                    .intercept(chain -> shouldBlock.test() ? null : chain.proceed());
            installedIds.add(id);
        } catch (NoSuchMethodException ignored) {
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "Failed to hook " + clazz.getSimpleName() + "." + methodName, t);
        }
    }

    private Object getDynamicHiddenAppInstance(ClassLoader cl) {
        if (cl == null) {
            return null;
        }
        try {
            Class<?> dhaClass = cl.loadClass("com.android.server.am.DynamicHiddenApp");
            try {
                return dhaClass.getDeclaredMethod("getInstance").invoke(null);
            } catch (NoSuchMethodException ignored) {
                // Android 15-16 (One UI 7/8): getInstance() R8-inlined; read lazy holder directly
                Class<?> holderClass = cl.loadClass("com.android.server.am.DynamicHiddenApp$DhaClassLazyHolder");
                Field instField = holderClass.getDeclaredField("INSTANCE");
                instField.setAccessible(true);
                return instField.get(null);
            }
        } catch (Throwable t) {
            return null;
        }
    }

    private void applyBgSlotLimitsNow(ClassLoader cl) {
        if (!this.inSystemServer || (!this.masterEnabled && this.stockCachedMax < 0)) {
            return;
        }
        try {
            Object dha = getDynamicHiddenAppInstance(cl);
            if (dha == null) {
                return;
            }
            // Android 13-16: BGSlotManager.changeBGSlot()
            Object bgSlot = null;
            try {
                bgSlot = dha.getClass().getDeclaredMethod("getBGSlotManagerInstance").invoke(dha);
            } catch (NoSuchMethodException ignored) {
                try {
                    Field bgField = dha.getClass().getDeclaredField("mBGSlotManager");
                    bgField.setAccessible(true);
                    bgSlot = bgField.get(dha);
                } catch (NoSuchFieldException ignored2) {
                }
            }
            if (bgSlot != null) {
                // Only apply if BGSlotManager.mDynamicHiddenApp has finished boot init
                Field dhaField = bgSlot.getClass().getDeclaredField("mDynamicHiddenApp");
                dhaField.setAccessible(true);
                if (dhaField.get(bgSlot) == null) {
                    return;
                }
                Method changeBGSlot = bgSlot.getClass().getDeclaredMethod("changeBGSlot");
                changeBGSlot.setAccessible(true);
                changeBGSlot.invoke(bgSlot);
                log(Log.INFO, TAG, "Re-applied BGSlotManager limits live");
                return;
            }

            // Android 11-12 (One UI 3-4): DynamicHiddenApp.updateDefaultCachedMAX()
            Field constantsField = dha.getClass().getDeclaredField("mConstants");
            constantsField.setAccessible(true);
            if (constantsField.get(dha) == null) {
                return;
            }
            Method updateCachedMax = dha.getClass().getDeclaredMethod("updateDefaultCachedMAX");
            updateCachedMax.setAccessible(true);
            updateCachedMax.invoke(dha);
            log(Log.INFO, TAG, "Re-applied DynamicHiddenApp limits live (One UI 3/4)");
        } catch (Throwable t) {
            log(Log.WARN, TAG, "Could not live-apply SLMK slot limits", t);
        }
    }

    private void syncCustomEfkBlockFlag(ClassLoader cl) {
        if (!this.inSystemServer) {
            return;
        }
        try {
            Object dha = getDynamicHiddenAppInstance(cl);
            if (dha == null) {
                return;
            }
            Field efkField = dha.getClass().getDeclaredField("mCustomEFKManager");
            efkField.setAccessible(true);
            Object efk = efkField.get(dha);
            if (efk == null) {
                return;
            }
            Field blockField = efk.getClass().getDeclaredField("isBlockDecEFK");
            blockField.setAccessible(true);
            blockField.setBoolean(efk, this.masterEnabled && this.vmLockWatermark);
        } catch (Throwable ignored) {
        }
    }

    private void applyVmSysctlsNow(ClassLoader cl) {
        if (!this.inSystemServer) {
            return;
        }
        syncCustomEfkBlockFlag(cl);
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

    private static String getSystemProperty(String key, String defVal) {
        try {
            Class<?> spClass = Class.forName("android.os.SystemProperties");
            Method getMethod = spClass.getDeclaredMethod("get", String.class, String.class);
            Object res = getMethod.invoke(null, key, defVal);
            return (res instanceof String s && !s.isEmpty()) ? s : defVal;
        } catch (Throwable ignored) {
            return defVal;
        }
    }

    private static boolean resolveStockSlmkBool(ClassLoader cl, String slmkName, String dhaFieldName, boolean fallback) {
        // 1. Honor device_config override if set (same precedence as Samsung lmkd)
        String devCfg = getSystemProperty("persist.device_config.slmkd_native." + slmkName, "");
        if (!devCfg.isEmpty()) {
            return Boolean.parseBoolean(devCfg);
        }
        // 2. Read DynamicHiddenApp static field when present (Android 11-14)
        if (dhaFieldName != null && cl != null) {
            try {
                Class<?> dhaClass = cl.loadClass("com.android.server.am.DynamicHiddenApp");
                Field f = dhaClass.getDeclaredField(dhaFieldName);
                f.setAccessible(true);
                return f.getBoolean(null);
            } catch (Throwable ignored) {
            }
        }
        // 3. Read via BgAppPropManager (handles ro.slmk / 2nd / 3rd RAM tiers on Android 13-16)
        if (cl != null) {
            try {
                Class<?> propMgr = cl.loadClass("com.android.server.bgslotmanager.BgAppPropManager");
                Method m = propMgr.getDeclaredMethod("getSlmkPropertyBool", String.class, String.class);
                m.setAccessible(true);
                Object res = m.invoke(null, slmkName, Boolean.toString(fallback));
                if (res instanceof Boolean b) {
                    return b;
                }
            } catch (Throwable ignored) {
            }
        }
        return Boolean.parseBoolean(getSystemProperty("ro.slmk." + slmkName, Boolean.toString(fallback)));
    }

    private static int resolveStockSlmkInt(ClassLoader cl, String slmkName, String dhaFieldName, int fallback) {
        String devCfg = getSystemProperty("persist.device_config.slmkd_native." + slmkName, "");
        if (!devCfg.isEmpty()) {
            try {
                return Integer.parseInt(devCfg);
            } catch (NumberFormatException ignored) {
            }
        }
        if (dhaFieldName != null && cl != null) {
            try {
                Class<?> dhaClass = cl.loadClass("com.android.server.am.DynamicHiddenApp");
                Field f = dhaClass.getDeclaredField(dhaFieldName);
                f.setAccessible(true);
                return f.getInt(null);
            } catch (Throwable ignored) {
            }
        }
        if (cl != null) {
            try {
                Class<?> propMgr = cl.loadClass("com.android.server.bgslotmanager.BgAppPropManager");
                Method m = propMgr.getDeclaredMethod("getSlmkPropertyInt", String.class, String.class);
                m.setAccessible(true);
                Object res = m.invoke(null, slmkName, Integer.toString(fallback));
                if (res instanceof Integer v) {
                    return v;
                }
            } catch (Throwable ignored) {
            }
        }
        try {
            return Integer.parseInt(getSystemProperty("ro.slmk." + slmkName, Integer.toString(fallback)));
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    /**
     * Verifies userspace lmkd is actually running (guards custom One UI ports on older
     * devices that removed lmkd in favor of legacy in-kernel lowmemorykiller).
     */
    private boolean isUserspaceLmkdActive(ClassLoader cl) {
        String svcState = getSystemProperty("init.svc.lmkd", "");
        if ("stopped".equals(svcState)
                || (!"running".equals(svcState) && !new File("/dev/socket/lmkd").exists())) {
            log(Log.WARN, TAG, "Skipping Native LMKD tuning: userspace lmkd not running (init.svc.lmkd=" + svcState + ")");
            return false;
        }
        try {
            Class<?> dhaClass = cl.loadClass("com.android.server.am.DynamicHiddenApp");
            Field fUserspace = dhaClass.getDeclaredField("LMK_ENABLE_USERSPACE_LMK");
            fUserspace.setAccessible(true);
            if (!fUserspace.getBoolean(null)) {
                log(Log.WARN, TAG, "Skipping Native LMKD tuning: DynamicHiddenApp.LMK_ENABLE_USERSPACE_LMK=false (legacy kernel LMK)");
                return false;
            }
        } catch (Throwable ignored) {
        }
        try {
            Class<?> secCfgClass = cl.loadClass("com.android.server.am.SecLmkdConfig");
            Field fUseParam = secCfgClass.getDeclaredField("USE_LMK_SET_PARAMETER");
            fUseParam.setAccessible(true);
            if (!fUseParam.getBoolean(null)) {
                log(Log.WARN, TAG, "Skipping Native LMKD tuning: SecLmkdConfig.USE_LMK_SET_PARAMETER=false");
                return false;
            }
        } catch (Throwable ignored) {
        }
        return true;
    }

    /**
     * Verifies kernel CONFIG_PSI (/proc/pressure/memory) and Samsung lmkd PSI mode are active.
     */
    private boolean isPsiMonitorSupported(ClassLoader cl) {
        if (!new File("/proc/pressure/memory").exists()) {
            log(Log.WARN, TAG, "Skipping PSI tuning: /proc/pressure/memory absent (kernel lacks PSI)");
            return false;
        }
        if (!resolveStockSlmkBool(cl, "use_psi", null, true)
                || "false".equalsIgnoreCase(getSystemProperty("persist.device_config.lmkd_native.use_psi", ""))
                || "false".equalsIgnoreCase(getSystemProperty("ro.lmk.use_psi", ""))) {
            log(Log.WARN, TAG, "Skipping PSI tuning: lmkd is configured for legacy vmpressure (use_psi=false)");
            return false;
        }
        return true;
    }

    private void applyLmkdParamsNow(ClassLoader cl) {
        if (!this.inSystemServer || cl == null) {
            return;
        }
        // Each parameter is strictly gated on its own toggle + touched state so enabling one
        // option never sends or overwrites any other LMKD parameter.
        boolean bgKeepSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU;
        boolean wantBgKeep = bgKeepSupported && this.masterEnabled && this.lmkdBgKeeping;
        boolean sendBgKeep = bgKeepSupported && (wantBgKeep || this.lmkdBgKeepingTouched);

        boolean wantDisableCma = this.masterEnabled && this.lmkdDisableCmaSub;
        boolean sendCmaSub = wantDisableCma || this.lmkdCmaSubTouched;

        boolean wantFreelimit = this.masterEnabled && this.lmkdTuneFreelimit;
        boolean sendFreelimit = wantFreelimit || this.lmkdFreelimitTouched;

        boolean wantPsiMed = this.masterEnabled && this.lmkdTunePsiMedium;
        boolean sendPsiMed = wantPsiMed || this.lmkdPsiMediumTouched;

        boolean wantPsiCrit = this.masterEnabled && this.lmkdTunePsiCritical;
        boolean sendPsiCrit = wantPsiCrit || this.lmkdPsiCriticalTouched;

        if (!sendBgKeep && !sendCmaSub && !sendFreelimit && !sendPsiMed && !sendPsiCrit) {
            return;
        }
        if (!isUserspaceLmkdActive(cl)) {
            return;
        }
        if ((sendPsiMed || sendPsiCrit) && !isPsiMonitorSupported(cl)) {
            sendPsiMed = false;
            sendPsiCrit = false;
            if (!sendBgKeep && !sendCmaSub && !sendFreelimit) {
                return;
            }
        }
        try {
            Class<?> plClass = cl.loadClass("com.android.server.am.ProcessList");
            Method setParam = plClass.getDeclaredMethod("setLmkdParameter", int.class, int.class);
            setParam.setAccessible(true);

            StringBuilder summary = new StringBuilder();

            if (sendBgKeep) {
                int val = wantBgKeep ? 1 : (resolveStockSlmkBool(cl, "use_bg_keeping_policy", null, false) ? 1 : 0);
                setParam.invoke(null, LMK_PARAM_SET_BG_KEEPING, val);
                this.lmkdBgKeepingTouched = wantBgKeep;
                summary.append("bgKeeping=").append(val);
            }

            if (sendCmaSub) {
                int val = wantDisableCma ? 0
                        : (resolveStockSlmkBool(cl, "enable_cmarbinfree_sub", "LMK_ENABLE_CMARBINFREE_SUB", true) ? 1 : 0);
                setParam.invoke(null, LMK_PARAM_ENABLE_CMARBINFREE_SUB, val);
                this.lmkdCmaSubTouched = wantDisableCma;
                if (summary.length() > 0) summary.append(", ");
                summary.append("cmaRbinSub=").append(val);
            }

            if (sendFreelimit) {
                int val = wantFreelimit ? this.lmkdFreelimitVal
                        : resolveStockSlmkInt(cl, "freelimit_val", "LMK_FREELIMIT_VAL", 11);
                setParam.invoke(null, LMK_PARAM_FREELIMIT_VAL, val);
                this.lmkdFreelimitTouched = wantFreelimit;
                if (summary.length() > 0) summary.append(", ");
                summary.append("freelimitVal=").append(val);
            }

            if (sendPsiMed) {
                int rawVal = wantPsiMed ? this.lmkdPsiMediumMs
                        : resolveStockSlmkInt(cl, "psi_medium", "LMK_PSI_MEDIUM_TH", 70);
                int val = clamp(rawVal, 1, 999);
                setParam.invoke(null, LMK_PARAM_PSI_MEDIUM_TH, val);
                this.lmkdPsiMediumTouched = wantPsiMed;
                if (summary.length() > 0) summary.append(", ");
                summary.append("psiMediumMs=").append(val);
            }

            if (sendPsiCrit) {
                int rawVal = wantPsiCrit ? this.lmkdPsiCriticalMs
                        : resolveStockSlmkInt(cl, "psi_critical", "LMK_PSI_CRITICAL_TH", 120);
                int val = clamp(rawVal, 1, 999);
                setParam.invoke(null, LMK_PARAM_PSI_CRITICAL_TH, val);
                this.lmkdPsiCriticalTouched = wantPsiCrit;
                if (summary.length() > 0) summary.append(", ");
                summary.append("psiCriticalMs=").append(val);
            }

            log(Log.INFO, TAG, "Applied Native LMKD params (" + summary + ")");
        } catch (Throwable t) {
            log(Log.WARN, TAG, "Could not apply Native LMKD parameters", t);
        }
    }
}
