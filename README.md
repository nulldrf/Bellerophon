# Bellerophon

Modern **libxposed API 102** Xposed module for Samsung One UI that slays or tames aggressive **Chimera** and **SLMK** background app killing while leaving native `lmkd` and kernel OOM intact.

## Features
- **Material 3 Expressive Control UI**:
  - **Master switch** to toggle all hooks live
  - **Chimera mode**: **Disable** completely, **Tame** (custom Target Free RAM in MB + custom Protected LRU process count), or **Stock**
  - **Chimera extra toggles**: Block **QuickReclaim** pre-kills (Camera / Big Games) & **Device-Idle (Doze)** kills
  - **SLMK / DHA tuning**: Custom `BGSlotManager` / `DynamicHiddenApp` `dha_cached_max` & `dha_empty_max` sliders (applied live), plus toggles to block **Camera/High-Res slot shrink** and **Camera LMKD kill boost** (opcode 13)
  - **Kernel VM tuning**: Persistent `vm.watermark_scale_factor` lock (blocks `CustomEFKManager` dynamic overrides) and `vm.swappiness` lock (blocks `KillPolicyManager` dynamic overrides)
  - **Native LMKD tuning (opt-in)**: Live `/system/bin/lmkd` overrides via `ProcessList.setLmkdParameter` — Background Keeping Policy (`use_bg_keeping_policy`), CMA/Rbin free-RAM inclusion (`enable_cmarbinfree_sub`), custom free-limit watermark multiplier (`freelimit_val`, `0.6x–1.5x`), and PSI Medium / Critical stall thresholds (`psi_medium`, `psi_critical`) with automatic userspace-`lmkd` and kernel-PSI detection
- **Live RemotePreferences + libxposed API 102 Hot Reload (`autoHotReload=true`)**: Reboot once after initial install; all UI changes apply immediately in `system_server` without rebooting, and APK updates hot-reload hooks in place.
- **Protective exception mode**: All hooks run with `ExceptionMode.PROTECTIVE` and individual `try/catch` guards.
- **Cache freezing compatible**: Does not touch cgroup/SIGSTOP freezer, `CachedAppOptimizer`, `ProcessList.setOomAdj`, or signal hooks.

## Requirements
- Samsung device running **One UI 3–9 (Android 11–17)** with an Xposed framework supporting **libxposed API 102**
- Scope: `system` (System Framework)
