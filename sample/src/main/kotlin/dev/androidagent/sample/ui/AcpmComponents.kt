package dev.androidagent.sample.ui

import android.animation.ValueAnimator
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import dev.androidagent.sample.R
import kotlin.math.roundToInt

internal object AcpmComponents {

    fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density).roundToInt()

    fun dpF(context: Context, value: Float): Float =
        value * context.resources.displayMetrics.density

    fun row(context: Context): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
    }

    fun column(context: Context): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
    }

    fun spaced(context: Context, topDp: Int): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(context, topDp)
        }

    fun View.padDp(left: Int, top: Int, right: Int, bottom: Int) {
        setPadding(dp(context, left), dp(context, top), dp(context, right), dp(context, bottom))
    }

    fun label(
        context: Context,
        text: String,
        sizeSp: Float,
        color: Int,
        bold: Boolean = false,
        mono: Boolean = false,
        tabular: Boolean = false,
    ): TextView = TextView(context).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        setTextColor(color)
        typeface = when {
            mono -> Typeface.create(Typeface.MONOSPACE, if (bold) Typeface.BOLD else Typeface.NORMAL)
            bold -> Typeface.create("sans-serif-medium", Typeface.NORMAL)
            else -> Typeface.create("sans-serif", Typeface.NORMAL)
        }
        if (tabular) {
            fontFeatureSettings = "tnum"
        }
    }

    fun tintedIcon(
        context: Context,
        iconRes: Int,
        sizeDp: Int,
        tint: Int,
    ): ImageView = ImageView(context).apply {
        setImageResource(iconRes)
        setColorFilter(tint)
        scaleType = ImageView.ScaleType.FIT_CENTER
        layoutParams = LinearLayout.LayoutParams(dp(context, sizeDp), dp(context, sizeDp))
    }

    fun brandMarkView(context: Context, sizeDp: Int = 36): FrameLayout = FrameLayout(context).apply {
        val px = dp(context, sizeDp)
        background = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(AcpmTheme.BRAND_INDIGO, AcpmTheme.BRAND_CYAN),
        ).apply {
            cornerRadius = px * 0.25f
        }
        val iconSize = (px * 0.54f).roundToInt()
        addView(ImageView(context).apply {
            setImageResource(R.drawable.ic_acpm_waveform)
            setColorFilter(Color.WHITE)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }, FrameLayout.LayoutParams(iconSize, iconSize, Gravity.CENTER))
    }

    fun glassCard(
        context: Context,
        palette: AcpmPalette,
        paddingDp: Int = AcpmTheme.SPACING_L,
        tint: Int? = null,
        content: LinearLayout.() -> Unit,
    ): LinearLayout = column(context).apply {
        val fill = if (tint != null) {
            AcpmTheme.blend(palette.cardBg, tint, if (palette.isDark) 0.10f else 0.055f)
        } else {
            palette.cardBg
        }
        val stroke = if (tint != null) AcpmTheme.withAlpha(tint, 0.24f) else palette.cardBorder
        background = GradientDrawable().apply {
            setColor(fill)
            cornerRadius = dpF(context, AcpmTheme.CARD_RADIUS.toFloat())
            setStroke(maxOf(1, dp(context, 1)), stroke)
        }
        elevation = dpF(context, palette.cardElevationDp)
        padDp(paddingDp, paddingDp, paddingDp, paddingDp)
        content()
    }

    fun innerWell(
        context: Context,
        palette: AcpmPalette,
        paddingHDp: Int = AcpmTheme.SPACING_M,
        paddingVDp: Int = 10,
        dashed: Boolean = false,
        borderColor: Int? = null,
        content: LinearLayout.() -> Unit,
    ): LinearLayout = column(context).apply {
        val stroke = borderColor ?: palette.innerWellBorder
        background = GradientDrawable().apply {
            setColor(palette.innerWellBg)
            cornerRadius = dpF(context, AcpmTheme.INNER_RADIUS.toFloat())
            if (dashed) {
                setStroke(
                    maxOf(1, dp(context, 1)),
                    stroke,
                    dpF(context, 5f),
                    dpF(context, 4f),
                )
            } else {
                setStroke(maxOf(1, dp(context, 1)), stroke)
            }
        }
        padDp(paddingHDp, paddingVDp, paddingHDp, paddingVDp)
        content()
    }

    fun dividerView(context: Context, palette: AcpmPalette): View = View(context).apply {
        setBackgroundColor(palette.divider)
    }

    fun sectionHeader(
        context: Context,
        palette: AcpmPalette,
        title: String,
        iconRes: Int,
        iconTint: Int = palette.textPrimary,
        trailing: View? = null,
    ): LinearLayout = row(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(tintedIcon(context, iconRes, 16, iconTint))
        addView(
            label(context, title, 15f, palette.textPrimary, bold = true).apply {
                padDp(AcpmTheme.SPACING_S, 0, AcpmTheme.SPACING_S, 0)
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        if (trailing != null) addView(trailing)
    }

    fun statusPill(
        context: Context,
        palette: AcpmPalette,
        text: String,
        color: Int,
        pulsing: Boolean = false,
    ): LinearLayout = row(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        background = GradientDrawable().apply {
            setColor(AcpmTheme.withAlpha(color, if (palette.isDark) 0.16f else 0.12f))
            cornerRadius = dpF(context, 999f)
            setStroke(maxOf(1, dp(context, 1)), AcpmTheme.withAlpha(color, 0.25f))
        }
        padDp(8, 3, 9, 3)
        addView(PulsingDotView(context, color, pulsing), LinearLayout.LayoutParams(dp(context, 12), dp(context, 12)))
        addView(label(context, text, 11.5f, color, bold = true).apply {
            padDp(4, 0, 0, 0)
            maxLines = 1
        })
    }

    fun capabilityBadge(
        context: Context,
        palette: AcpmPalette,
        text: String,
        iconRes: Int? = null,
        tint: Int? = null,
    ): LinearLayout = row(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        val fg = tint ?: palette.textSecondary
        val bg = if (tint != null) AcpmTheme.withAlpha(tint, 0.11f) else AcpmTheme.withAlpha(palette.textPrimary, 0.06f)
        val stroke = if (tint != null) AcpmTheme.withAlpha(tint, 0.20f) else AcpmTheme.withAlpha(palette.textPrimary, 0.09f)
        background = GradientDrawable().apply {
            setColor(bg)
            cornerRadius = dpF(context, 999f)
            setStroke(maxOf(1, dp(context, 1)), stroke)
        }
        padDp(8, 3, 8, 3)
        if (iconRes != null) {
            addView(tintedIcon(context, iconRes, 12, fg))
        }
        addView(label(context, text, 11f, fg, bold = true).apply {
            if (iconRes != null) padDp(4, 0, 0, 0)
            maxLines = 1
        })
    }

    fun kpiCard(
        context: Context,
        palette: AcpmPalette,
        title: String,
        value: String,
        subtitle: String,
        iconRes: Int,
        accentColor: Int,
    ): LinearLayout = glassCard(context, palette, paddingDp = AcpmTheme.SPACING_M) {
        addView(row(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(tintedIcon(context, iconRes, 14, accentColor))
            addView(label(context, title, 12f, accentColor, bold = true).apply {
                padDp(6, 0, 0, 0)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
        })
        addView(label(context, value, 21f, palette.textPrimary, bold = true, tabular = true).apply {
            padDp(0, 6, 0, 2)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        addView(label(context, subtitle, 11.5f, palette.textSecondary).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.MIDDLE
        })
    }

    data class TabItem(
        val title: String,
        val badgeCount: Int = 0,
        val badgeColor: Int = 0,
    )

    fun segmentedTabBar(
        context: Context,
        palette: AcpmPalette,
        items: List<TabItem>,
        selectedIndex: Int,
        onSelect: (Int) -> Unit,
    ): LinearLayout = row(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        background = GradientDrawable().apply {
            setColor(palette.segmentedTrackBg)
            cornerRadius = dpF(context, 10f)
            setStroke(maxOf(1, dp(context, 1)), palette.cardBorder)
        }
        padDp(3, 3, 3, 3)
        items.forEachIndexed { index, item ->
            val selected = index == selectedIndex
            val tab = row(context).apply {
                gravity = Gravity.CENTER
                isSelected = selected
                isClickable = true
                isFocusable = true
                if (selected) {
                    background = GradientDrawable().apply {
                        setColor(palette.segmentedActiveBg)
                        cornerRadius = dpF(context, 8f)
                        setStroke(maxOf(1, dp(context, 1)), palette.cardBorder)
                    }
                    elevation = dpF(context, if (palette.isDark) 0f else 1.5f)
                } else {
                    background = rippleFor(context, palette, Color.TRANSPARENT, 8f)
                }
                padDp(6, 8, 6, 8)
                setOnClickListener { onSelect(index) }
                addView(label(
                    context,
                    item.title,
                    13f,
                    if (selected) palette.textPrimary else palette.textSecondary,
                    bold = selected,
                ).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
                if (item.badgeCount > 0) {
                    addView(label(context, item.badgeCount.toString(), 10.5f, item.badgeColor, bold = true, tabular = true).apply {
                        background = GradientDrawable().apply {
                            setColor(AcpmTheme.withAlpha(item.badgeColor, 0.18f))
                            cornerRadius = dpF(context, 999f)
                        }
                        padDp(5, 1, 5, 1)
                    }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        marginStart = dp(context, 4)
                    })
                }
            }
            addView(tab, LinearLayout.LayoutParams(0, dp(context, 38), 1f).apply {
                if (index > 0) marginStart = dp(context, 2)
            })
        }
    }

    fun emptyStateCard(
        context: Context,
        palette: AcpmPalette,
        iconRes: Int,
        title: String,
        subtitle: String,
        actionTitle: String? = null,
        onAction: (() -> Unit)? = null,
    ): LinearLayout = glassCard(context, palette, paddingDp = AcpmTheme.SPACING_L) {
        gravity = Gravity.CENTER_HORIZONTAL
        addView(FrameLayout(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(AcpmTheme.withAlpha(palette.textPrimary, 0.06f))
            }
            addView(tintedIcon(context, iconRes, 22, palette.textSecondary),
                FrameLayout.LayoutParams(dp(context, 22), dp(context, 22), Gravity.CENTER))
        }, LinearLayout.LayoutParams(dp(context, 46), dp(context, 46)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
        })
        addView(label(context, title, 15f, palette.textPrimary, bold = true).apply {
            gravity = Gravity.CENTER
            padDp(0, 10, 0, 4)
        })
        addView(label(context, subtitle, 12.5f, palette.textSecondary).apply {
            gravity = Gravity.CENTER
        })
        if (actionTitle != null && onAction != null) {
            addView(borderedButton(context, palette, actionTitle, onClick = onAction),
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(context, 12)
                    gravity = Gravity.CENTER_HORIZONTAL
                })
        }
    }

    fun copyIconButton(
        context: Context,
        palette: AcpmPalette,
        labelDescription: String = "Copy",
        textProvider: () -> String,
        onCopied: () -> Unit = {},
    ): FrameLayout = FrameLayout(context).apply {
        contentDescription = labelDescription
        isClickable = true
        isFocusable = true
        background = rippleFor(context, palette, palette.innerWellBg, 7f, palette.innerWellBorder)
        val icon = ImageView(context).apply {
            setImageResource(R.drawable.ic_acpm_copy)
            setColorFilter(palette.textSecondary)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        addView(icon, FrameLayout.LayoutParams(dp(context, 15), dp(context, 15), Gravity.CENTER))
        layoutParams = LinearLayout.LayoutParams(dp(context, 30), dp(context, 30))
        val mainHandler = Handler(Looper.getMainLooper())
        setOnClickListener {
            val clipboard = context.getSystemService(ClipboardManager::class.java)
            clipboard?.setPrimaryClip(ClipData.newPlainText("ACPM", textProvider()))
            icon.setImageResource(R.drawable.ic_acpm_check)
            icon.setColorFilter(palette.green)
            onCopied()
            mainHandler.removeCallbacksAndMessages(null)
            mainHandler.postDelayed({
                if (isAttachedToWindow) {
                    icon.setImageResource(R.drawable.ic_acpm_copy)
                    icon.setColorFilter(palette.textSecondary)
                }
            }, 1500)
        }
    }

    fun iconButton(
        context: Context,
        palette: AcpmPalette,
        iconRes: Int,
        contentDesc: String,
        tint: Int = palette.textPrimary,
        onClick: () -> Unit,
    ): FrameLayout = FrameLayout(context).apply {
        contentDescription = contentDesc
        isClickable = true
        isFocusable = true
        background = rippleFor(context, palette, palette.innerWellBg, 9f, palette.innerWellBorder)
        addView(tintedIcon(context, iconRes, 18, tint),
            FrameLayout.LayoutParams(dp(context, 18), dp(context, 18), Gravity.CENTER))
        layoutParams = LinearLayout.LayoutParams(dp(context, 36), dp(context, 36))
        setOnClickListener { onClick() }
    }

    fun primaryButton(
        context: Context,
        palette: AcpmPalette,
        text: String,
        onClick: () -> Unit = {},
    ): Button = Button(context).apply {
        this.text = text
        isAllCaps = false
        stateListAnimator = null
        elevation = 0f
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        minWidth = 0
        minimumWidth = 0
        minHeight = dp(context, 44)
        minimumHeight = dp(context, 44)
        padDp(16, 10, 16, 10)
        val radius = dpF(context, AcpmTheme.INNER_RADIUS.toFloat())
        val enabledBg = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(AcpmTheme.BRAND_INDIGO, AcpmTheme.BRAND_CYAN),
        ).apply {
            cornerRadius = radius
        }
        val disabledBg = GradientDrawable().apply {
            setColor(palette.innerWellBg)
            cornerRadius = radius
            setStroke(maxOf(1, dp(context, 1)), palette.innerWellBorder)
        }
        background = statefulButtonBg(context, palette, enabledBg, disabledBg, radius)
        setTextColor(ColorStateList(
            arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
            intArrayOf(palette.textTertiary, Color.WHITE),
        ))
        setOnClickListener { onClick() }
    }

    fun borderedButton(
        context: Context,
        palette: AcpmPalette,
        text: String,
        accentColor: Int? = null,
        onClick: () -> Unit = {},
    ): Button = Button(context).apply {
        this.text = text
        isAllCaps = false
        stateListAnimator = null
        elevation = 0f
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        minWidth = 0
        minimumWidth = 0
        minHeight = dp(context, 42)
        minimumHeight = dp(context, 42)
        padDp(14, 9, 14, 9)
        val radius = dpF(context, AcpmTheme.INNER_RADIUS.toFloat())
        val fillColor = if (accentColor != null) {
            AcpmTheme.withAlpha(accentColor, if (palette.isDark) 0.14f else 0.08f)
        } else {
            palette.innerWellBg
        }
        val strokeColor = if (accentColor != null) {
            AcpmTheme.withAlpha(accentColor, 0.34f)
        } else {
            palette.cardBorder
        }
        val enabledBg = GradientDrawable().apply {
            setColor(fillColor)
            cornerRadius = radius
            setStroke(maxOf(1, dp(context, 1)), strokeColor)
        }
        val disabledBg = GradientDrawable().apply {
            setColor(AcpmTheme.withAlpha(palette.innerWellBg, 0.5f))
            cornerRadius = radius
            setStroke(maxOf(1, dp(context, 1)), palette.divider)
        }
        background = statefulButtonBg(context, palette, enabledBg, disabledBg, radius)
        val activeText = accentColor ?: palette.textPrimary
        setTextColor(ColorStateList(
            arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
            intArrayOf(palette.textTertiary, activeText),
        ))
        setOnClickListener { onClick() }
    }

    fun destructiveButton(
        context: Context,
        palette: AcpmPalette,
        text: String,
        onClick: () -> Unit = {},
    ): Button = borderedButton(context, palette, text, accentColor = palette.red, onClick = onClick)

    fun styledInput(
        context: Context,
        palette: AcpmPalette,
        hint: String,
        value: String,
        inputType: Int = InputType.TYPE_CLASS_TEXT,
        minLines: Int = 1,
    ): EditText = EditText(context).apply {
        this.hint = hint
        this.inputType = inputType
        if (minLines > 1) {
            this.inputType = inputType or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            setMinLines(minLines)
            gravity = Gravity.TOP or Gravity.START
        }
        setText(value)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        setTextColor(palette.textPrimary)
        setHintTextColor(palette.textTertiary)
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        padDp(12, 10, 12, 10)
        val radius = dpF(context, AcpmTheme.INNER_RADIUS.toFloat())
        val focusedBg = GradientDrawable().apply {
            setColor(palette.innerWellBg)
            cornerRadius = radius
            setStroke(dp(context, 1) + 1, palette.brandIndigo)
        }
        val normalBg = GradientDrawable().apply {
            setColor(palette.innerWellBg)
            cornerRadius = radius
            setStroke(maxOf(1, dp(context, 1)), palette.innerWellBorder)
        }
        background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), focusedBg)
            addState(intArrayOf(), normalBg)
        }
    }

    fun styledCheckBox(
        context: Context,
        palette: AcpmPalette,
        text: String,
    ): CheckBox = CheckBox(context).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
        setTextColor(palette.textPrimary)
        buttonTintList = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(palette.brandIndigo, palette.textTertiary),
        )
        padDp(4, 6, 4, 6)
    }

    fun styledSpinner(
        context: Context,
        palette: AcpmPalette,
        items: List<String>,
    ): Spinner = Spinner(context).apply {
        val radius = dpF(context, AcpmTheme.INNER_RADIUS.toFloat())
        background = GradientDrawable().apply {
            setColor(palette.innerWellBg)
            cornerRadius = radius
            setStroke(maxOf(1, dp(context, 1)), palette.innerWellBorder)
        }
        setPopupBackgroundDrawable(GradientDrawable().apply {
            setColor(palette.cardBg)
            cornerRadius = dpF(context, AcpmTheme.CARD_RADIUS.toFloat())
            setStroke(maxOf(1, dp(context, 1)), palette.cardBorder)
        })
        adapter = object : ArrayAdapter<String>(context, android.R.layout.simple_spinner_item, items) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val view = (convertView as? TextView) ?: TextView(context)
                view.text = getItem(position).orEmpty()
                view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                view.setTextColor(palette.textPrimary)
                view.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                view.setPadding(dp(context, 12), dp(context, 11), dp(context, 28), dp(context, 11))
                view.maxLines = 1
                view.ellipsize = TextUtils.TruncateAt.END
                return view
            }

            override fun getDropDownView(position: Int, convertView: View?, parent: ViewGroup): View {
                val view = (convertView as? TextView) ?: TextView(context)
                view.text = getItem(position).orEmpty()
                view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                view.setTextColor(palette.textPrimary)
                view.setBackgroundColor(palette.cardBg)
                view.setPadding(dp(context, 14), dp(context, 12), dp(context, 14), dp(context, 12))
                return view
            }
        }
    }

    fun kvRow(
        context: Context,
        palette: AcpmPalette,
        key: String,
        value: String,
        monoValue: Boolean = false,
        valueColor: Int = palette.textPrimary,
    ): LinearLayout = row(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        padDp(0, 5, 0, 5)
        addView(
            label(context, key, 13f, palette.textSecondary).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        addView(label(context, value, 13f, valueColor, bold = true, mono = monoValue, tabular = true).apply {
            gravity = Gravity.END
            padDp(12, 0, 0, 0)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    }

    private fun rippleFor(
        context: Context,
        palette: AcpmPalette,
        fillColor: Int,
        radiusDp: Float,
        borderColor: Int? = null,
    ): RippleDrawable {
        val radius = dpF(context, radiusDp)
        val content = GradientDrawable().apply {
            setColor(fillColor)
            cornerRadius = radius
            if (borderColor != null) setStroke(maxOf(1, dp(context, 1)), borderColor)
        }
        val mask = GradientDrawable().apply {
            setColor(Color.WHITE)
            cornerRadius = radius
        }
        val ripple = AcpmTheme.withAlpha(palette.textPrimary, 0.10f)
        return RippleDrawable(ColorStateList.valueOf(ripple), content, mask)
    }

    private fun statefulButtonBg(
        context: Context,
        palette: AcpmPalette,
        enabledBg: Drawable,
        disabledBg: Drawable,
        radiusPx: Float,
    ): Drawable {
        val states = StateListDrawable().apply {
            addState(intArrayOf(-android.R.attr.state_enabled), disabledBg)
            addState(intArrayOf(), enabledBg)
        }
        val mask = GradientDrawable().apply {
            setColor(Color.WHITE)
            cornerRadius = radiusPx
        }
        val ripple = AcpmTheme.withAlpha(palette.textPrimary, 0.14f)
        return RippleDrawable(ColorStateList.valueOf(ripple), states, mask)
    }

    class PulsingDotView(
        context: Context,
        private val color: Int,
        private var pulsing: Boolean = false,
    ) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var phase = 0f
        private var animator: ValueAnimator? = null

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            syncAnimator()
        }

        override fun onDetachedFromWindow() {
            animator?.cancel()
            animator = null
            super.onDetachedFromWindow()
        }

        private fun syncAnimator() {
            animator?.cancel()
            animator = null
            if (pulsing && isAttachedToWindow) {
                animator = ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = 1300L
                    repeatCount = ValueAnimator.INFINITE
                    interpolator = DecelerateInterpolator()
                    addUpdateListener {
                        phase = it.animatedValue as Float
                        invalidate()
                    }
                    start()
                }
            }
        }

        override fun onDraw(canvas: Canvas) {
            val cx = width / 2f
            val cy = height / 2f
            val coreR = minOf(width, height) * 0.25f
            if (pulsing) {
                val haloR = coreR * (1.2f + 1.1f * phase)
                val alpha = 0.42f * (1f - phase)
                paint.color = AcpmTheme.withAlpha(color, alpha)
                canvas.drawCircle(cx, cy, haloR, paint)
            }
            paint.color = color
            canvas.drawCircle(cx, cy, coreR, paint)
        }
    }

    class CircularMemoryRingView(context: Context) : View(context) {
        private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        private val primaryPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            fontFeatureSettings = "tnum"
        }
        private val secondaryPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            fontFeatureSettings = "tnum"
        }
        private val bounds = RectF()
        private var ratio = 0f
        private var primaryText = "—"
        private var secondaryText = "MiB"
        private var accentColor = AcpmTheme.BRAND_CYAN
        private var trackColor = Color.argb(20, 128, 128, 128)
        private var primaryColor = Color.WHITE
        private var secondaryColor = Color.GRAY
        private var cachedSweep: SweepGradient? = null
        private var cachedWidth = -1
        private var cachedAccent = 0

        fun setState(
            ratio: Float,
            primaryText: String,
            secondaryText: String,
            accentColor: Int,
            palette: AcpmPalette,
        ) {
            this.ratio = ratio.coerceIn(0f, 1f)
            this.primaryText = primaryText
            this.secondaryText = secondaryText
            if (this.accentColor != accentColor) {
                this.accentColor = accentColor
                cachedSweep = null
            }
            this.trackColor = AcpmTheme.withAlpha(palette.textPrimary, 0.08f)
            this.primaryColor = palette.textPrimary
            this.secondaryColor = palette.textSecondary
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val size = minOf(width, height).toFloat()
            if (size <= 0f) return
            val stroke = dpF(context, 8.5f)
            val half = stroke / 2f + dpF(context, 2f)
            val cx = width / 2f
            val cy = height / 2f
            bounds.set(cx - size / 2f + half, cy - size / 2f + half, cx + size / 2f - half, cy + size / 2f - half)

            trackPaint.color = trackColor
            trackPaint.strokeWidth = stroke
            canvas.drawOval(bounds, trackPaint)

            if (ratio > 0.005f) {
                if (cachedSweep == null || cachedWidth != width || cachedAccent != accentColor) {
                    cachedWidth = width
                    cachedAccent = accentColor
                    cachedSweep = SweepGradient(
                        cx,
                        cy,
                        intArrayOf(AcpmTheme.BRAND_INDIGO, AcpmTheme.BRAND_CYAN, accentColor, AcpmTheme.BRAND_INDIGO),
                        floatArrayOf(0f, 0.45f, 0.90f, 1.0f),
                    )
                }
                arcPaint.shader = cachedSweep
                arcPaint.strokeWidth = stroke
                canvas.save()
                canvas.rotate(-90f, cx, cy)
                canvas.drawArc(bounds, 0f, maxOf(4f, ratio * 360f), false, arcPaint)
                canvas.restore()
            }

            val maxTextW = (size - 2f * (stroke + dpF(context, 4f))) * 0.86f
            primaryPaint.color = primaryColor
            primaryPaint.textSize = size * 0.21f
            val pMeasured = primaryPaint.measureText(primaryText)
            if (pMeasured > maxTextW && pMeasured > 0f) {
                primaryPaint.textSize *= maxTextW / pMeasured
            }
            secondaryPaint.color = secondaryColor
            secondaryPaint.textSize = maxOf(dpF(context, 9.5f), size * 0.115f)
            val sMeasured = secondaryPaint.measureText(secondaryText)
            if (sMeasured > maxTextW && sMeasured > 0f) {
                secondaryPaint.textSize *= maxTextW / sMeasured
            }

            val pFont = primaryPaint.fontMetrics
            val sFont = secondaryPaint.fontMetrics
            val totalH = (pFont.descent - pFont.ascent) + (sFont.descent - sFont.ascent)
            val topY = cy - totalH / 2f
            canvas.drawText(primaryText, cx, topY - pFont.ascent, primaryPaint)
            canvas.drawText(secondaryText, cx, topY + (pFont.descent - pFont.ascent) - sFont.ascent, secondaryPaint)
        }
    }

    class SegmentedMemoryBarView(context: Context) : LinearLayout(context) {
        data class Segment(
            val label: String,
            val valueText: String,
            val value: Double,
            val color: Int,
        )

        private val barView = BarTrackView(context)
        private val legendContainer = row(context).apply {
            gravity = Gravity.CENTER_VERTICAL
        }

        init {
            orientation = VERTICAL
            addView(barView, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(context, 10)))
            addView(legendContainer, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(context, 8)
            })
        }

        fun setSegments(
            segments: List<Segment>,
            totalBudget: Double,
            emptyHint: String,
            palette: AcpmPalette,
        ) {
            val active = segments.filter { it.value > 0.0 }
            barView.update(active, maxOf(totalBudget, active.sumOf { it.value }, 1.0), palette)
            legendContainer.removeAllViews()
            if (active.isEmpty()) {
                legendContainer.addView(label(context, emptyHint, 11.5f, palette.textSecondary))
                return
            }
            active.forEachIndexed { index, seg ->
                legendContainer.addView(row(context).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(View(context).apply {
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(seg.color)
                        }
                    }, LayoutParams(dp(context, 6), dp(context, 6)))
                    addView(label(context, "${seg.label} ${seg.valueText}", 11.5f, palette.textSecondary, tabular = true).apply {
                        padDp(5, 0, 0, 0)
                        maxLines = 1
                    })
                }, LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    if (index > 0) marginStart = dp(context, 14)
                })
            }
        }

        private class BarTrackView(context: Context) : View(context) {
            private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            private val rect = RectF()
            private var segments: List<Segment> = emptyList()
            private var denominator = 1.0
            private var trackBg = Color.argb(18, 128, 128, 128)

            fun update(segments: List<Segment>, denominator: Double, palette: AcpmPalette) {
                this.segments = segments
                this.denominator = denominator
                this.trackBg = AcpmTheme.withAlpha(palette.textPrimary, 0.07f)
                invalidate()
            }

            override fun onDraw(canvas: Canvas) {
                val w = width.toFloat()
                val h = height.toFloat()
                if (w <= 0f || h <= 0f) return
                val trackRadius = dpF(context, 5f)
                rect.set(0f, 0f, w, h)
                paint.color = trackBg
                canvas.drawRoundRect(rect, trackRadius, trackRadius, paint)

                val pad = dpF(context, 1.5f)
                val gap = dpF(context, 2f)
                val segRadius = dpF(context, 3.5f)
                var cursorX = pad
                val usableW = (w - 2 * pad).coerceAtLeast(1f)
                segments.forEach { seg ->
                    val rawW = (usableW * (seg.value / denominator)).toFloat()
                    val segW = maxOf(dpF(context, 6f), rawW - gap)
                    val endX = minOf(w - pad, cursorX + segW)
                    if (endX > cursorX) {
                        rect.set(cursorX, pad, endX, h - pad)
                        paint.color = seg.color
                        canvas.drawRoundRect(rect, segRadius, segRadius, paint)
                        cursorX = endX + gap
                    }
                }
            }
        }
    }

    class MemoryAreaChartView(context: Context) : View(context) {
        private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val peakPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val linePath = Path()
        private val areaPath = Path()
        private var readings: List<Long> = emptyList()
        private var palette: AcpmPalette = AcpmTheme.palette(context)
        private var cachedHeight = -1

        fun setSamples(readings: List<Long>, palette: AcpmPalette) {
            this.readings = readings
            if (this.palette != palette) {
                this.palette = palette
                cachedHeight = -1
            }
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return

            gridPaint.color = palette.divider
            gridPaint.strokeWidth = maxOf(1f, dpF(context, 0.8f))
            for (part in 1..3) {
                val y = h * part / 4f
                canvas.drawLine(0f, y, w, y, gridPaint)
            }

            if (readings.size < 2) return
            val padY = dpF(context, 8f)
            val plotH = (h - 2 * padY).coerceAtLeast(1f)
            val dataMin = readings.min()
            val dataMax = readings.max()
            val padRange = maxOf(4096L, (dataMax - dataMin) / 4L)
            val minimum = (dataMin - padRange).coerceAtLeast(0L)
            val maximum = maxOf(dataMax + padRange, minimum + 1024L)
            val span = (maximum - minimum).toFloat()

            fun xFor(index: Int) = index * w / (readings.size - 1)
            fun yFor(value: Long) = padY + plotH - ((value - minimum).toFloat() / span) * plotH

            // Dashed orange peak line
            val peakY = yFor(dataMax)
            peakPaint.color = AcpmTheme.withAlpha(palette.orange, 0.72f)
            peakPaint.strokeWidth = dpF(context, 1f)
            peakPaint.pathEffect = DashPathEffect(floatArrayOf(dpF(context, 5f), dpF(context, 4f)), 0f)
            canvas.drawLine(0f, peakY, w, peakY, peakPaint)

            linePath.reset()
            areaPath.reset()
            var prevX = xFor(0)
            var prevY = yFor(readings[0])
            linePath.moveTo(prevX, prevY)
            areaPath.moveTo(prevX, h)
            areaPath.lineTo(prevX, prevY)

            for (i in 1 until readings.size) {
                val x = xFor(i)
                val y = yFor(readings[i])
                val midX = (prevX + x) / 2f
                linePath.cubicTo(midX, prevY, midX, y, x, y)
                areaPath.cubicTo(midX, prevY, midX, y, x, y)
                prevX = x
                prevY = y
            }
            areaPath.lineTo(prevX, h)
            areaPath.close()

            if (cachedHeight != height) {
                cachedHeight = height
                fillPaint.shader = LinearGradient(
                    0f,
                    0f,
                    0f,
                    h,
                    AcpmTheme.withAlpha(palette.brandCyan, 0.28f),
                    AcpmTheme.withAlpha(palette.brandIndigo, 0.02f),
                    Shader.TileMode.CLAMP,
                )
            }
            canvas.drawPath(areaPath, fillPaint)

            strokePaint.color = palette.cyan
            strokePaint.strokeWidth = dpF(context, 2f)
            canvas.drawPath(linePath, strokePaint)

            dotPaint.color = AcpmTheme.withAlpha(palette.cyan, 0.28f)
            canvas.drawCircle(prevX, prevY, dpF(context, 5.5f), dotPaint)
            dotPaint.color = palette.cyan
            canvas.drawCircle(prevX, prevY, dpF(context, 3f), dotPaint)
        }
    }

    class ToastController(private val container: FrameLayout) {
        private val handler = Handler(Looper.getMainLooper())
        private var activeToast: View? = null

        fun show(message: String, palette: AcpmPalette, isError: Boolean = false) {
            handler.removeCallbacksAndMessages(null)
            activeToast?.let { container.removeView(it) }

            val context = container.context
            val accent = if (isError) palette.red else palette.green
            val pill = row(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                background = GradientDrawable().apply {
                    setColor(palette.cardBg)
                    cornerRadius = dpF(context, 999f)
                    setStroke(maxOf(1, dp(context, 1)), AcpmTheme.withAlpha(accent, 0.40f))
                }
                elevation = dpF(context, 8f)
                padDp(14, 9, 16, 9)
                addView(tintedIcon(context, R.drawable.ic_acpm_check, 16, accent))
                addView(label(context, message, 12.5f, palette.textPrimary, bold = true).apply {
                    padDp(8, 0, 0, 0)
                    maxLines = 2
                })
                alpha = 0f
                translationY = dpF(context, 12f)
            }
            val lp = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,
            ).apply {
                bottomMargin = dp(context, 22)
                marginStart = dp(context, 20)
                marginEnd = dp(context, 20)
            }
            container.addView(pill, lp)
            activeToast = pill
            pill.animate().alpha(1f).translationY(0f).setDuration(180).start()
            handler.postDelayed({
                pill.animate().alpha(0f).translationY(dpF(context, 8f)).setDuration(180).withEndAction {
                    container.removeView(pill)
                    if (activeToast === pill) activeToast = null
                }.start()
            }, 2000)
        }

        fun clear() {
            handler.removeCallbacksAndMessages(null)
            activeToast?.let { container.removeView(it) }
            activeToast = null
        }
    }
}
