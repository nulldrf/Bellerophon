# Bellerophon

Modern **libxposed API 102** Xposed module for Samsung One UI that slays or tames aggressive **Chimera** and **SLMK** background app killing while leaving native `lmkd` and kernel OOM intact.

## Features
- **Simple Material You / Lawnchair-style Control UI**:
  - **Master switch** to toggle all hooks live
  - **Chimera mode**: **Disable** completely, **Tame** (custom Target Free RAM in MB + custom Protected LRU process count), or **Stock**
  - **Chimera extra toggles**: Block **QuickReclaim** pre-kills (Camera / Big Games) & **Device-Idle (Doze)** kills
  - **SLMK / DHA tuning**: Custom `BGSlotManager` `dha_cached_max` & `dha_empty_max` sliders (applied live), plus toggles to block **Camera/High-Res slot shrink** and **Camera LMKD kill boost** (opcode 13)
- **Live RemotePreferences + libxposed API 102 Hot Reload (`autoHotReload=true`)**: Reboot once after initial install; all UI changes apply immediately in `system_server` without rebooting, and APK updates hot-reload hooks in place.
- **Protective exception mode**: All hooks run with `ExceptionMode.PROTECTIVE` and individual `try/catch` guards.
- **Cache freezing compatible**: Does not touch cgroup/SIGSTOP freezer, `CachedAppOptimizer`, `ProcessList.setOomAdj`, or signal hooks.

## Requirements
- Rooted Samsung device with an Xposed framework supporting **libxposed API 102**
- Scope: `system` (System Framework)
