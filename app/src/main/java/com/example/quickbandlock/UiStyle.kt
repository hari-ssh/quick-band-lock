package com.example.quickbandlock

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.ScrollView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat

object UiStyle {
    const val BG_COLOR = "#11131A"
    const val CARD_COLOR = "#1A202E"
    const val CARD_BORDER = "#2B3448"
    const val CARD_ACTIVE_COLOR = "#123228"
    const val CARD_ACTIVE_BORDER = "#10B981"
    const val TEXT_PRIMARY = "#F9FAFB"
    const val TEXT_SECONDARY = "#9CA3AF"
    const val TEXT_MUTED = "#7B8599"
    const val ACCENT = "#10B981"
    const val ACCENT_LIGHT = "#34D399"
    const val WARN = "#F59E0B"

    fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()

    fun horizontalPadding(context: Context): Int {
        val widthDp = context.resources.configuration.screenWidthDp
        return dp(context, if (widthDp >= 400) 16 else 12)
    }

    fun applyEdgeToEdge(
        activity: Activity,
        container: View,
        content: View,
        extraTopDp: Int = 14,
        extraBottomDp: Int = 28,
    ) {
        val window = activity.window
        WindowCompat.setDecorFitsSystemWindows(window, false)
        @Suppress("DEPRECATION")
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            window.statusBarColor = Color.parseColor(BG_COLOR)
            window.navigationBarColor = Color.parseColor(BG_COLOR)
        }
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }

        val hPad = horizontalPadding(activity)
        val topExtra = dp(activity, extraTopDp)
        val bottomExtra = dp(activity, extraBottomDp)

        ViewCompat.setOnApplyWindowInsetsListener(container) { _, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            content.setPadding(
                hPad + bars.left,
                topExtra + bars.top,
                hPad + bars.right,
                bottomExtra + bars.bottom,
            )
            insets
        }
        ViewCompat.requestApplyInsets(container)
    }

    fun cardDrawable(context: Context, active: Boolean = false): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(context, 14).toFloat()
            setColor(Color.parseColor(if (active) CARD_ACTIVE_COLOR else CARD_COLOR))
            setStroke(
                dp(context, 1),
                Color.parseColor(if (active) CARD_ACTIVE_BORDER else CARD_BORDER),
            )
        }

    fun badgeDrawable(context: Context, active: Boolean = false): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(context, 8).toFloat()
            setColor(Color.parseColor(if (active) "#065F46" else "#252D3F"))
        }

    fun styledButton(
        context: Context,
        label: String,
        primary: Boolean = false,
        active: Boolean = false,
        danger: Boolean = false,
        compact: Boolean = false,
        onClick: () -> Unit,
    ): Button = Button(context).apply {
        text = label
        isAllCaps = false
        textSize = if (compact) 12.5f else 13.5f
        gravity = Gravity.CENTER
        minWidth = 0
        minimumWidth = 0
        val vPad = dp(context, if (compact) 8 else 11)
        val hPad = dp(context, if (compact) 10 else 14)
        setPadding(hPad, vPad, hPad, vPad)
        minHeight = dp(context, if (compact) 40 else 46)
        minimumHeight = minHeight
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)

        val (bg, stroke, fg) = when {
            primary -> Triple("#10B981", "#10B981", "#071A13")
            active -> Triple("#134E3A", "#34D399", "#6EE7B7")
            danger -> Triple("#3A1D24", "#5C2A35", "#FCA5A5")
            else -> Triple("#252D3F", "#364158", "#F3F4F6")
        }
        setTextColor(Color.parseColor(fg))
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(context, 10).toFloat()
            setColor(Color.parseColor(bg))
            setStroke(dp(context, 1), Color.parseColor(stroke))
        }
        setOnClickListener { onClick() }
    }

    fun darkScroll(context: Context): ScrollView = ScrollView(context).apply {
        setBackgroundColor(Color.parseColor(BG_COLOR))
        isFillViewport = true
    }
}
