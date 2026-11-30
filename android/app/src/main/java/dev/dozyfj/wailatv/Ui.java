package dev.dozyfj.wailatv;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Дизайн-система Pulse, перенесённая в WailaTV: Glass UI (полупрозрачные карточки с бликовой обводкой),
 * акцентные «пилюли», светлая и тёмная палитры. Весь интерфейс строится кодом, без XML-разметки.
 */
final class Ui {
    final Activity activity;
    final boolean dark;

    Ui(Activity activity, boolean dark) {
        this.activity = activity;
        this.dark = dark;
    }

    int dp(float value) {
        return Math.round(activity.getResources().getDisplayMetrics().density * value);
    }

    int ink() {
        return dark ? 0xFFF1F3F5 : 0xFF222A32;
    }

    int muted() {
        return dark ? 0xFFBFC5CC : 0xFF4F5B68;
    }

    int accent() {
        return activity.getColor(dark ? R.color.waila_accent_dark : R.color.waila_accent_light);
    }

    int onAccent() {
        return dark ? 0xFF1A1B1D : 0xFFFFFFFF;
    }

    int background() {
        return dark ? 0xFF1A1E23 : 0xFFD9E1E9;
    }

    int outline() {
        return dark ? 0xFF555F69 : 0x826C7A89;
    }

    int success() {
        return dark ? 0xFF7FD69A : 0xFF1E7A3C;
    }

    int danger() {
        return dark ? 0xFFFF9C94 : 0xFFB3261E;
    }

    int warning() {
        return dark ? 0xFFFFCF7A : 0xFF8A5A00;
    }

    GradientDrawable surface(int fill, int radius, int outline) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(fill);
        shape.setCornerRadius(dp(radius));
        if (outline != 0) {
            shape.setStroke(dp(1.0f), outline);
        }
        return shape;
    }

    GradientDrawable accentPill(int radius) {
        return surface(accent(), radius, 0);
    }

    /** Стекло: полупрозрачная заливка с лёгким градиентом и светлой «бликовой» обводкой. */
    GradientDrawable glass(int radius) {
        GradientDrawable shape = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, dark
                ? new int[]{0x80404750, 0x60272C32} : new int[]{0xA6FCFDFF, 0x66EFF4F9});
        shape.setCornerRadius(dp(radius));
        shape.setStroke(dp(1.0f), dark ? 0x48AAB7C4 : 0xB3FFFFFF);
        return shape;
    }

    GradientDrawable card() {
        return glass(14);
    }

    GradientDrawable tinted(int color, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor((color & 0x00FFFFFF) | (dark ? 0x2E000000 : 0x24000000));
        shape.setCornerRadius(dp(radius));
        shape.setStroke(dp(1.0f), (color & 0x00FFFFFF) | 0x66000000);
        return shape;
    }

    Drawable barSurface(int edge) {
        int fill = dark ? 0xA022262B : 0xA0F1F5F9;
        LayerDrawable background = new LayerDrawable(new Drawable[]{new ColorDrawable(fill), new ColorDrawable(outline())});
        background.setLayerHeight(1, dp(1.0f));
        background.setLayerGravity(1, edge | Gravity.FILL_HORIZONTAL);
        return background;
    }

    Drawable ripple(Drawable content) {
        return new RippleDrawable(ColorStateList.valueOf(dark ? 0x33FFFFFF : 0x26303030), content, content == null ? null : content);
    }

    LinearLayout column() {
        LinearLayout view = new LinearLayout(activity);
        view.setOrientation(LinearLayout.VERTICAL);
        return view;
    }

    LinearLayout row() {
        LinearLayout view = new LinearLayout(activity);
        view.setOrientation(LinearLayout.HORIZONTAL);
        view.setGravity(Gravity.CENTER_VERTICAL);
        return view;
    }

    TextView text(String value, int size, int color, boolean bold) {
        TextView view = new TextView(activity);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        if (bold) {
            view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        }
        return view;
    }

    TextView title(String value) {
        return text(value, 17, ink(), true);
    }

    TextView body(String value) {
        TextView view = text(value, 14, muted(), false);
        view.setLineSpacing(0, 1.1f);
        return view;
    }

    TextView mono(String value) {
        TextView view = text(value, 11, ink(), false);
        view.setTypeface(Typeface.MONOSPACE);
        view.setTextIsSelectable(true);
        return view;
    }

    Button button(String title, boolean primary) {
        Button b = new Button(activity);
        b.setText(title);
        b.setAllCaps(false);
        b.setTextSize(15.0f);
        b.setMinHeight(dp(48.0f));
        b.setMinimumHeight(dp(48.0f));
        b.setStateListAnimator(null);
        b.setTextColor(primary ? onAccent() : ink());
        b.setBackground(ripple(primary ? accentPill(16) : card()));
        return b;
    }

    TextView chip(String label, int color) {
        TextView chip = text(label, 12, color, true);
        chip.setPadding(dp(10.0f), dp(4.0f), dp(10.0f), dp(4.0f));
        chip.setBackground(tinted(color, 12));
        chip.setSingleLine(true);
        chip.setEllipsize(TextUtils.TruncateAt.END);
        return chip;
    }

    LinearLayout newCard() {
        LinearLayout card = column();
        card.setBackground(card());
        card.setPadding(dp(16.0f), dp(14.0f), dp(16.0f), dp(14.0f));
        return card;
    }

    LinearLayout.LayoutParams cardParams() {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = dp(12.0f);
        return params;
    }

    LinearLayout.LayoutParams gap(int top) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(top);
        return params;
    }

    ImageView icon(int resource, int size, int tint) {
        ImageView view = new ImageView(activity);
        view.setImageResource(resource);
        view.setImageTintList(ColorStateList.valueOf(tint));
        view.setLayoutParams(new LinearLayout.LayoutParams(dp(size), dp(size)));
        return view;
    }

    View spacer() {
        View view = new View(activity);
        view.setLayoutParams(new LinearLayout.LayoutParams(0, 1, 1.0f));
        return view;
    }

    View divider() {
        View view = new View(activity);
        view.setBackgroundColor(outline());
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, Math.max(1, dp(0.7f)));
        params.topMargin = dp(10.0f);
        params.bottomMargin = dp(10.0f);
        view.setLayoutParams(params);
        return view;
    }
}
