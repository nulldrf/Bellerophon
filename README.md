# Bellerophon

Modern **libxposed API 102** Xposed module for Samsung One UI that slays aggressive **Chimera** and **SLMK** background app killing while leaving native `lmkd` and kernel OOM intact.

## What it hooks (`system` / `system_server`)
- **Chimera (`com.android.server.chimera`)**
  - `AggressivePolicyHandler.executePolicy` → returns `0`
  - `ConservativePolicyHandler.executePolicy` → returns `0`
  - `PolicyHandler.quickKill` → no-op (disables Camera / Big Game QuickReclaim pre-kills)
  - `PolicyHandler.onDeviceIdle` → no-op (disables Doze idle kills)
- **SLMK (`com.android.server.bgslotmanager`)**
  - `BGSlotManager.changeBGSlot` → raises `originCachedMax = 32`, `originEmptyMax = 48`, clears `BGSlotState = 0`
  - `BGSlotManager.setCameraBGSlot` / `setHighResBGSlot` → no-ops
  - `CameraKillModeManager.doLmkdCameraKillMode` / `doReduceBackgroundCached` → no-ops (disables `lmkd` camera kill-boost opcode 13)

## Features
- **libxposed API 102 Hot Reload (`autoHotReload=true`)**: Reboot once after initial install; subsequent updates atomically replace hooks and re-apply `BGSlotManager` limits inside `system_server` without rebooting.
- **Protective exception mode**: All hooks run with `ExceptionMode.PROTECTIVE` and individual `try/catch` guards.
- **Cirno compatible**: Does not touch cgroup/SIGSTOP freezer, `CachedAppOptimizer`, `ProcessList.setOomAdj`, or signal hooks.

## Requirements
- Rooted Samsung device with an Xposed framework supporting **libxposed API 102**
- Scope: `system` (System Framework)
