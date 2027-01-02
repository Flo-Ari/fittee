package com.fittee.app;

import android.app.AlertDialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.text.Editable;
import android.text.InputFilter;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextWatcher;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.Locale;
import java.util.function.Consumer;

final class Ui {
    final boolean dark;
    final int paper, surface, ink, muted, forest, sage, line, citron, rust, accent;
    final int kcalColor, starActive;
    private final Context context;

    Ui(Context context) {
        this.context = context;
        var light = new android.util.TypedValue();
        context.getTheme().resolveAttribute(android.R.attr.isLightTheme, light, true);
        dark = light.data == 0;
        paper = dark ? 0xff0e1511 : 0xfff2f4ed;
        surface = dark ? 0xff1d2721 : 0xfffffff9;
        ink = dark ? 0xffeff6ec : 0xff172b22;
        muted = dark ? 0xffb4c5b9 : 0xff506459;
        forest = dark ? 0xff40664f : 0xff294436;
        sage = dark ? 0xff2b3b31 : 0xffe4ecdc;
        line = dark ? 0xff425448 : 0xffd5ddd0;
        citron = 0xffe1ecaa;
        rust = dark ? 0xffffa79e : 0xffac3a35;
        accent = dark ? 0xffa8d7ac : forest;
        kcalColor = dark ? 0xffa6f0ae : 0xff1a5a37;
        starActive = dark ? 0xffffd166 : 0xffc77d00;
    }

    int dp(float value) {
        return Math.round(context.getResources().getDisplayMetrics().density * value);
    }

    TextView text(CharSequence value, int sp, int color, boolean bold) {
        TextView element = new TextView(context);
        element.setText(value);
        element.setTextSize(sp);
        element.setTextColor(color);
        element.setTypeface(Typeface.create("sans-serif", bold ? Typeface.BOLD : Typeface.NORMAL));
        return element;
    }

