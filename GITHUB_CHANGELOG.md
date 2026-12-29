## Bellerophon v1.3.1
- **Hotfix (Theme / Dynamic Color):** Fixed Material You Color Palette not updating on Samsung One UI (Android 12+) by reading `system_accent1..3` / `system_neutral1..2` tonal resources directly instead of Samsung's un-updated API 34+ semantic tokens (Android 11 retains the default Material 3 Expressive blue theme)
- **Hotfix (Surface Background):** Switched `Scaffold` and `LargeFlexibleTopAppBar` from `surfaceContainerLowest` to palette-tinted `surface` so backgrounds and cards reflect the active accent palette instead of pure black/white
