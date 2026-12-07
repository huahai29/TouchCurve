package com.touchcurve.app;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowInsetsController;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Dual-palette (Warm Light & Low-Vision High-Contrast Dark) design system
 * and accessible native drawable/widget builders.
 */
final class UiTheme {
    private UiTheme() {}

    static final class Palette {
        final boolean dark;
        final int bgCanvas;
        final int surface;
        final int surfaceAlt;
        final int surfaceTint;
        final int border;
        final int divider;
        final int gridLine;

        final int inkPrimary;
        final int inkSecondary;
        final int inkMuted;

        final int teal;
        final int tealSoft;
        final int tealFillTop;
        final int tealOnFilled;

        final int plum;
        final int plumSoft;
        final int plumFillTop;

        final int accent;
        final int accentSoft;
        final int accentBand;
        final int accentOnFilled;

        final int okFg;
        final int okBg;
        final int warnFg;
        final int warnBg;
        final int errFg;
        final int errBg;

        final int disabledBg;
        final int disabledFg;
        final int userBubbleBg;
        final int userBubbleFg;

        private Palette(
                boolean dark, int bgCanvas, int surface, int surfaceAlt, int surfaceTint,
                int border, int divider, int gridLine,
                int inkPrimary, int inkSecondary, int inkMuted,
                int teal, int tealSoft, int tealFillTop, int tealOnFilled,
                int plum, int plumSoft, int plumFillTop,
                int accent, int accentSoft, int accentBand, int accentOnFilled,
                int okFg, int okBg, int warnFg, int warnBg, int errFg, int errBg,
                int disabledBg, int disabledFg, int userBubbleBg, int userBubbleFg) {
            this.dark = dark;
            this.bgCanvas = bgCanvas;
            this.surface = surface;
            this.surfaceAlt = surfaceAlt;
            this.surfaceTint = surfaceTint;
            this.border = border;
            this.divider = divider;
            this.gridLine = gridLine;
            this.inkPrimary = inkPrimary;
            this.inkSecondary = inkSecondary;
            this.inkMuted = inkMuted;
            this.teal = teal;
            this.tealSoft = tealSoft;
            this.tealFillTop = tealFillTop;
            this.tealOnFilled = tealOnFilled;
            this.plum = plum;
            this.plumSoft = plumSoft;
            this.plumFillTop = plumFillTop;
            this.accent = accent;
            this.accentSoft = accentSoft;
            this.accentBand = accentBand;
            this.accentOnFilled = accentOnFilled;
            this.okFg = okFg;
            this.okBg = okBg;
            this.warnFg = warnFg;
            this.warnBg = warnBg;
            this.errFg = errFg;
            this.errBg = errBg;
            this.disabledBg = disabledBg;
            this.disabledFg = disabledFg;
            this.userBubbleBg = userBubbleBg;
            this.userBubbleFg = userBubbleFg;
        }
    }

    private static final Palette LIGHT = new Palette(
            false,
            0xFFEEF3F2, 0xFFFFFFFF, 0xFFF6F9F8, 0xFFE2ECEA,
            0xFFD5E1DF, 0xFFE2EAE8, 0xFFEBF1F0,
            0xFF0E1D24, 0xFF475B63, 0xFF6A7E86,
            0xFF006B5F, 0xFFE0F2EF, 0x38006B5F, 0xFFFFFFFF,
            0xFF6B3282, 0xFFF2E8F6, 0x336B3282,
            0xFFB34414, 0xFFFCEBE3, 0x22B34414, 0xFFFFFFFF,
            0xFF0A6640, 0xFFE3F5EC,
            0xFF934B00, 0xFFFFF1DC,
            0xFF9E2A2B, 0xFFFCEAEA,
            0xFFE5ECEB, 0xFF8A999E,
            0xFF006B5F, 0xFFFFFFFF
    );

