package io.github.nulldrf.bellerophon.ui

import android.content.Context
import android.os.Build
import androidx.annotation.ColorRes
import androidx.annotation.RequiresApi
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.expressiveLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun BellerophonTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val colorScheme = when {
        // On Samsung One UI (Android 12+), build the M3 scheme directly from system_accent1..3
        // and system_neutral1..2 with subtle palette-tinted surfaces (Samsung's system_neutral1
        // is pure achromatic black/white and API 34+ system_primary_* can stay stuck at blue).
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            Build.MANUFACTURER.equals("samsung", ignoreCase = true) -> {
            if (darkTheme) samsungDynamicDarkColorScheme(context)
            else samsungDynamicLightColorScheme(context)
        }
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        // Android 11 (API 30): default Material 3 Expressive scheme
        darkTheme -> darkColorScheme()
        else -> expressiveLightColorScheme()
    }

    MaterialExpressiveTheme(
        colorScheme = colorScheme,
        motionScheme = MotionScheme.expressive(),
        content = content,
    )
}

@RequiresApi(Build.VERSION_CODES.S)
private fun Context.sysColor(@ColorRes id: Int): Color = Color(getColor(id))

@RequiresApi(Build.VERSION_CODES.S)
private fun samsungDynamicLightColorScheme(context: Context): ColorScheme {
    val a100 = context.sysColor(android.R.color.system_accent1_100)

    val n0 = context.sysColor(android.R.color.system_neutral1_0)
    val n10 = context.sysColor(android.R.color.system_neutral1_10)
    val n50 = context.sysColor(android.R.color.system_neutral1_50)
    val n100 = context.sysColor(android.R.color.system_neutral1_100)
    val n200 = context.sysColor(android.R.color.system_neutral1_200)
    val n800 = context.sysColor(android.R.color.system_neutral1_800)
    val n900 = context.sysColor(android.R.color.system_neutral1_900)
    val n1000 = context.sysColor(android.R.color.system_neutral1_1000)

    val nv100 = context.sysColor(android.R.color.system_neutral2_100)
    val nv200 = context.sysColor(android.R.color.system_neutral2_200)
    val nv500 = context.sysColor(android.R.color.system_neutral2_500)
    val nv700 = context.sysColor(android.R.color.system_neutral2_700)

    val surfaceTone = lerp(lerp(n10, n50, 0.25f), a100, 0.12f)
    return lightColorScheme(
        primary = context.sysColor(android.R.color.system_accent1_600),
        onPrimary = context.sysColor(android.R.color.system_accent1_0),
        primaryContainer = a100,
        onPrimaryContainer = context.sysColor(android.R.color.system_accent1_900),
        inversePrimary = context.sysColor(android.R.color.system_accent1_200),
        secondary = context.sysColor(android.R.color.system_accent2_600),
        onSecondary = context.sysColor(android.R.color.system_accent2_0),
        secondaryContainer = context.sysColor(android.R.color.system_accent2_100),
        onSecondaryContainer = context.sysColor(android.R.color.system_accent2_900),
        tertiary = context.sysColor(android.R.color.system_accent3_600),
        onTertiary = context.sysColor(android.R.color.system_accent3_0),
        tertiaryContainer = context.sysColor(android.R.color.system_accent3_100),
        onTertiaryContainer = context.sysColor(android.R.color.system_accent3_900),
        background = surfaceTone,
        onBackground = n900,
        surface = surfaceTone,
        onSurface = n900,
        surfaceVariant = nv100,
        onSurfaceVariant = nv700,
        surfaceTint = context.sysColor(android.R.color.system_accent1_600),
        inverseSurface = n800,
        inverseOnSurface = n50,
        outline = nv500,
        outlineVariant = nv200,
        scrim = n1000,
        surfaceBright = surfaceTone,
        surfaceDim = lerp(lerp(n100, n200, 0.3f), a100, 0.18f),
        surfaceContainerLowest = n0,
        surfaceContainerLow = lerp(lerp(n50, n10, 0.25f), a100, 0.16f),
        surfaceContainer = lerp(lerp(n100, n50, 0.8f), a100, 0.22f),
        surfaceContainerHigh = lerp(lerp(n100, n50, 0.4f), a100, 0.28f),
        surfaceContainerHighest = lerp(n100, a100, 0.35f),
    )
}

@RequiresApi(Build.VERSION_CODES.S)
private fun samsungDynamicDarkColorScheme(context: Context): ColorScheme {
    val a800 = context.sysColor(android.R.color.system_accent1_800)
    val a900 = context.sysColor(android.R.color.system_accent1_900)

    val n100 = context.sysColor(android.R.color.system_neutral1_100)
    val n700 = context.sysColor(android.R.color.system_neutral1_700)
    val n800 = context.sysColor(android.R.color.system_neutral1_800)
    val n900 = context.sysColor(android.R.color.system_neutral1_900)
    val n1000 = context.sysColor(android.R.color.system_neutral1_1000)

    val nv200 = context.sysColor(android.R.color.system_neutral2_200)
    val nv400 = context.sysColor(android.R.color.system_neutral2_400)
    val nv700 = context.sysColor(android.R.color.system_neutral2_700)

    val surfaceTone = lerp(lerp(n900, n1000, 0.35f), a900, 0.18f)
    return darkColorScheme(
        primary = context.sysColor(android.R.color.system_accent1_200),
        onPrimary = a800,
        primaryContainer = context.sysColor(android.R.color.system_accent1_700),
        onPrimaryContainer = context.sysColor(android.R.color.system_accent1_100),
        inversePrimary = context.sysColor(android.R.color.system_accent1_600),
        secondary = context.sysColor(android.R.color.system_accent2_200),
        onSecondary = context.sysColor(android.R.color.system_accent2_800),
        secondaryContainer = context.sysColor(android.R.color.system_accent2_700),
        onSecondaryContainer = context.sysColor(android.R.color.system_accent2_100),
        tertiary = context.sysColor(android.R.color.system_accent3_200),
        onTertiary = context.sysColor(android.R.color.system_accent3_800),
        tertiaryContainer = context.sysColor(android.R.color.system_accent3_700),
        onTertiaryContainer = context.sysColor(android.R.color.system_accent3_100),
        background = surfaceTone,
        onBackground = n100,
        surface = surfaceTone,
        onSurface = n100,
        surfaceVariant = nv700,
        onSurfaceVariant = nv200,
        surfaceTint = context.sysColor(android.R.color.system_accent1_200),
        inverseSurface = n100,
        inverseOnSurface = n800,
        outline = nv400,
        outlineVariant = nv700,
        scrim = n1000,
        surfaceBright = lerp(lerp(n800, n700, 0.4f), a800, 0.22f),
        surfaceDim = surfaceTone,
        surfaceContainerLowest = lerp(n900, n1000, 0.55f),
        surfaceContainerLow = lerp(n900, a900, 0.22f),
        surfaceContainer = lerp(lerp(n900, n800, 0.25f), a900, 0.28f),
        surfaceContainerHigh = lerp(lerp(n900, n800, 0.65f), a800, 0.22f),
        surfaceContainerHighest = lerp(lerp(n800, n700, 0.2f), a800, 0.28f),
    )
}
