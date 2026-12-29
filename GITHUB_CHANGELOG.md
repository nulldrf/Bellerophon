## Bellerophon v1.3.0
- Full **One UI 3–8 (Android 11–16)** hook compatibility verified across Samsung `services.jar` builds:
  - **One UI 3 (Android 11):** Added `ipm.chimera` (`ChimeraPolicyHandler` & `ChimeraStrategy`) and `DynamicHiddenApp` slot/camera fallback hooks
  - **One UI 4 (Android 12):** Fixed `void`-returning `executePolicy` handling and `DynamicHiddenApp` slot/camera fallback hooks
  - **One UI 5 (Android 13):** Added 0-arg `CustomEFKManager.getCurWatermarkFactorScale()` overload support
  - **One UI 7 & 8 (Android 15–16):** Added R8-inlined fallback hooks for `PolicyHandler.onAppLaunchIntent` (QuickReclaim), `PolicyHandler.onQuotaKill`, `PolicyHandler.<init>` → `mChimeraStrategy` (Tame mode), `CameraKillModeManager.onCameraDeviceStateChanged`, `CustomEFKManager` timers + `isBlockDecEFK`, `KillPolicyManager.changePolicy`, and `ActivityManagerService.finishBooting`
- **Kernel VM tuning:** Persistent `vm.watermark_scale_factor` lock and `vm.swappiness` lock
- **Fix:** Live SLMK slot slider/toggle re-apply now routes through the hooked `changeBGSlot` / `updateDefaultCachedMAX` path immediately
- Pure Material 3 Expressive Jetpack Compose UI with live `RemotePreferences` sync and libxposed API 102 hot reload
- Cache freezing compatible (no freezer, `CachedAppOptimizer`, or `setOomAdj` hooks)
