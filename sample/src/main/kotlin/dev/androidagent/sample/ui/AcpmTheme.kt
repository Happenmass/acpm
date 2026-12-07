package dev.androidagent.sample.ui

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import android.view.View
import android.view.WindowInsetsController
import kotlin.math.roundToInt

internal enum class AppearanceMode {
    SYSTEM,
    LIGHT,
    DARK,
}

internal data class AcpmPalette(
    val isDark: Boolean,
    val brandIndigo: Int,
    val brandCyan: Int,
    val green: Int,
    val blue: Int,
    val orange: Int,
    val red: Int,
    val indigo: Int,
    val teal: Int,
    val purple: Int,
    val cyan: Int,
    val windowBg: Int,
    val cardBg: Int,
    val cardBorder: Int,
    val innerWellBg: Int,
    val innerWellBorder: Int,
    val segmentedTrackBg: Int,
    val segmentedActiveBg: Int,
    val divider: Int,
    val textPrimary: Int,
    val textSecondary: Int,
    val textTertiary: Int,
    val cardElevationDp: Float,
)

internal object AcpmTheme {
    const val SPACING_XS = 4
    const val SPACING_S = 8
    const val SPACING_M = 12
    const val SPACING_L = 16
    const val SPACING_XL = 24

    const val CARD_RADIUS = 12
    const val INNER_RADIUS = 8
    const val CHIP_RADIUS = 6

    const val BRAND_INDIGO = 0xFF4F46E5.toInt()
    const val BRAND_CYAN = 0xFF06B6D4.toInt()

    private const val PREFS_NAME = "acpm_ui_prefs"
    private const val KEY_APPEARANCE = "appearance"

    private val LIGHT = AcpmPalette(
        isDark = false,
        brandIndigo = BRAND_INDIGO,
        brandCyan = BRAND_CYAN,
        green = Color.rgb(22, 163, 74),
        blue = Color.rgb(37, 99, 235),
        orange = Color.rgb(234, 88, 12),
        red = Color.rgb(220, 38, 38),
        indigo = Color.rgb(79, 70, 229),
        teal = Color.rgb(13, 148, 136),
        purple = Color.rgb(147, 51, 234),
        cyan = Color.rgb(8, 145, 178),
        windowBg = Color.rgb(243, 244, 248),
        cardBg = Color.rgb(255, 255, 255),
        cardBorder = Color.argb(20, 0, 0, 0),
        innerWellBg = Color.argb(10, 0, 0, 0),
        innerWellBorder = Color.argb(18, 0, 0, 0),
        segmentedTrackBg = Color.argb(13, 0, 0, 0),
        segmentedActiveBg = Color.rgb(255, 255, 255),
        divider = Color.argb(18, 0, 0, 0),
        textPrimary = Color.rgb(17, 24, 39),
        textSecondary = Color.rgb(107, 114, 128),
        textTertiary = Color.rgb(156, 163, 175),
        cardElevationDp = 2f,
    )

    private val DARK = AcpmPalette(
        isDark = true,
        brandIndigo = BRAND_INDIGO,
        brandCyan = BRAND_CYAN,
        green = Color.rgb(48, 209, 88),
        blue = Color.rgb(10, 132, 255),
        orange = Color.rgb(255, 159, 10),
        red = Color.rgb(255, 69, 58),
        indigo = Color.rgb(129, 140, 248),
        teal = Color.rgb(45, 212, 191),
        purple = Color.rgb(192, 132, 252),
        cyan = Color.rgb(34, 211, 238),
        windowBg = Color.rgb(20, 22, 27),
        cardBg = Color.rgb(28, 31, 38),
        cardBorder = Color.argb(26, 255, 255, 255),
        innerWellBg = Color.argb(15, 255, 255, 255),
        innerWellBorder = Color.argb(23, 255, 255, 255),
        segmentedTrackBg = Color.argb(16, 255, 255, 255),
        segmentedActiveBg = Color.rgb(42, 47, 59),
        divider = Color.argb(20, 255, 255, 255),
        textPrimary = Color.rgb(243, 244, 246),
        textSecondary = Color.rgb(156, 163, 175),
        textTertiary = Color.rgb(107, 114, 128),
        cardElevationDp = 0f,
    )

    fun loadMode(context: Context): AppearanceMode {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_APPEARANCE, AppearanceMode.SYSTEM.name)
        return AppearanceMode.entries.firstOrNull { it.name == raw } ?: AppearanceMode.SYSTEM
    }

    fun saveMode(context: Context, mode: AppearanceMode) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_APPEARANCE, mode.name).apply()
    }

    fun cycleMode(context: Context): AppearanceMode {
        val next = when (loadMode(context)) {
            AppearanceMode.SYSTEM -> AppearanceMode.LIGHT
            AppearanceMode.LIGHT -> AppearanceMode.DARK
            AppearanceMode.DARK -> AppearanceMode.SYSTEM
        }
        saveMode(context, next)
        return next
    }

    fun palette(context: Context): AcpmPalette {
        val isDark = when (loadMode(context)) {
            AppearanceMode.SYSTEM -> {
                (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                    Configuration.UI_MODE_NIGHT_YES
            }
            AppearanceMode.LIGHT -> false
            AppearanceMode.DARK -> true
        }
        return if (isDark) DARK else LIGHT
    }

    fun withAlpha(color: Int, alpha: Float): Int {
        val a = (alpha.coerceIn(0f, 1f) * 255f).roundToInt()
        return Color.argb(a, Color.red(color), Color.green(color), Color.blue(color))
    }

    fun blend(base: Int, overlay: Int, alpha: Float): Int {
        val t = alpha.coerceIn(0f, 1f)
        val inv = 1f - t
        val r = (Color.red(base) * inv + Color.red(overlay) * t).roundToInt()
        val g = (Color.green(base) * inv + Color.green(overlay) * t).roundToInt()
        val b = (Color.blue(base) * inv + Color.blue(overlay) * t).roundToInt()
        return Color.argb(Color.alpha(base), r, g, b)
    }

    fun applySystemBars(activity: Activity, palette: AcpmPalette) {
        val window = activity.window
        window.statusBarColor = palette.windowBg
        window.navigationBarColor = palette.windowBg
        val decor = window.decorView
        if (Build.VERSION.SDK_INT >= 30) {
            val mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            val appearance = if (palette.isDark) 0 else mask
            val controller = decor.windowInsetsController ?: window.insetsController
            if (controller != null) {
                controller.setSystemBarsAppearance(appearance, mask)
            } else {
                decor.post {
                    (decor.windowInsetsController ?: window.insetsController)
                        ?.setSystemBarsAppearance(appearance, mask)
                }
            }
        } else {
            @Suppress("DEPRECATION")
            val flags = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
            @Suppress("DEPRECATION")
            decor.systemUiVisibility = if (palette.isDark) {
                decor.systemUiVisibility and flags.inv()
            } else {
                decor.systemUiVisibility or flags
            }
        }
    }

    fun dialogTheme(palette: AcpmPalette): Int =
        if (palette.isDark) android.R.style.Theme_Material_Dialog_Alert
        else android.R.style.Theme_Material_Light_Dialog_Alert
}
