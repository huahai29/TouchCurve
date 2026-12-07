package com.touchcurve.app;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;

/** High-contrast, accessible visual design tokens and drawable builders. */
final class UiTheme {
    static final int BG_CANVAS = 0xFFF3F7F6;
    static final int SURFACE = 0xFFFFFFFF;
    static final int SURFACE_ALT = 0xFFF7FAF9;
    static final int BORDER = 0xFFD5E1DF;

    static final int INK_PRIMARY = 0xFF0E1D24;
    static final int INK_SECONDARY = 0xFF475B63;
    static final int INK_MUTED = 0xFF6B7F87;

    static final int TEAL = 0xFF006B5F;
    static final int TEAL_SOFT = 0xFFE2F2EF;
    static final int PLUM = 0xFF6B3282;
    static final int PLUM_SOFT = 0xFFF3EAF7;
    static final int ACCENT = 0xFFB34414;
    static final int ACCENT_SOFT = 0xFFFCECE4;

    static final int OK_FG = 0xFF0A6640;
    static final int OK_BG = 0xFFE3F5EC;
    static final int WARN_FG = 0xFF934B00;
    static final int WARN_BG = 0xFFFFF1DC;
    static final int ERR_FG = 0xFF9E2A2B;
    static final int ERR_BG = 0xFFFCEAEA;

    static final int DISABLED_BG = 0xFFE6ECEB;
    static final int DISABLED_FG = 0xFF8A999E;

    private UiTheme() {}

    static int dp(Context ctx, float value) {
        return Math.round(value * ctx.getResources().getDisplayMetrics().density);
    }

    static Drawable card(Context ctx, int bgColor, int strokeColor, float radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(bgColor);
        d.setCornerRadius(dp(ctx, radiusDp));
        if (strokeColor != 0) {
            d.setStroke(Math.max(1, dp(ctx, 1)), strokeColor);
        }
        return d;
    }

    static Drawable pill(Context ctx, int bgColor, int strokeColor) {
        return card(ctx, bgColor, strokeColor, 999);
    }

    static Drawable accentBar(Context ctx, int color) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(ctx, 4));
        return d;
    }

    static Drawable filledButton(Context ctx, int normalBg, float radiusDp) {
        GradientDrawable normal = new GradientDrawable();
        normal.setColor(normalBg);
        normal.setCornerRadius(dp(ctx, radiusDp));

        GradientDrawable disabled = new GradientDrawable();
        disabled.setColor(DISABLED_BG);
        disabled.setCornerRadius(dp(ctx, radiusDp));

        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{-android.R.attr.state_enabled}, disabled);
        states.addState(new int[]{}, normal);

        int rippleColor = Color.argb(46, 255, 255, 255);
        return new RippleDrawable(ColorStateList.valueOf(rippleColor), states, null);
    }

    static Drawable outlinedButton(Context ctx, int bgColor, int strokeColor, float radiusDp) {
        GradientDrawable normal = new GradientDrawable();
        normal.setColor(bgColor);
        normal.setCornerRadius(dp(ctx, radiusDp));
        normal.setStroke(Math.max(1, dp(ctx, 1.2f)), strokeColor);

        GradientDrawable disabled = new GradientDrawable();
        disabled.setColor(DISABLED_BG);
        disabled.setCornerRadius(dp(ctx, radiusDp));
        disabled.setStroke(Math.max(1, dp(ctx, 1)), BORDER);

        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{-android.R.attr.state_enabled}, disabled);
        states.addState(new int[]{}, normal);

        int rippleColor = Color.argb(28, 0, 107, 95);
        return new RippleDrawable(ColorStateList.valueOf(rippleColor), states, null);
    }
}