    CharSequence kcalSpan(String fullText, String numberText, float numberScale) {
        SpannableStringBuilder builder = new SpannableStringBuilder(fullText);
        int start = fullText.indexOf(numberText);
        if (start >= 0 && !numberText.isEmpty()) {
            int end = start + numberText.length();
            builder.setSpan(new RelativeSizeSpan(numberScale), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            builder.setSpan(new StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            builder.setSpan(new ForegroundColorSpan(kcalColor), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return builder;
    }

    LinearLayout column() {
        LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    LinearLayout row() {
        LinearLayout layout = new LinearLayout(context);
        layout.setGravity(Gravity.CENTER_VERTICAL);
        return layout;
    }

    void pad(View view, int x, int y) {
        view.setPadding(dp(x), dp(y), dp(x), dp(y));
    }

    void gap(LinearLayout parent, int value) {
        View space = new View(context);
        parent.addView(space, parent.getOrientation() == LinearLayout.VERTICAL
                ? new LinearLayout.LayoutParams(1, dp(value)) : new LinearLayout.LayoutParams(dp(value), 1));
    }

    GradientDrawable shape(int color, int radius, int stroke) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radius));
        if (stroke != 0) shape.setStroke(dp(1), stroke);
        return shape;
    }

    void click(View view, int background, int radius, int stroke, Runnable action) {
        int ripple = dark ? 0x33a8d7ac : 0x2a3b644a;
        view.setBackground(new RippleDrawable(ColorStateList.valueOf(ripple),
                shape(background, radius, stroke), LiquidGlass.rippleMask(this, radius)));
        view.setOnClickListener(ignored -> action.run());
        view.setFocusable(true);
        LiquidGlass.attachSpring(view, radius < 24 && stroke != 0);
    }

    void clickGlass(View view, LiquidGlass.Tier tier, float radiusDp, boolean subtleSpring, Runnable action) {
        view.setBackground(LiquidGlass.glassRipple(this, tier, radiusDp));
        view.setOnClickListener(ignored -> action.run());
        view.setFocusable(true);
        LiquidGlass.attachSpring(view, subtleSpring);
    }

    LinearLayout borderlessIcon(View icon, int sizeDp, String description, Runnable action) {
        LinearLayout hit = row();
        hit.setGravity(Gravity.CENTER);
        hit.setMinimumWidth(dp(sizeDp));
        hit.setMinimumHeight(dp(sizeDp));
        hit.addView(icon, new LinearLayout.LayoutParams(dp(18), dp(18)));
        hit.setContentDescription(description);
        hit.setBackground(LiquidGlass.borderlessRipple(this));
        hit.setOnClickListener(ignored -> action.run());
        hit.setFocusable(true);
        LiquidGlass.attachSpring(hit, false);
        return hit;
    }

    TextView button(String value, boolean primary, Runnable action) {
        TextView button = text(value, 15, primary ? Color.WHITE : ink, true);
        button.setMinHeight(dp(48));
        button.setGravity(Gravity.CENTER);
        pad(button, 16, 8);
        clickGlass(button, primary ? LiquidGlass.Tier.CAPSULE_ACTIVE : LiquidGlass.Tier.CAPSULE_IDLE,
                -1, false, action);
        return button;
    }

    TextView button(String value, int bg, int color, Runnable action) {
        TextView button = text(value, 15, color, true);
        button.setMinHeight(dp(48));
        button.setGravity(Gravity.CENTER);
        pad(button, 16, 8);
        LiquidGlass.Tier tier = color == rust ? LiquidGlass.Tier.CAPSULE_DANGER
                : bg == forest ? LiquidGlass.Tier.CAPSULE_ACTIVE : LiquidGlass.Tier.CAPSULE_IDLE;
        clickGlass(button, tier, -1, false, action);
        return button;
    }

    TextView chip(String value, boolean active, Runnable action) {
        TextView view = text(value, 13, active ? Color.WHITE : ink, true);
        view.setMinHeight(dp(44));
        view.setGravity(Gravity.CENTER);
        pad(view, 14, 6);
        clickGlass(view, active ? LiquidGlass.Tier.CAPSULE_ACTIVE : LiquidGlass.Tier.CAPSULE_IDLE,
                -1, false, action);
        view.setSelected(active);
        return view;
    }

    LinearLayout card() {
        LinearLayout card = column();
        card.setBackground(new LiquidGlass.GlassDrawable(this, LiquidGlass.Tier.CARD, 20));
        pad(card, 16, 14);
        return card;
    }

    LinearLayout compactCard() {
        LinearLayout card = column();
        card.setBackground(new LiquidGlass.GlassDrawable(this, LiquidGlass.Tier.CARD_COMPACT, 18));
        pad(card, 6, 10);
        return card;
    }

    void addCard(LinearLayout parent, LinearLayout card) {
        parent.addView(card, new LinearLayout.LayoutParams(-1, -2));
        gap(parent, 10);
    }

    void heading(LinearLayout parent, String value) {
        TextView heading = text(value, 18, ink, true);
        heading.setAccessibilityHeading(true);
        parent.addView(heading);
        gap(parent, 8);
    }

    void note(LinearLayout parent, String value) {
        TextView note = text(value, 14, muted, false);
        note.setLineSpacing(dp(3), 1f);
        parent.addView(note);
    }

    EditText field(String hint, String value, int type, int maxLength) {
        EditText field = new EditText(context);
        field.setTextSize(16);
        field.setTextColor(ink);
        field.setHintTextColor(muted);
        field.setSingleLine(true);
        field.setInputType(type);
        field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(maxLength)});
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused},
                new LiquidGlass.GlassDrawable(this, LiquidGlass.Tier.FIELD, 14, true));
        states.addState(new int[0],
                new LiquidGlass.GlassDrawable(this, LiquidGlass.Tier.FIELD, 14, false));
        field.setBackground(states);
        field.setMinHeight(dp(48));
        pad(field, 12, 8);
        field.setHint(hint);
        field.setText(value);
        return field;
    }

    void watch(EditText field, Consumer<String> action) {
        field.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                action.accept(s.toString());
            }
            @Override public void afterTextChanged(Editable editable) {}
        });
    }

    void showDialog(AlertDialog dialog) {
        LiquidGlass.showDialog(dialog, this, null);
    }

    void showDialog(AlertDialog dialog, Runnable onShow) {
        LiquidGlass.showDialog(dialog, this, onShow);
    }

    static String number(double value) {
        return format(value, "0.##");
    }

    static String weight(double value) {
        return format(value, "0.####");
    }

    private static String format(double value, String pattern) {
        return new DecimalFormat(pattern, DecimalFormatSymbols.getInstance(Locale.ROOT)).format(value);
    }

    static double decimal(String text) {
        if (text.length() > 20 || !text.matches("[0-9]+([.,][0-9]+)?|[.,][0-9]+")) {
            throw new NumberFormatException();
        }
        return Double.parseDouble(text.replace(',', '.'));
    }

    @android.annotation.SuppressLint("ViewConstructor") // Nav and action glyphs are created in code.
    static final class Glyph extends View {
        private final String kind;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        Glyph(Context context, String kind, int color) {
            super(context);
            this.kind = kind;
            paint.setColor(color);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.75f);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setStrokeCap(Paint.Cap.ROUND);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        @Override protected void onDraw(Canvas canvas) {
            float scale = Math.min(getWidth(), getHeight()) / 24f;
            canvas.save();
            canvas.translate((getWidth() - 24 * scale) / 2, (getHeight() - 24 * scale) / 2);
            canvas.scale(scale, scale);
            switch (kind) {
                case "calendar" -> {
                    canvas.drawRoundRect(3.5f, 5.5f, 20.5f, 20, 2, 2, paint);
                    line(canvas, 4, 10, 20, 10);
                    line(canvas, 8, 3, 8, 7);
                    line(canvas, 16, 3, 16, 7);
                    line(canvas, 8, 15, 10, 15);
                    line(canvas, 14, 15, 16, 15);
                }
                case "training" -> {
                    line(canvas, 7, 12, 17, 12);
                    canvas.drawRoundRect(4, 6, 7, 18, 1, 1, paint);
                    canvas.drawRoundRect(17, 6, 20, 18, 1, 1, paint);
                    line(canvas, 2, 9, 2, 15);
                    line(canvas, 22, 9, 22, 15);
                }
                case "food" -> {
                    canvas.drawArc(4, 3, 20, 19, 0, 180, false, paint);
                    line(canvas, 4, 11, 20, 11);
                    line(canvas, 9, 21, 15, 21);
                    canvas.drawArc(10, 3, 15, 9, 195, 115, false, paint);
                }
                case "camera" -> {
                    poly(canvas, 3, 7, 8, 7, 10, 4, 14, 4, 16, 7, 21, 7, 21, 19, 3, 19, 3, 7);
                    canvas.drawCircle(12, 13, 3, paint);
                }
                case "settings" -> {
                    line(canvas, 4, 6, 20, 6);
                    line(canvas, 4, 12, 20, 12);
                    line(canvas, 4, 18, 20, 18);
                    paint.setStrokeWidth(4);
                    line(canvas, 8, 5.5f, 8, 6.5f);
                    line(canvas, 15, 11.5f, 15, 12.5f);
                    line(canvas, 10, 17.5f, 10, 18.5f);
                    paint.setStrokeWidth(1.75f);
                }
                case "back" -> poly(canvas, 14, 5, 7, 12, 14, 19);
                case "next" -> poly(canvas, 10, 5, 17, 12, 10, 19);
                case "close" -> {
                    line(canvas, 6.5f, 6.5f, 17.5f, 17.5f);
                    line(canvas, 17.5f, 6.5f, 6.5f, 17.5f);
                }
                default -> poly(canvas, 8, 5, 15, 12, 8, 19);
            }
            canvas.restore();
        }

        private void line(Canvas canvas, float x1, float y1, float x2, float y2) {
            canvas.drawLine(x1, y1, x2, y2, paint);
        }

        private void poly(Canvas canvas, float... points) {
            Path path = new Path();
            path.moveTo(points[0], points[1]);
            for (int i = 2; i < points.length; i += 2) path.lineTo(points[i], points[i + 1]);
            canvas.drawPath(path, paint);
        }
    }
}
