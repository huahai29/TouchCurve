package com.touchcurve.app;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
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
 * Editorial Warm-Porcelain & Cobalt/Vermilion visual design system
 * (with Warm Obsidian Studio Dark Mode) and accessible native widget builders.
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

        // Primary CTA (sculpted charcoal ink in light mode, luminous ink in dark mode)
        final int ctaBg;
        final int ctaFg;

        // Series 1: Royal Cobalt Blue
        final int series1;
        final int series1Soft;
        final int series1FillTop;
        final int series1OnFilled;

        // Series 2: Warm Vermilion Coral
        final int series2;
        final int series2Soft;
        final int series2FillTop;
        final int series2OnFilled;

        // Compare / Range Highlight Accent: Warm Amber-Indigo
        final int accent;
        final int accentSoft;
        final int accentBand;
        final int accentOnFilled;

        // Floating Chart Tooltip (high-taste inverted ink capsule)
        final int tooltipBg;
        final int tooltipFg;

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
                int ctaBg, int ctaFg,
                int series1, int series1Soft, int series1FillTop, int series1OnFilled,
                int series2, int series2Soft, int series2FillTop, int series2OnFilled,
                int accent, int accentSoft, int accentBand, int accentOnFilled,
                int tooltipBg, int tooltipFg,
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
            this.ctaBg = ctaBg;
            this.ctaFg = ctaFg;
            this.series1 = series1;
            this.series1Soft = series1Soft;
            this.series1FillTop = series1FillTop;
            this.series1OnFilled = series1OnFilled;
            this.series2 = series2;
            this.series2Soft = series2Soft;
            this.series2FillTop = series2FillTop;
            this.series2OnFilled = series2OnFilled;
            this.accent = accent;
            this.accentSoft = accentSoft;
            this.accentBand = accentBand;
            this.accentOnFilled = accentOnFilled;
            this.tooltipBg = tooltipBg;
            this.tooltipFg = tooltipFg;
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

    /** Warm Porcelain Alabaster + Charcoal Ink + Cobalt & Vermilion. */
    private static final Palette LIGHT = new Palette(
            false,
            0xFFF6F5F1, // bgCanvas: warm porcelain paper
            0xFFFFFFFF, // surface: crisp white
            0xFFF1EFEA, // surfaceAlt: warm alabaster stone
            0xFFEBE8E1, // surfaceTint: segmented track
            0xFFE2DFD7, // border: subtle warm keyline
            0xFFEAE7E0, // divider: quiet hairline
            0xFFF0EEE8, // gridLine: whisper-soft chart grid
            0xFF17181C, // inkPrimary: deep editorial charcoal
            0xFF5C606A, // inkSecondary: balanced slate
            0xFF8C909B, // inkMuted: quiet caption gray
            0xFF17181C, 0xFFFFFFFF, // ctaBg / ctaFg: sculpted dark-ink primary pill
            0xFF2554E8, 0xFFEBF0FE, 0x282554E8, 0xFFFFFFFF, // series1: royal cobalt
            0xFFD94E34, 0xFFFCEEEB, 0x22D94E34, 0xFFFFFFFF, // series2: warm vermilion
            0xFF2554E8, 0xFFEBF0FE, 0x162554E8, 0xFFFFFFFF, // accent: cohesive cobalt highlight
            0xFF17181C, 0xFFFFFFFF, // tooltipBg / tooltipFg
            0xFF157347, 0xFFEAF5EF, // ok
            0xFFB45309, 0xFFFEF3E2, // warn
            0xFFB91C1C, 0xFFFDECEC, // err
            0xFFEAE8E2, 0xFFA2A6B0, // disabled
            0xFF1E222B, 0xFFFFFFFF  // user chat bubble: refined charcoal-indigo
    );

    /** Warm Obsidian Studio + Luminous Periwinkle-Cobalt & Sunset Coral. */
    private static final Palette STUDIO_DARK = new Palette(
            true,
            0xFF0F1115, // bgCanvas: warm obsidian
            0xFF171A21, // surface: graphite card
            0xFF20242E, // surfaceAlt: elevated stone
            0xFF13151B, // surfaceTint: recessed segmented track
            0xFF282D3A, // border: subtle graphite keyline
            0xFF222631, // divider
            0xFF1F232D, // gridLine
            0xFFF3F4F6, // inkPrimary
            0xFFA2A8B5, // inkSecondary
            0xFF6E7584, // inkMuted
            0xFFF3F4F6, 0xFF111318, // ctaBg / ctaFg: crisp luminous white pill
            0xFF638BFF, 0xFF1B2542, 0x36638BFF, 0xFF0A1228, // series1: luminous cobalt
            0xFFFF7A5C, 0xFF39201B, 0x30FF7A5C, 0xFF280D07, // series2: luminous coral
            0xFF638BFF, 0xFF1B2542, 0x24638BFF, 0xFF0A1228, // accent
            0xFFF3F4F6, 0xFF111318, // tooltipBg / tooltipFg
            0xFF4ADE80, 0xFF132E21, // ok
            0xFFFBBF24, 0xFF352811, // warn
            0xFFF87171, 0xFF37191C, // err
            0xFF1C2029, 0xFF565D6B, // disabled
            0xFF2554E8, 0xFFFFFFFF  // user chat bubble
    );

    static Palette palette(boolean dark) {
        return dark ? STUDIO_DARK : LIGHT;
    }

    static int dp(Context ctx, float value) {
        return Math.round(value * ctx.getResources().getDisplayMetrics().density);
    }

    @SuppressWarnings("deprecation")
    static void applyWindowChrome(Activity activity, Palette p) {
        Window window = activity.getWindow();
        if (window == null) return;
        window.setStatusBarColor(p.bgCanvas);
        window.setNavigationBarColor(p.surface);
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController controller = window.getInsetsController();
            if (controller != null) {
                int mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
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
            d.setStroke(Math.max(1, dp(ctx, 1f)), strokeColor);
        }
        return d;
    }

    static Drawable pill(Context ctx, int bgColor, int strokeColor) {
        return card(ctx, bgColor, strokeColor, 999);
    }

    static Drawable segmentedTrack(Context ctx, Palette p) {
        return card(ctx, p.surfaceTint, p.dark ? p.border : 0, 14);
    }

    static Drawable segmentedThumb(Context ctx, Palette p) {
        return p.dark
                ? card(ctx, p.surfaceAlt, p.border, 11)
                : surface(ctx, p.surface, 11);
    }

    static Drawable navPill(Context ctx, int color) {
        return surface(ctx, color, 999);
    }

    static Drawable chatBubbleUser(Context ctx, Palette p) {
        float r = dp(ctx, 20);
        float small = dp(ctx, 6);
        GradientDrawable d = new GradientDrawable();
        d.setColor(p.userBubbleBg);
        d.setCornerRadii(new float[]{r, r, r, r, small, small, r, r});
        return d;
    }

    static Drawable chatBubbleAssistant(Context ctx, Palette p) {
        float r = dp(ctx, 22);
        float small = dp(ctx, 6);
        GradientDrawable d = new GradientDrawable();
        d.setColor(p.surface);
        d.setStroke(Math.max(1, dp(ctx, 1)), p.dark ? p.border : p.divider);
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

        int rippleColor = p.dark ? Color.argb(42, 255, 255, 255) : Color.argb(24, 23, 24, 28);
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

        int rippleColor = p.dark ? Color.argb(46, 255, 255, 255) : Color.argb(30, 0, 0, 0);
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

    /** Crisp geometric swatch (circle for Series 1, rounded square for Series 2) replacing ASCII symbols. */
    static Drawable seriesSwatch(Context ctx, int color, boolean circle) {
        final int size = dp(ctx, 8);
        final float r = dp(ctx, 2.2f);
        Drawable d = new Drawable() {
            private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

            @Override
            public void draw(Canvas canvas) {
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(color);
                android.graphics.Rect b = getBounds();
                if (circle) {
                    canvas.drawCircle(b.exactCenterX(), b.exactCenterY(), b.width() / 2f, paint);
                } else {
                    canvas.drawRoundRect(b.left, b.top, b.right, b.bottom, r, r, paint);
                }
            }

            @Override
            public void setAlpha(int alpha) {}

            @Override
            public void setColorFilter(ColorFilter colorFilter) {}

            @Override
            @SuppressWarnings("deprecation")
            public int getOpacity() {
                return PixelFormat.TRANSLUCENT;
            }

            @Override
            public int getIntrinsicWidth() {
                return size;
            }

            @Override
            public int getIntrinsicHeight() {
                return size;
            }
        };
        d.setBounds(0, 0, size, size);
        return d;
    }

    /**
     * Native pill button keeping icon and label tightly centered side-by-side
     * while exposing standard Button semantics to TalkBack.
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
