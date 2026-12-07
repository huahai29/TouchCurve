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
 * Warm Linen & Espresso UI chrome paired with high-contrast Indigo (#3451D1)
 * and Amber (#E07A1F) data curves.
 */
final class UiTheme {
    private UiTheme() {}

    static final class Palette {
        final boolean dark;
        final int bgCanvas;
        final int surface;
        final int surfaceAlt;      // soft warm circle buttons (#F6F1EC)
        final int lattePill;       // active tab / tag / x-axis pill (#EFE5DC)
        final int segSelectedBg;   // active segmented item (#EADFD4)
        final int border;
        final int divider;
        final int axisLine;
        final int gridLine;
        final int cursorLine;

        final int inkPrimary;
        final int inkSecondary;
        final int inkMuted;

        // Primary UI Chrome Accent (Warm Espresso Brown #6E432C)
        final int brand;
        final int brandInk;        // dark espresso text on latte pills (#3D271B)
        final int ctaBg;
        final int ctaFg;

        // Series 1: Indigo Blue (#3451D1)
        final int series1;
        final int series1Soft;
        final int series1FillTop;
        final int series1OnFilled;

        // Series 2: Warm Amber (#E07A1F)
        final int series2;
        final int series2Soft;
        final int series2FillTop;
        final int series2OnFilled;

        // Compare / Range Highlight Accent
        final int accent;
        final int accentSoft;
        final int accentBand;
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
                boolean dark, int bgCanvas, int surface, int surfaceAlt, int lattePill, int segSelectedBg,
                int border, int divider, int axisLine, int gridLine, int cursorLine,
                int inkPrimary, int inkSecondary, int inkMuted,
                int brand, int brandInk, int ctaBg, int ctaFg,
                int series1, int series1Soft, int series1FillTop, int series1OnFilled,
                int series2, int series2Soft, int series2FillTop, int series2OnFilled,
                int accent, int accentSoft, int accentBand, int tooltipBg, int tooltipFg,
                int okFg, int okBg, int warnFg, int warnBg, int errFg, int errBg,
                int disabledBg, int disabledFg, int userBubbleBg, int userBubbleFg) {
            this.dark = dark;
            this.bgCanvas = bgCanvas;
            this.surface = surface;
            this.surfaceAlt = surfaceAlt;
            this.lattePill = lattePill;
            this.segSelectedBg = segSelectedBg;
            this.border = border;
            this.divider = divider;
            this.axisLine = axisLine;
            this.gridLine = gridLine;
            this.cursorLine = cursorLine;
            this.inkPrimary = inkPrimary;
            this.inkSecondary = inkSecondary;
            this.inkMuted = inkMuted;
            this.brand = brand;
            this.brandInk = brandInk;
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

    /** Matches uploaded warm cream-espresso design + #3451D1 / #E07A1F curves. */
    private static final Palette LIGHT = new Palette(
            false,
            0xFFF7F3EE, // bgCanvas: warm oatmeal cream
            0xFFFFFFFF, // surface: pure white card
            0xFFF6F1EC, // surfaceAlt: soft ivory circle buttons
            0xFFEFE5DC, // lattePill: warm latte pill (局部谷值 / 四月 / 底部选中块)
            0xFFEADFD4, // segSelectedBg: selected segment thumb
            0xFFEAE2D9, // border: subtle warm card edge
            0xFFEBE4DC, // divider: quiet warm hairline
            0xFFDFD7CE, // axisLine: left & bottom chart axis
            0xFFEBE5DE, // gridLine: dashed horizontal grid
            0xFFB8A08E, // cursorLine: thin vertical cursor line
            0xFF1C1510, // inkPrimary: deep espresso black
            0xFF5E5147, // inkSecondary: warm umber
            0xFF8C7E73, // inkMuted
            0xFF6E432C, // brand: roasted espresso brown (left bar, play button, speaker)
            0xFF3B2417, // brandInk: rich dark brown text on latte pills
            0xFF6E432C, 0xFFFFFFFF, // ctaBg / ctaFg
            0xFF3451D1, 0xFFEAEEFB, 0x1A3451D1, 0xFFFFFFFF, // series1: #3451D1 Indigo
            0xFFE07A1F, 0xFFFDF0E3, 0x18E07A1F, 0xFFFFFFFF, // series2: #E07A1F Amber
            0xFF6E432C, 0xFFEFE5DC, 0x186E432C, 0xFF2B1E17, 0xFFFFFFFF, // accent & tooltip
            0xFF1E7A4C, 0xFFE8F5EE, // ok
            0xFFB45309, 0xFFFEF2E0, // warn
            0xFFB91C1C, 0xFFFDECEC, // err
            0xFFF0EAE4, 0xFFB0A49A, // disabled
            0xFF6E432C, 0xFFFFFFFF  // user chat bubble
    );

    /** Harmonious Warm Espresso Dark Mode with luminous Indigo & Amber curves. */
    private static final Palette WARM_DARK = new Palette(
            true,
            0xFF13110F, // bgCanvas
            0xFF1D1916, // surface
            0xFF28221E, // surfaceAlt
            0xFF332922, // lattePill
            0xFF382C24, // segSelectedBg
            0xFF332B25, // border
            0xFF2B241F, // divider
            0xFF3A312A, // axisLine
            0xFF28221D, // gridLine
            0xFF7D6858, // cursorLine
            0xFFF5EFEA, // inkPrimary
            0xFFB8ABA0, // inkSecondary
            0xFF85786D, // inkMuted
            0xFFD49A78, // brand
            0xFFF5E6DC, // brandInk
            0xFF8B573B, 0xFFFFFFFF, // ctaBg / ctaFg
            0xFF6D86FF, 0xFF1E2647, 0x2E6D86FF, 0xFF0B122B, // series1 luminous indigo
            0xFFF59B42, 0xFF3B2816, 0x28F59B42, 0xFF261404, // series2 luminous amber
            0xFFD49A78, 0xFF332922, 0x24D49A78, 0xFFF5EFEA, 0xFF1C1510,
            0xFF4ADE80, 0xFF142E20,
            0xFFFBBF24, 0xFF362811,
            0xFFF87171, 0xFF37191C,
            0xFF241F1B, 0xFF63584F,
            0xFF8B573B, 0xFFFFFFFF
    );

    static Palette palette(boolean dark) {
        return dark ? WARM_DARK : LIGHT;
    }

    static int dp(Context ctx, float value) {
        return Math.round(value * ctx.getResources().getDisplayMetrics().density);
    }

    static void setThemedContentView(Activity activity, View content, Palette p) {
        activity.setContentView(content);
        applyWindowChrome(activity.getWindow(), p);
    }

    @SuppressWarnings("deprecation")
    private static void applyWindowChrome(Window window, Palette p) {
        View decor = window.peekDecorView();
        if (decor == null) return;
        window.setStatusBarColor(p.bgCanvas);
        window.setNavigationBarColor(p.surface);
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController controller = decor.getWindowInsetsController();
            if (controller != null) {
                int mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                controller.setSystemBarsAppearance(p.dark ? 0 : mask, mask);
            }
        } else {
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

    static Drawable segmentedOuterCard(Context ctx, Palette p) {
        return card(ctx, p.surface, p.dark ? p.border : 0, 18);
    }

    static Drawable segmentedSelectedThumb(Context ctx, Palette p) {
        return surface(ctx, p.segSelectedBg, 13);
    }

    static Drawable navActiveCard(Context ctx, Palette p) {
        return surface(ctx, p.lattePill, 16);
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
        float r = dp(ctx, 20);
        float small = dp(ctx, 6);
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

        int rippleColor = p.dark ? Color.argb(42, 255, 255, 255) : Color.argb(24, 110, 67, 44);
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

    /** Crisp geometric swatch (circle for Series 1, square for Series 2). */
    static Drawable seriesSwatch(Context ctx, int color, boolean circle) {
        final int size = dp(ctx, 8);
        final float r = dp(ctx, 2f);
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
                iLp.rightMargin = dp(getContext(), 7);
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
