package dev.androidagent.sample.androiduse

import android.content.pm.PackageManager
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.LinearLayout
import dev.androidagent.sample.ui.AcpmComponents.borderedButton
import dev.androidagent.sample.ui.AcpmComponents.brandMarkView
import dev.androidagent.sample.ui.AcpmComponents.column
import dev.androidagent.sample.ui.AcpmComponents.dp
import dev.androidagent.sample.ui.AcpmComponents.dpF
import dev.androidagent.sample.ui.AcpmComponents.innerWell
import dev.androidagent.sample.ui.AcpmComponents.label
import dev.androidagent.sample.ui.AcpmComponents.padDp
import dev.androidagent.sample.ui.AcpmComponents.primaryButton
import dev.androidagent.sample.ui.AcpmComponents.row
import dev.androidagent.sample.ui.AcpmComponents.spaced
import dev.androidagent.sample.ui.AcpmComponents.statusPill
import dev.androidagent.sample.ui.AcpmTheme
import java.io.Closeable

/** This local UI is owned by the service and stays outside the MCP tool surface. */
internal object AndroidUseConsent {
    fun show(service: AndroidUseService, packageName: String, title: String?, decide: (Boolean) -> Unit): Closeable {
        val manager = service.getSystemService(WindowManager::class.java)
        val palette = AcpmTheme.palette(service)
        val appLabel = try {
            service.packageManager.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0))
                .loadLabel(service.packageManager).toString().take(80)
        } catch (_: PackageManager.NameNotFoundException) {
            packageName
        }
        val window = title?.takeIf { it.isNotBlank() && it != appLabel }
        val detail = listOfNotNull(appLabel, packageName.takeIf { it != appLabel }, window).joinToString("\n")

        val content = column(service).apply {
            padDp(18, 16, 18, 14)
            background = GradientDrawable().apply {
                setColor(palette.cardBg)
                cornerRadius = dpF(service, AcpmTheme.CARD_RADIUS.toFloat())
                setStroke(maxOf(1, dp(service, 1)), AcpmTheme.withAlpha(palette.brandIndigo, 0.40f))
            }
            elevation = dpF(service, 12f)

            addView(row(service).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(brandMarkView(service, 24), LinearLayout.LayoutParams(dp(service, 24), dp(service, 24)))
                addView(label(service, "AI SDK · Android Use", 13f, palette.textSecondary, bold = true).apply {
                    padDp(8, 0, 8, 0)
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(statusPill(service, palette, "Approval", palette.orange))
            })

            addView(label(service, "Allow access to this window?", 17f, palette.textPrimary, bold = true).apply {
                padDp(0, 12, 0, 0)
            })

            addView(innerWell(service, palette, paddingHDp = 12, paddingVDp = 9) {
                addView(label(service, detail, 13.5f, palette.textPrimary, bold = false))
            }, spaced(service, 10))

            addView(label(service, "Screen content may be sent to the configured model.", 12.5f, palette.textSecondary).apply {
                padDp(0, 10, 0, 0)
            })

            val deny = borderedButton(service, palette, "Deny") { decide(false) }.apply {
                filterTouchesWhenObscured = true
            }
            val allow = primaryButton(service, palette, "Allow once") { decide(true) }.apply {
                filterTouchesWhenObscured = true
            }
            addView(row(service).apply {
                gravity = Gravity.END or Gravity.CENTER_VERTICAL
                addView(deny)
                addView(allow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginStart = dp(service, 8)
                })
            }, spaced(service, 14))
        }

        val layout = WindowManager.LayoutParams(
            minOf(dp(service, 380), service.resources.displayMetrics.widthPixels - dp(service, 20)),
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_SECURE,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(service, 24)
            setTitle("AI SDK window approval")
        }
        manager.addView(content, layout)
        return Closeable { manager.removeViewImmediate(content) }
    }
}
