package io.github.nulldrf.bellerophon;

/**
 * Shared preference group and keys used by both the UI app (via XposedService)
 * and the system_server hook (via XposedModule.getRemotePreferences).
 */
public final class Prefs {
    public static final String GROUP = "bellerophon";

    // Master switch
    public static final String KEY_MASTER_ENABLED = "master_enabled";
    public static final boolean DEF_MASTER_ENABLED = true;

    // Chimera mode: 0 = Disable, 1 = Tame, 2 = Stock
    public static final String KEY_CHIMERA_MODE = "chimera_mode";
    public static final int MODE_CHIMERA_DISABLE = 0;
    public static final int MODE_CHIMERA_TAME = 1;
    public static final int MODE_CHIMERA_STOCK = 2;
    public static final int DEF_CHIMERA_MODE = MODE_CHIMERA_DISABLE;

    // Chimera Tame tuning
    public static final String KEY_CHIMERA_TARGET_FREE_MB = "chimera_target_free_mb";
    public static final int DEF_CHIMERA_TARGET_FREE_MB = 350;
    public static final int MIN_CHIMERA_TARGET_FREE_MB = 100;
    public static final int MAX_CHIMERA_TARGET_FREE_MB = 1200;

    public static final String KEY_CHIMERA_PROTECTED_COUNT = "chimera_protected_count";
    public static final int DEF_CHIMERA_PROTECTED_COUNT = 18;
    public static final int MIN_CHIMERA_PROTECTED_COUNT = 4;
    public static final int MAX_CHIMERA_PROTECTED_COUNT = 32;

    // Chimera extra kills
    public static final String KEY_BLOCK_QUICK_RECLAIM = "block_quick_reclaim";
    public static final boolean DEF_BLOCK_QUICK_RECLAIM = true;

    public static final String KEY_BLOCK_DEVICE_IDLE = "block_device_idle";
    public static final boolean DEF_BLOCK_DEVICE_IDLE = true;

    // SLMK / DHA slot tuning
    public static final String KEY_SLMK_TUNE_SLOTS = "slmk_tune_slots";
    public static final boolean DEF_SLMK_TUNE_SLOTS = true;

    public static final String KEY_SLMK_CACHED_MAX = "slmk_cached_max";
    public static final int DEF_SLMK_CACHED_MAX = 32;
    public static final int MIN_SLMK_CACHED_MAX = 8;
    public static final int MAX_SLMK_CACHED_MAX = 64;

    public static final String KEY_SLMK_EMPTY_MAX = "slmk_empty_max";
    public static final int DEF_SLMK_EMPTY_MAX = 48;
    public static final int MIN_SLMK_EMPTY_MAX = 16;
    public static final int MAX_SLMK_EMPTY_MAX = 96;

    public static final String KEY_SLMK_BLOCK_SLOT_SHRINK = "slmk_block_slot_shrink";
    public static final boolean DEF_SLMK_BLOCK_SLOT_SHRINK = true;

    public static final String KEY_SLMK_BLOCK_CAM_KILL_BOOST = "slmk_block_cam_kill_boost";
    public static final boolean DEF_SLMK_BLOCK_CAM_KILL_BOOST = true;

    // Kernel VM tuning (CustomEFKManager + KillPolicyManager$SwappinessController)
    public static final String KEY_VM_LOCK_WATERMARK = "vm_lock_watermark";
    public static final boolean DEF_VM_LOCK_WATERMARK = false;

    public static final String KEY_VM_WATERMARK_SCALE = "vm_watermark_scale";
    public static final int DEF_VM_WATERMARK_SCALE = 10;
    public static final int MIN_VM_WATERMARK_SCALE = 10;
    public static final int MAX_VM_WATERMARK_SCALE = 200;

    public static final String KEY_VM_LOCK_SWAPPINESS = "vm_lock_swappiness";
    public static final boolean DEF_VM_LOCK_SWAPPINESS = false;

    public static final String KEY_VM_SWAPPINESS = "vm_swappiness";
    public static final int DEF_VM_SWAPPINESS = 100;
    public static final int MIN_VM_SWAPPINESS = 0;
    public static final int MAX_VM_SWAPPINESS = 200;

    // Native LMKD tuning via ProcessList.setLmkdParameter (opt-in, off by default)
    public static final String KEY_LMKD_BG_KEEPING = "lmkd_bg_keeping";
    public static final boolean DEF_LMKD_BG_KEEPING = false;

    public static final String KEY_LMKD_DISABLE_CMA_SUB = "lmkd_disable_cma_sub";
    public static final boolean DEF_LMKD_DISABLE_CMA_SUB = false;

    public static final String KEY_LMKD_TUNE_FREELIMIT = "lmkd_tune_freelimit";
    public static final boolean DEF_LMKD_TUNE_FREELIMIT = false;

    public static final String KEY_LMKD_FREELIMIT_VAL = "lmkd_freelimit_val";
    public static final int DEF_LMKD_FREELIMIT_VAL = 10;
    public static final int MIN_LMKD_FREELIMIT_VAL = 6;
    public static final int MAX_LMKD_FREELIMIT_VAL = 15;

    public static final String KEY_LMKD_TUNE_PSI_MEDIUM = "lmkd_tune_psi_medium";
    public static final boolean DEF_LMKD_TUNE_PSI_MEDIUM = false;

    public static final String KEY_LMKD_PSI_MEDIUM_MS = "lmkd_psi_medium_ms";
    public static final int DEF_LMKD_PSI_MEDIUM_MS = 120;
    public static final int MIN_LMKD_PSI_MEDIUM_MS = 50;
    public static final int MAX_LMKD_PSI_MEDIUM_MS = 500;

    public static final String KEY_LMKD_TUNE_PSI_CRITICAL = "lmkd_tune_psi_critical";
    public static final boolean DEF_LMKD_TUNE_PSI_CRITICAL = false;

    public static final String KEY_LMKD_PSI_CRITICAL_MS = "lmkd_psi_critical_ms";
    public static final int DEF_LMKD_PSI_CRITICAL_MS = 200;
    public static final int MIN_LMKD_PSI_CRITICAL_MS = 100;
    public static final int MAX_LMKD_PSI_CRITICAL_MS = 700;

    private Prefs() {
    }
}
