package io.github.nulldrf.bellerophon

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.PhotoSizeSelectLarge
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material.icons.rounded.WaterDrop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.libxposed.service.XposedService
import io.github.nulldrf.bellerophon.ui.BellerophonTheme
import io.github.nulldrf.bellerophon.ui.ConnectedModeSelector
import io.github.nulldrf.bellerophon.ui.ExpandAndShrink
import io.github.nulldrf.bellerophon.ui.MainSwitchBanner
import io.github.nulldrf.bellerophon.ui.PreferenceGroup
import io.github.nulldrf.bellerophon.ui.SegmentedSliderItem
import io.github.nulldrf.bellerophon.ui.SegmentedSwitchItem
import io.github.nulldrf.bellerophon.ui.StatusBanner
import java.util.Locale

/**
 * Pure Material 3 Expressive control UI for Bellerophon.
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            BellerophonTheme {
                BellerophonScreen()
            }
        }
    }
}

private data class BellerophonUiState(
    val masterEnabled: Boolean = Prefs.DEF_MASTER_ENABLED,
    val chimeraMode: Int = Prefs.DEF_CHIMERA_MODE,
    val targetFreeMb: Int = Prefs.DEF_CHIMERA_TARGET_FREE_MB,
    val protectedCount: Int = Prefs.DEF_CHIMERA_PROTECTED_COUNT,
    val blockQuickReclaim: Boolean = Prefs.DEF_BLOCK_QUICK_RECLAIM,
    val blockDeviceIdle: Boolean = Prefs.DEF_BLOCK_DEVICE_IDLE,
    val tuneSlots: Boolean = Prefs.DEF_SLMK_TUNE_SLOTS,
    val cachedMax: Int = Prefs.DEF_SLMK_CACHED_MAX,
    val emptyMax: Int = Prefs.DEF_SLMK_EMPTY_MAX,
    val blockSlotShrink: Boolean = Prefs.DEF_SLMK_BLOCK_SLOT_SHRINK,
    val blockCamKillBoost: Boolean = Prefs.DEF_SLMK_BLOCK_CAM_KILL_BOOST,
    val vmLockWatermark: Boolean = Prefs.DEF_VM_LOCK_WATERMARK,
    val vmWatermarkScale: Int = Prefs.DEF_VM_WATERMARK_SCALE,
    val vmLockSwappiness: Boolean = Prefs.DEF_VM_LOCK_SWAPPINESS,
    val vmSwappiness: Int = Prefs.DEF_VM_SWAPPINESS,
    val lmkdBgKeeping: Boolean = Prefs.DEF_LMKD_BG_KEEPING,
    val lmkdDisableCmaSub: Boolean = Prefs.DEF_LMKD_DISABLE_CMA_SUB,
    val lmkdTuneFreelimit: Boolean = Prefs.DEF_LMKD_TUNE_FREELIMIT,
    val lmkdFreelimitVal: Int = Prefs.DEF_LMKD_FREELIMIT_VAL,
    val lmkdTunePsiMedium: Boolean = Prefs.DEF_LMKD_TUNE_PSI_MEDIUM,
    val lmkdPsiMediumMs: Int = Prefs.DEF_LMKD_PSI_MEDIUM_MS,
    val lmkdTunePsiCritical: Boolean = Prefs.DEF_LMKD_TUNE_PSI_CRITICAL,
    val lmkdPsiCriticalMs: Int = Prefs.DEF_LMKD_PSI_CRITICAL_MS,
)

private fun readState(sp: SharedPreferences): BellerophonUiState = BellerophonUiState(
    masterEnabled = sp.getBoolean(Prefs.KEY_MASTER_ENABLED, Prefs.DEF_MASTER_ENABLED),
    chimeraMode = sp.getInt(Prefs.KEY_CHIMERA_MODE, Prefs.DEF_CHIMERA_MODE),
    targetFreeMb = sp.getInt(Prefs.KEY_CHIMERA_TARGET_FREE_MB, Prefs.DEF_CHIMERA_TARGET_FREE_MB),
    protectedCount = sp.getInt(Prefs.KEY_CHIMERA_PROTECTED_COUNT, Prefs.DEF_CHIMERA_PROTECTED_COUNT),
    blockQuickReclaim = sp.getBoolean(Prefs.KEY_BLOCK_QUICK_RECLAIM, Prefs.DEF_BLOCK_QUICK_RECLAIM),
    blockDeviceIdle = sp.getBoolean(Prefs.KEY_BLOCK_DEVICE_IDLE, Prefs.DEF_BLOCK_DEVICE_IDLE),
    tuneSlots = sp.getBoolean(Prefs.KEY_SLMK_TUNE_SLOTS, Prefs.DEF_SLMK_TUNE_SLOTS),
    cachedMax = sp.getInt(Prefs.KEY_SLMK_CACHED_MAX, Prefs.DEF_SLMK_CACHED_MAX),
    emptyMax = sp.getInt(Prefs.KEY_SLMK_EMPTY_MAX, Prefs.DEF_SLMK_EMPTY_MAX),
    blockSlotShrink = sp.getBoolean(Prefs.KEY_SLMK_BLOCK_SLOT_SHRINK, Prefs.DEF_SLMK_BLOCK_SLOT_SHRINK),
    blockCamKillBoost = sp.getBoolean(Prefs.KEY_SLMK_BLOCK_CAM_KILL_BOOST, Prefs.DEF_SLMK_BLOCK_CAM_KILL_BOOST),
    vmLockWatermark = sp.getBoolean(Prefs.KEY_VM_LOCK_WATERMARK, Prefs.DEF_VM_LOCK_WATERMARK),
    vmWatermarkScale = sp.getInt(Prefs.KEY_VM_WATERMARK_SCALE, Prefs.DEF_VM_WATERMARK_SCALE),
    vmLockSwappiness = sp.getBoolean(Prefs.KEY_VM_LOCK_SWAPPINESS, Prefs.DEF_VM_LOCK_SWAPPINESS),
    vmSwappiness = sp.getInt(Prefs.KEY_VM_SWAPPINESS, Prefs.DEF_VM_SWAPPINESS),
    lmkdBgKeeping = sp.getBoolean(Prefs.KEY_LMKD_BG_KEEPING, Prefs.DEF_LMKD_BG_KEEPING),
    lmkdDisableCmaSub = sp.getBoolean(Prefs.KEY_LMKD_DISABLE_CMA_SUB, Prefs.DEF_LMKD_DISABLE_CMA_SUB),
    lmkdTuneFreelimit = sp.getBoolean(Prefs.KEY_LMKD_TUNE_FREELIMIT, Prefs.DEF_LMKD_TUNE_FREELIMIT),
    lmkdFreelimitVal = sp.getInt(Prefs.KEY_LMKD_FREELIMIT_VAL, Prefs.DEF_LMKD_FREELIMIT_VAL),
    lmkdTunePsiMedium = sp.getBoolean(Prefs.KEY_LMKD_TUNE_PSI_MEDIUM, Prefs.DEF_LMKD_TUNE_PSI_MEDIUM),
    lmkdPsiMediumMs = sp.getInt(Prefs.KEY_LMKD_PSI_MEDIUM_MS, Prefs.DEF_LMKD_PSI_MEDIUM_MS),
    lmkdTunePsiCritical = sp.getBoolean(Prefs.KEY_LMKD_TUNE_PSI_CRITICAL, Prefs.DEF_LMKD_TUNE_PSI_CRITICAL),
    lmkdPsiCriticalMs = sp.getInt(Prefs.KEY_LMKD_PSI_CRITICAL_MS, Prefs.DEF_LMKD_PSI_CRITICAL_MS),
)

private fun readSystemPropSafe(key: String): String = runCatching {
    val spClass = Class.forName("android.os.SystemProperties")
    val getMethod = spClass.getDeclaredMethod("get", String::class.java, String::class.java)
    (getMethod.invoke(null, key, "") as? String).orEmpty()
}.getOrDefault("")

/**
 * Best-effort UI check for custom One UI ports using legacy kernel LMK or vmpressure.
 * Only returns false on explicit negative signals (never on SELinux-hidden empty values);
 * system_server enforces the authoritative runtime gate including /proc/pressure/memory.
 */
