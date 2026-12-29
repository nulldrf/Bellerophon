## Bellerophon v1.4.0
- **Native LMKD Live Tuning (opt-in, off by default):** Control Samsung's native `/system/bin/lmkd` daemon live via `ProcessList.setLmkdParameter` without rebooting — verified across Android 11–16 (One UI 3–8):
  - **Background Keeping Policy** (`use_bg_keeping_policy`, Android 13+ / One UI 5+): relaxes medium-pressure background kills while preserving critical OOM protection
  - **Include CMA/Rbin in Free RAM** (`enable_cmarbinfree_sub`): stops `lmkd` from subtracting Samsung CMA/Rbin reserved pages from available free memory
  - **Custom Free-Limit Scale** (`freelimit_val`, `0.6x–1.5x`): overrides Samsung's free-RAM watermark multiplier (stock `1.1x–1.2x`)
- **Strict Per-Option Gating & Exact Stock Restoration:** Each Native LMKD toggle tracks its own state independently (persisted across API 102 hot reloads), restores the device's exact stock `ro.slmk.*` / `persist.device_config.slmkd_native.*` value when turned off or reset, and automatically gates `use_bg_keeping_policy` to Android 13+
- **Hardened Process Isolation & SLMK Independence:** Added `inSystemServer` guards on all live-apply helpers, filtered Hot Reload targets to `SYSTEM_UID`, and decoupled **Block Camera & High-Res Shrink** from **Custom BGSlotManager Caps** on One UI 7–8