    private static final Palette HIGH_CONTRAST_DARK = new Palette(
            true,
            0xFF0B1215, 0xFF142026, 0xFF1B2A32, 0xFF21323C,
            0xFF2D434F, 0xFF23353F, 0xFF1D2D36,
            0xFFF3F8FA, 0xFFB2C5CD, 0xFF8198A2,
            0xFF33E6C6, 0xFF133834, 0x4433E6C6, 0xFF05241F,
            0xFFD99BFF, 0xFF2E1E3B, 0x3FD99BFF,
            0xFFFF8F5E, 0xFF3B2117, 0x2EFF8F5E, 0xFF260D03,
            0xFF5CE8A6, 0xFF123527,
            0xFFFFC46B, 0xFF3A2A10,
            0xFFFF8A8A, 0xFF3B1A1D,
            0xFF1C2B33, 0xFF5A707A,
            0xFF165B52, 0xFFF4FBFA
    );

    static Palette palette(boolean dark) {
        return dark ? HIGH_CONTRAST_DARK : LIGHT;
    }

    static int dp(Context ctx, float value) {
        return Math.round(value * ctx.getResources().getDisplayMetrics().density);
    }

    @SuppressWarnings("deprecation")
    static void applyWindowChrome(Activity activity, Palette p) {
        Window window = activity.getWindow();
        if (window == null) return;
        window.setStatusBarColor(p.bgCanvas);
        window.setNavigationBarColor(p.dark ? 0xFF0B1215 : 0xFF0E1D24);
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController controller = window.getInsetsController();
            if (controller != null) {
                int mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS;
                controller.setSystemBarsAppearance(p.dark ? 0 : mask, mask);
            }
        } else {
            View decor = window.getDecorView();
            int flags = decor.getSystemUiVisibility();
            if (p.dark) {
                flags &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            } else {
                flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            }
            decor.setSystemUiVisibility(flags);
        }
    }

    static Drawable surface(Context ctx, int bgColor, float radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(bgColor);
        d.setCornerRadius(dp(ctx, radiusDp));
        return d;
    }

    static Drawable card(Context ctx, int bgColor, int strokeColor, float radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(bgColor);
        d.setCornerRadius(dp(ctx, radiusDp));
        if (strokeColor != 0) {
            d.setStroke(Math.max(1, dp(ctx, 1.2f)), strokeColor);
        }
        return d;
    }

    static Drawable pill(Context ctx, int bgColor, int strokeColor) {
        return card(ctx, bgColor, strokeColor, 999);
    }

    static Drawable segmentedTrack(Context ctx, Palette p) {
        return surface(ctx, p.surfaceTint, 16);
    }

    static Drawable segmentedThumb(Context ctx, Palette p) {
        return p.dark
                ? card(ctx, p.surfaceAlt, p.border, 12)
                : surface(ctx, p.surface, 12);
    }

    static Drawable navPill(Context ctx, int color) {
        return surface(ctx, color, 999);
    }

    static Drawable chatBubbleUser(Context ctx, Palette p) {
        float r = dp(ctx, 18);
        float small = dp(ctx, 5);
        GradientDrawable d = new GradientDrawable();
        d.setColor(p.userBubbleBg);
        d.setCornerRadii(new float[]{r, r, r, r, small, small, r, r});
        return d;
    }

    static Drawable chatBubbleAssistant(Context ctx, Palette p) {
        float r = dp(ctx, 18);
        float small = dp(ctx, 5);
        GradientDrawable d = new GradientDrawable();
        d.setColor(p.surface);
        if (p.dark) {
            d.setStroke(Math.max(1, dp(ctx, 1)), p.border);
        }
        d.setCornerRadii(new float[]{r, r, r, r, r, r, small, small});
        return d;
    }

    static Drawable circleButton(Context ctx, Palette p, int normalBg, int strokeColor) {
        GradientDrawable normal = new GradientDrawable();
        normal.setShape(GradientDrawable.OVAL);
        normal.setColor(normalBg);
        if (strokeColor != 0) {
            normal.setStroke(Math.max(1, dp(ctx, 1)), strokeColor);
        }

        GradientDrawable disabled = new GradientDrawable();
        disabled.setShape(GradientDrawable.OVAL);
        disabled.setColor(p.disabledBg);

        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{-android.R.attr.state_enabled}, disabled);
        states.addState(new int[]{}, normal);

        int rippleColor = p.dark ? Color.argb(46, 255, 255, 255) : Color.argb(34, 0, 107, 95);
        return new RippleDrawable(ColorStateList.valueOf(rippleColor), states, null);
    }

    static Drawable filledButton(Context ctx, Palette p, int normalBg, int strokeColor, float radiusDp) {
        GradientDrawable normal = new GradientDrawable();
        normal.setColor(normalBg);
        normal.setCornerRadius(dp(ctx, radiusDp));
        if (strokeColor != 0) {
            normal.setStroke(Math.max(1, dp(ctx, 1)), strokeColor);
        }

        GradientDrawable disabled = new GradientDrawable();
        disabled.setColor(p.disabledBg);
        disabled.setCornerRadius(dp(ctx, radiusDp));

        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{-android.R.attr.state_enabled}, disabled);
        states.addState(new int[]{}, normal);

        int rippleColor = p.dark ? Color.argb(50, 255, 255, 255) : Color.argb(40, 0, 0, 0);
        return new RippleDrawable(ColorStateList.valueOf(rippleColor), states, null);
    }

    static Drawable tintedIcon(Context ctx, int drawableRes, int color, int sizeDp) {
        Drawable raw = ctx.getDrawable(drawableRes);
        if (raw == null) return null;
        Drawable d = raw.mutate();
        d.setTint(color);
        int px = dp(ctx, sizeDp);
        d.setBounds(0, 0, px, px);
        return d;
    }

    /**
     * Native pill button that keeps its icon and label tightly centered side-by-side
     * (avoiding Android Button's far-left compoundDrawable gap) while exposing Button semantics to TalkBack.
     */
    static final class IconPillButton extends LinearLayout {
        private final ImageView iconView;
        private final TextView labelView;

        IconPillButton(Context ctx) {
            super(ctx);
            setOrientation(HORIZONTAL);
            setGravity(Gravity.CENTER);
            setClickable(true);
            setFocusable(true);

            iconView = new ImageView(ctx);
            iconView.setScaleType(ImageView.ScaleType.FIT_CENTER);
            iconView.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            addView(iconView);

            labelView = new TextView(ctx);
            labelView.setTypeface(Typeface.DEFAULT_BOLD);
            labelView.setSingleLine(true);
            labelView.setEllipsize(TextUtils.TruncateAt.END);
            labelView.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            addView(labelView);
        }

        void configure(int iconRes, String text, float textSp, int fgColor, int iconSizeDp, Drawable bg) {
            setBackground(bg);
            labelView.setText(text);
            labelView.setTextSize(textSp);
            labelView.setTextColor(fgColor);
            if (iconRes != 0) {
                iconView.setVisibility(VISIBLE);
                iconView.setImageResource(iconRes);
                iconView.setImageTintList(ColorStateList.valueOf(fgColor));
                int px = dp(getContext(), iconSizeDp);
                LayoutParams iLp = new LayoutParams(px, px);
                iLp.rightMargin = dp(getContext(), 6);
                iconView.setLayoutParams(iLp);
            } else {
                iconView.setVisibility(GONE);
            }
            if (getContentDescription() == null) {
                setContentDescription(text);
            }
        }

        void updateContent(int iconRes, String text, int fgColor, Drawable bg, String contentDesc) {
            setBackground(bg);
            labelView.setText(text);
            labelView.setTextColor(fgColor);
            if (iconRes != 0) {
                iconView.setVisibility(VISIBLE);
                iconView.setImageResource(iconRes);
                iconView.setImageTintList(ColorStateList.valueOf(fgColor));
            } else {
                iconView.setVisibility(GONE);
            }
            setContentDescription(contentDesc != null ? contentDesc : text);
        }

        @Override
        public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(info);
            info.setClassName("android.widget.Button");
        }
    }
}