private fun detectLmkdUiStatus(): Pair<Boolean, Boolean> {
    val lmkdSvc = readSystemPropSafe("init.svc.lmkd")
    val lmkdAvailable = !lmkdSvc.equals("stopped", ignoreCase = true)
    val psiEnabled = lmkdAvailable
        && !readSystemPropSafe("ro.slmk.use_psi").equals("false", ignoreCase = true)
        && !readSystemPropSafe("ro.lmk.use_psi").equals("false", ignoreCase = true)
    return lmkdAvailable to psiEnabled
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun BellerophonScreen() {
    val context = LocalContext.current
    val localFallbackPrefs = remember {
        context.getSharedPreferences("${Prefs.GROUP}_local", Context.MODE_PRIVATE)
    }

    var activeService by remember { mutableStateOf(BellerophonApp.getActiveService()) }
    var activePrefs by remember { mutableStateOf<SharedPreferences>(localFallbackPrefs) }
    var targetCount by remember { mutableIntStateOf(0) }
    var state by remember { mutableStateOf(readState(localFallbackPrefs)) }

    DisposableEffect(Unit) {
        val listener = BellerophonApp.ServiceStateListener { svc ->
            (context as? ComponentActivity)?.runOnUiThread {
                activeService = svc
                if (svc != null) {
                    val hasRemote = (svc.frameworkProperties and XposedService.PROP_CAP_REMOTE) != 0L
                    val sp = if (hasRemote) svc.getRemotePreferences(Prefs.GROUP) else localFallbackPrefs
                    activePrefs = sp
                    state = readState(sp)
                    targetCount = if (svc.apiVersion >= XposedService.API_102) {
                        runCatching { svc.runningTargets.size }.getOrDefault(0)
                    } else {
                        0
                    }
                } else {
                    activePrefs = localFallbackPrefs
                    targetCount = 0
                }
            }
        }
        BellerophonApp.addServiceStateListener(listener, true)
        onDispose { BellerophonApp.removeServiceStateListener(listener) }
    }

    fun update(transform: BellerophonUiState.() -> BellerophonUiState, write: SharedPreferences.Editor.() -> Unit) {
        state = state.transform()
        activePrefs.edit().apply(write).apply()
    }

    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val service = activeService
    val isConnected = service != null
    val canHotReload = service != null && service.apiVersion >= XposedService.API_102

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            LargeFlexibleTopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.app_name),
                        fontWeight = FontWeight.SemiBold,
                    )
                },
                subtitle = {
                    Text(text = "Samsung Chimera & SLMK Control")
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                ),
                scrollBehavior = scrollBehavior,
            )
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                top = innerPadding.calculateTopPadding() + 8.dp,
                bottom = innerPadding.calculateBottomPadding() + 28.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 1. Live Xposed Service Status Banner
            item {
                if (isConnected) {
                    val hasRemote = (service.frameworkProperties and XposedService.PROP_CAP_REMOTE) != 0L
                    StatusBanner(
                        title = "Active · ${service.frameworkName} (API ${service.apiVersion})",
                        subtitle = if (hasRemote) {
                            "RemotePreferences live · $targetCount active target(s). Changes apply immediately."
                        } else {
                            "Connected without RemotePreferences support."
                        },
                        icon = Icons.Rounded.CheckCircle,
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                } else {
                    StatusBanner(
                        title = "Xposed service not connected",
                        subtitle = "Enable Bellerophon for System Framework (system) and reboot once.",
                        icon = Icons.Rounded.Warning,
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    )
                }
            }

            // 2. MainSwitch Banner
            item {
                MainSwitchBanner(
                    title = "Enable Bellerophon",
                    checked = state.masterEnabled,
                    onCheckedChange = { checked ->
                        update(
                            transform = { copy(masterEnabled = checked) },
                            write = { putBoolean(Prefs.KEY_MASTER_ENABLED, checked) },
                        )
                    },
                )
            }

            // 3. Chimera Policy Group
            item {
                val showTame = state.chimeraMode == Prefs.MODE_CHIMERA_TAME
                val totalItems = if (showTame) 5 else 3
                var idx = 0

                PreferenceGroup(heading = "Chimera Policy") {
                    // Mode selector inside a segmented list item with ConnectedButtonGroup
                    SegmentedListItem(
                        onClick = {},
                        enabled = state.masterEnabled,
                        shapes = ListItemDefaults.segmentedShapes(index = idx++, count = totalItems),
                        colors = ListItemDefaults.segmentedColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainer,
                            disabledContainerColor = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.6f),
                        ),
                        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
                        content = {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                Text(
                                    text = "Operating Mode",
                                    style = MaterialTheme.typography.bodyLarge,
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = when (state.chimeraMode) {
                                        Prefs.MODE_CHIMERA_DISABLE -> "Block all aggressive, conservative & PMM critical sweeps (lmkd stays active)."
                                        Prefs.MODE_CHIMERA_TAME -> "Keep Chimera as a light safety net with custom target free RAM & protected count."
                                        else -> "Leave Chimera policy handler untouched."
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Spacer(modifier = Modifier.height(12.dp))
                                ConnectedModeSelector(
                                    options = listOf("Disable", "Tame", "Stock"),
                                    selectedIndex = state.chimeraMode.coerceIn(0, 2),
                                    enabled = state.masterEnabled,
                                    onSelect = { mode ->
                                        update(
                                            transform = { copy(chimeraMode = mode) },
                                            write = { putInt(Prefs.KEY_CHIMERA_MODE, mode) },
                                        )
                                    },
                                )
                            }
                        },
                    )

                    if (showTame) {
                        SegmentedSliderItem(
                            title = "Target Free RAM",
                            description = "Stock 6 GB is 1100 MB. Lower values let zRAM & recents work.",
                            value = state.targetFreeMb,
                            valueRange = Prefs.MIN_CHIMERA_TARGET_FREE_MB..Prefs.MAX_CHIMERA_TARGET_FREE_MB,
                            step = 50,
                            unitSuffix = " MB",
                            enabled = state.masterEnabled,
                            index = idx++,
                            count = totalItems,
                            onValueCommit = { v ->
                                update(
                                    transform = { copy(targetFreeMb = v) },
                                    write = { putInt(Prefs.KEY_CHIMERA_TARGET_FREE_MB, v) },
                                )
                            },
                        )

                        SegmentedSliderItem(
                            title = "Protected LRU Processes",
                            description = "Recent processes shielded on Home & LMKD triggers (stock: 9).",
                            value = state.protectedCount,
                            valueRange = Prefs.MIN_CHIMERA_PROTECTED_COUNT..Prefs.MAX_CHIMERA_PROTECTED_COUNT,
                            step = 1,
                            unitSuffix = " procs",
                            enabled = state.masterEnabled,
                            index = idx++,
                            count = totalItems,
                            onValueCommit = { v ->
                                update(
                                    transform = { copy(protectedCount = v) },
                                    write = { putInt(Prefs.KEY_CHIMERA_PROTECTED_COUNT, v) },
                                )
                            },
                        )
                    }

                    SegmentedSwitchItem(
                        title = "Block QuickReclaim Pre-Kills",
                        description = "Stop instant kills when launching Camera or heavy games",
                        icon = Icons.Rounded.Bolt,
                        checked = state.blockQuickReclaim,
                        enabled = state.masterEnabled,
                        index = idx++,
                        count = totalItems,
                        onCheckedChange = { checked ->
                            update(
                                transform = { copy(blockQuickReclaim = checked) },
                                write = { putBoolean(Prefs.KEY_BLOCK_QUICK_RECLAIM, checked) },
                            )
                        },
                    )

                    SegmentedSwitchItem(
                        title = "Block Device-Idle (Doze) Kills",
                        description = "Stop Chimera killing apps & native processes during deep sleep",
                        icon = Icons.Rounded.Bedtime,
                        checked = state.blockDeviceIdle,
                        enabled = state.masterEnabled,
                        index = idx,
                        count = totalItems,
                        onCheckedChange = { checked ->
                            update(
                                transform = { copy(blockDeviceIdle = checked) },
                                write = { putBoolean(Prefs.KEY_BLOCK_DEVICE_IDLE, checked) },
                            )
                        },
                    )
                }
            }

            // 4. SLMK & Background Slots Group
            item {
                val showSliders = state.tuneSlots
                val totalItems = if (showSliders) 5 else 3
                var idx = 0

                PreferenceGroup(heading = "SLMK & Background Slots") {
                    SegmentedSwitchItem(
                        title = "Custom BGSlotManager Caps",
                        description = "Override Samsung DHA cached & empty process slot ceilings live",
                        icon = Icons.Rounded.Memory,
                        checked = state.tuneSlots,
                        enabled = state.masterEnabled,
                        index = idx++,
                        count = totalItems,
                        onCheckedChange = { checked ->
                            update(
                                transform = { copy(tuneSlots = checked) },
                                write = { putBoolean(Prefs.KEY_SLMK_TUNE_SLOTS, checked) },
                            )
                        },
                    )

                    if (showSliders) {
                        SegmentedSliderItem(
                            title = "Max Cached Apps (dha_cached_max)",
                            description = "Stock: 8 (4 GB), 14 (6 GB), 20 (8 GB+)",
                            value = state.cachedMax,
                            valueRange = Prefs.MIN_SLMK_CACHED_MAX..Prefs.MAX_SLMK_CACHED_MAX,
                            step = 2,
                            unitSuffix = " apps",
                            enabled = state.masterEnabled,
                            index = idx++,
                            count = totalItems,
                            onValueCommit = { v ->
                                update(
                                    transform = { copy(cachedMax = v) },
                                    write = { putInt(Prefs.KEY_SLMK_CACHED_MAX, v) },
                                )
                            },
                        )

                        SegmentedSliderItem(
                            title = "Max Empty Apps (dha_empty_max)",
                            description = "Stock: 18 (4 GB), 30 (6 GB), 32 (8 GB+)",
                            value = state.emptyMax,
                            valueRange = Prefs.MIN_SLMK_EMPTY_MAX..Prefs.MAX_SLMK_EMPTY_MAX,
                            step = 4,
                            unitSuffix = " apps",
                            enabled = state.masterEnabled,
                            index = idx++,
                            count = totalItems,
                            onValueCommit = { v ->
                                update(
                                    transform = { copy(emptyMax = v) },
                                    write = { putInt(Prefs.KEY_SLMK_EMPTY_MAX, v) },
                                )
                            },
                        )
                    }

                    SegmentedSwitchItem(
                        title = "Block Camera & High-Res Shrink",
                        description = "Prevent Camera or WQHD+ mode from cutting cached/empty slots",
                        icon = Icons.Rounded.PhotoSizeSelectLarge,
                        checked = state.blockSlotShrink,
                        enabled = state.masterEnabled,
                        index = idx++,
                        count = totalItems,
                        onCheckedChange = { checked ->
                            update(
                                transform = { copy(blockSlotShrink = checked) },
                                write = { putBoolean(Prefs.KEY_SLMK_BLOCK_SLOT_SHRINK, checked) },
                            )
                        },
                    )

                    SegmentedSwitchItem(
                        title = "Block Camera LMKD Kill Boost",
                        description = "Stop CameraKillModeManager sending opcode 13 kill-boost to lmkd",
                        icon = Icons.Rounded.CameraAlt,
                        checked = state.blockCamKillBoost,
                        enabled = state.masterEnabled,
                        index = idx,
                        count = totalItems,
                        onCheckedChange = { checked ->
                            update(
                                transform = { copy(blockCamKillBoost = checked) },
                                write = { putBoolean(Prefs.KEY_SLMK_BLOCK_CAM_KILL_BOOST, checked) },
                            )
                        },
                    )
                }
            }

            // 5. Kernel VM Tuning Group (Watermark Scale Factor & Swappiness)
            item {
                val showWm = state.vmLockWatermark
                val showSwap = state.vmLockSwappiness
                val totalItems = 2 + (if (showWm) 1 else 0) + (if (showSwap) 1 else 0)
                var idx = 0

                PreferenceGroup(heading = "Kernel VM Tuning") {
                    SegmentedSwitchItem(
                        title = "Lock Watermark Scale Factor",
                        description = "Stop CustomEFKManager from dynamically overriding vm.watermark_scale_factor",
                        icon = Icons.Rounded.WaterDrop,
                        checked = state.vmLockWatermark,
                        enabled = state.masterEnabled,
                        index = idx++,
                        count = totalItems,
                        onCheckedChange = { checked ->
                            update(
                                transform = { copy(vmLockWatermark = checked) },
                                write = { putBoolean(Prefs.KEY_VM_LOCK_WATERMARK, checked) },
                            )
                        },
                    )

                    if (showWm) {
                        SegmentedSliderItem(
                            title = "Watermark Scale Factor",
                            description = "Sets sys.sysctl.watermark_scale_factor (Linux default: 10)",
                            value = state.vmWatermarkScale,
                            valueRange = Prefs.MIN_VM_WATERMARK_SCALE..Prefs.MAX_VM_WATERMARK_SCALE,
                            step = 5,
                            unitSuffix = "",
                            enabled = state.masterEnabled,
                            index = idx++,
                            count = totalItems,
                            onValueCommit = { v ->
                                update(
                                    transform = { copy(vmWatermarkScale = v) },
                                    write = { putInt(Prefs.KEY_VM_WATERMARK_SCALE, v) },
                                )
                            },
                        )
                    }

                    SegmentedSwitchItem(
                        title = "Lock Swappiness",
                        description = "Stop KillPolicyManager from dynamically overriding vm.swappiness",
                        icon = Icons.Rounded.SwapHoriz,
                        checked = state.vmLockSwappiness,
                        enabled = state.masterEnabled,
                        index = idx++,
                        count = totalItems,
                        onCheckedChange = { checked ->
                            update(
                                transform = { copy(vmLockSwappiness = checked) },
                                write = { putBoolean(Prefs.KEY_VM_LOCK_SWAPPINESS, checked) },
                            )
                        },
                    )

                    if (showSwap) {
                        SegmentedSliderItem(
                            title = "Swappiness (vm.swappiness)",
                            description = "Higher values favor zRAM swap over dropping cache (0–200)",
                            value = state.vmSwappiness,
                            valueRange = Prefs.MIN_VM_SWAPPINESS..Prefs.MAX_VM_SWAPPINESS,
                            step = 10,
                            unitSuffix = "",
                            enabled = state.masterEnabled,
                            index = idx,
                            count = totalItems,
                            onValueCommit = { v ->
                                update(
                                    transform = { copy(vmSwappiness = v) },
                                    write = { putInt(Prefs.KEY_VM_SWAPPINESS, v) },
                                )
                            },
                        )
                    }
                }
            }

            // 6. Native LMKD Tuning (live socket parameters via ProcessList.setLmkdParameter — off by default)
            item {
                val (lmkdAvailable, psiSupported) = remember { detectLmkdUiStatus() }
                val bgKeepingSupported = lmkdAvailable && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                val showFreelimit = lmkdAvailable && state.lmkdTuneFreelimit
                val showPsiMed = psiSupported && state.lmkdTunePsiMedium
                val showPsiCrit = psiSupported && state.lmkdTunePsiCritical
                val totalItems = 5 +
                    (if (showFreelimit) 1 else 0) +
                    (if (showPsiMed) 1 else 0) +
                    (if (showPsiCrit) 1 else 0)
                var idx = 0

                PreferenceGroup(
                    heading = "Native LMKD",
                ) {
                    SegmentedSwitchItem(
                        title = "Background Keeping Policy",
                        description = when {
                            !lmkdAvailable -> "Userspace lmkd not active (legacy kernel LMK)"
                            bgKeepingSupported -> "Relaxes medium-pressure background kills while keeping critical OOM protection"
                            else -> "Requires Android 13+ (One UI 5+)"
                        },
                        icon = Icons.Rounded.Shield,
                        checked = bgKeepingSupported && state.lmkdBgKeeping,
                        enabled = state.masterEnabled && bgKeepingSupported,
                        index = idx++,
                        count = totalItems,
                        onCheckedChange = { checked ->
                            update(
                                transform = { copy(lmkdBgKeeping = checked) },
                                write = { putBoolean(Prefs.KEY_LMKD_BG_KEEPING, checked) },
                            )
                        },
                    )

                    SegmentedSwitchItem(
                        title = "Include CMA/Rbin in Free RAM",
                        description = if (lmkdAvailable) {
                            "Stop lmkd from subtracting Samsung CMA/Rbin reserved pages from available free memory"
                        } else {
                            "Userspace lmkd not active (legacy kernel LMK)"
                        },
                        icon = Icons.Rounded.Memory,
                        checked = lmkdAvailable && state.lmkdDisableCmaSub,
                        enabled = state.masterEnabled && lmkdAvailable,
                        index = idx++,
                        count = totalItems,
                        onCheckedChange = { checked ->
                            update(
                                transform = { copy(lmkdDisableCmaSub = checked) },
                                write = { putBoolean(Prefs.KEY_LMKD_DISABLE_CMA_SUB, checked) },
                            )
                        },
                    )

                    SegmentedSwitchItem(
                        title = "Custom Free-Limit Scale",
                        description = if (lmkdAvailable) {
                            "Override Samsung's free-RAM watermark multiplier (stock: 1.1x–1.2x)"
                        } else {
                            "Userspace lmkd not active (legacy kernel LMK)"
                        },
                        icon = Icons.Rounded.Tune,
                        checked = lmkdAvailable && state.lmkdTuneFreelimit,
                        enabled = state.masterEnabled && lmkdAvailable,
                        index = idx++,
                        count = totalItems,
                        onCheckedChange = { checked ->
                            update(
                                transform = { copy(lmkdTuneFreelimit = checked) },
                                write = { putBoolean(Prefs.KEY_LMKD_TUNE_FREELIMIT, checked) },
                            )
                        },
                    )

                    if (showFreelimit) {
                        SegmentedSliderItem(
                            title = "Free-Limit Multiplier",
                            description = "Lower values let RAM fill further before lmkd kills (1.0x = standard watermark)",
                            value = state.lmkdFreelimitVal,
                            valueRange = Prefs.MIN_LMKD_FREELIMIT_VAL..Prefs.MAX_LMKD_FREELIMIT_VAL,
                            step = 1,
                            unitSuffix = "",
                            enabled = state.masterEnabled,
                            index = idx++,
                            count = totalItems,
                            valueFormatter = { v -> String.format(Locale.US, "%.1fx", v / 10.0) },
                            onValueCommit = { v ->
                                update(
                                    transform = { copy(lmkdFreelimitVal = v) },
                                    write = { putInt(Prefs.KEY_LMKD_FREELIMIT_VAL, v) },
                                )
                            },
                        )
                    }

                    SegmentedSwitchItem(
                        title = "Custom PSI Medium Threshold",
                        description = if (psiSupported) {
                            "Override lmkd medium-pressure stall trigger (stock: 70 ms)"
                        } else {
                            "Requires userspace lmkd with kernel PSI enabled"
                        },
                        icon = Icons.Rounded.Speed,
                        checked = psiSupported && state.lmkdTunePsiMedium,
                        enabled = state.masterEnabled && psiSupported,
                        index = idx++,
                        count = totalItems,
                        onCheckedChange = { checked ->
                            update(
                                transform = { copy(lmkdTunePsiMedium = checked) },
                                write = { putBoolean(Prefs.KEY_LMKD_TUNE_PSI_MEDIUM, checked) },
                            )
                        },
                    )

                    if (showPsiMed) {
                        SegmentedSliderItem(
                            title = "PSI Medium Stall",
                            description = "Higher ms tolerates brief app-launch & zRAM spikes (50–500 ms)",
                            value = state.lmkdPsiMediumMs,
                            valueRange = Prefs.MIN_LMKD_PSI_MEDIUM_MS..Prefs.MAX_LMKD_PSI_MEDIUM_MS,
                            step = 10,
                            unitSuffix = " ms",
                            enabled = state.masterEnabled,
                            index = idx++,
                            count = totalItems,
                            onValueCommit = { v ->
                                update(
                                    transform = { copy(lmkdPsiMediumMs = v) },
                                    write = { putInt(Prefs.KEY_LMKD_PSI_MEDIUM_MS, v) },
                                )
                            },
                        )
                    }

                    SegmentedSwitchItem(
                        title = "Custom PSI Critical Threshold",
                        description = if (psiSupported) {
                            "Override lmkd critical-pressure stall trigger (stock: 120–150 ms)"
                        } else {
                            "Requires userspace lmkd with kernel PSI enabled"
                        },
                        icon = Icons.Rounded.Warning,
                        checked = psiSupported && state.lmkdTunePsiCritical,
                        enabled = state.masterEnabled && psiSupported,
                        index = idx++,
                        count = totalItems,
                        onCheckedChange = { checked ->
                            update(
                                transform = { copy(lmkdTunePsiCritical = checked) },
                                write = { putBoolean(Prefs.KEY_LMKD_TUNE_PSI_CRITICAL, checked) },
                            )
                        },
                    )

                    if (showPsiCrit) {
                        SegmentedSliderItem(
                            title = "PSI Critical Stall",
                            description = "Higher ms delays critical kills while keeping OOM recovery active (100–700 ms)",
                            value = state.lmkdPsiCriticalMs,
                            valueRange = Prefs.MIN_LMKD_PSI_CRITICAL_MS..Prefs.MAX_LMKD_PSI_CRITICAL_MS,
                            step = 10,
                            unitSuffix = " ms",
                            enabled = state.masterEnabled,
                            index = idx++,
                            count = totalItems,
                            onValueCommit = { v ->
                                update(
                                    transform = { copy(lmkdPsiCriticalMs = v) },
                                    write = { putInt(Prefs.KEY_LMKD_PSI_CRITICAL_MS, v) },
                                )
                            },
                        )
                    }
                }
            }

            // 7. Expressive Action Buttons (Hot Reload + Reset Defaults)
            item {
                ExpandAndShrink(visible = true) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Button(
                            onClick = {
                                val svc = activeService
                                if (svc == null || svc.apiVersion < XposedService.API_102) {
                                    Toast.makeText(context, "Requires libxposed API 102", Toast.LENGTH_SHORT).show()
                                    return@Button
                                }
                                runCatching {
                                    val targets = svc.runningTargets.filter { it.uid == Process.SYSTEM_UID }
                                    if (targets.isEmpty()) {
                                        Toast.makeText(
                                            context,
                                            "No active system_server target (reboot once after first install)",
                                            Toast.LENGTH_LONG,
                                        ).show()
                                    } else {
                                        targets.forEach { target ->
                                            svc.hotReloadModule(target, null) { reloaded, result ->
                                                (context as? ComponentActivity)?.runOnUiThread {
                                                    Toast.makeText(
                                                        context,
                                                        "Hot reload (${reloaded.processName}): ${result.status()}",
                                                        Toast.LENGTH_SHORT,
                                                    ).show()
                                                }
                                            }
                                        }
                                    }
                                }.onFailure { err ->
                                    Toast.makeText(context, "Hot reload failed: ${err.message}", Toast.LENGTH_LONG).show()
                                }
                            },
                            enabled = canHotReload,
                            shapes = ButtonDefaults.shapes(),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Hot Reload")
                        }

                        FilledTonalButton(
                            onClick = {
                                val defaults = BellerophonUiState()
                                state = defaults
                                activePrefs.edit()
                                    .putBoolean(Prefs.KEY_MASTER_ENABLED, defaults.masterEnabled)
                                    .putInt(Prefs.KEY_CHIMERA_MODE, defaults.chimeraMode)
                                    .putInt(Prefs.KEY_CHIMERA_TARGET_FREE_MB, defaults.targetFreeMb)
                                    .putInt(Prefs.KEY_CHIMERA_PROTECTED_COUNT, defaults.protectedCount)
                                    .putBoolean(Prefs.KEY_BLOCK_QUICK_RECLAIM, defaults.blockQuickReclaim)
                                    .putBoolean(Prefs.KEY_BLOCK_DEVICE_IDLE, defaults.blockDeviceIdle)
                                    .putBoolean(Prefs.KEY_SLMK_TUNE_SLOTS, defaults.tuneSlots)
                                    .putInt(Prefs.KEY_SLMK_CACHED_MAX, defaults.cachedMax)
                                    .putInt(Prefs.KEY_SLMK_EMPTY_MAX, defaults.emptyMax)
                                    .putBoolean(Prefs.KEY_SLMK_BLOCK_SLOT_SHRINK, defaults.blockSlotShrink)
                                    .putBoolean(Prefs.KEY_SLMK_BLOCK_CAM_KILL_BOOST, defaults.blockCamKillBoost)
                                    .putBoolean(Prefs.KEY_VM_LOCK_WATERMARK, defaults.vmLockWatermark)
                                    .putInt(Prefs.KEY_VM_WATERMARK_SCALE, defaults.vmWatermarkScale)
                                    .putBoolean(Prefs.KEY_VM_LOCK_SWAPPINESS, defaults.vmLockSwappiness)
                                    .putInt(Prefs.KEY_VM_SWAPPINESS, defaults.vmSwappiness)
                                    .putBoolean(Prefs.KEY_LMKD_BG_KEEPING, defaults.lmkdBgKeeping)
                                    .putBoolean(Prefs.KEY_LMKD_DISABLE_CMA_SUB, defaults.lmkdDisableCmaSub)
                                    .putBoolean(Prefs.KEY_LMKD_TUNE_FREELIMIT, defaults.lmkdTuneFreelimit)
                                    .putInt(Prefs.KEY_LMKD_FREELIMIT_VAL, defaults.lmkdFreelimitVal)
                                    .putBoolean(Prefs.KEY_LMKD_TUNE_PSI_MEDIUM, defaults.lmkdTunePsiMedium)
                                    .putInt(Prefs.KEY_LMKD_PSI_MEDIUM_MS, defaults.lmkdPsiMediumMs)
                                    .putBoolean(Prefs.KEY_LMKD_TUNE_PSI_CRITICAL, defaults.lmkdTunePsiCritical)
                                    .putInt(Prefs.KEY_LMKD_PSI_CRITICAL_MS, defaults.lmkdPsiCriticalMs)
                                    .apply()
                                Toast.makeText(context, "Defaults restored", Toast.LENGTH_SHORT).show()
                            },
                            shapes = ButtonDefaults.shapes(),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.RestartAlt,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Reset")
                        }
                    }
                }
            }
        }
    }
}
