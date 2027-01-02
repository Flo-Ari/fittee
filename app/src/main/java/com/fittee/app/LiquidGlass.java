package com.fittee.app;

import android.annotation.SuppressLint;
import android.app.AlertDialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.ShapeDrawable;
import android.graphics.drawable.shapes.OvalShape;
import android.os.Build;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Reusable Liquid Glass rendering primitives tailored for Android API 30+.
 * Uses translucent layered fills with edge-restricted refraction bands, subtle
 * chromatic dispersion, directional specular rims, press springs, and API 31+
 * live RenderNode/window blur with safe fallback to layered glass.
 */
final class LiquidGlass {
    private static final DecelerateInterpolator PRESS_IN = new DecelerateInterpolator(1.6f);
    private static final OvershootInterpolator PRESS_OUT = new OvershootInterpolator(1.6f);

    enum Tier {
        DOCK,
        HEADER_PILL,
        CARD,
        CARD_COMPACT,
        FIELD,
        CAPSULE_ACTIVE,
        CAPSULE_IDLE,
        CAPSULE_DANGER,
        NAV_ACTIVE,
        DIALOG
    }

    static final class BackdropDrawable extends Drawable {
        private final boolean dark;
        private final Paint base = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint washA = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint washB = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint washC = new Paint(Paint.ANTI_ALIAS_FLAG);

        BackdropDrawable(boolean dark) {
            this.dark = dark;
            base.setColor(dark ? 0xff0e1511 : 0xfff2f4ed);
        }

        @Override protected void onBoundsChange(Rect bounds) {
            super.onBoundsChange(bounds);
            float w = bounds.width();
            float h = bounds.height();
            if (w <= 0 || h <= 0) return;
            float span = Math.max(w, h);
            if (dark) {
                washA.setShader(new RadialGradient(w * 0.14f, h * 0.08f, span * 0.62f,
                        new int[]{0x382b5e43, 0x002b5e43}, null, Shader.TileMode.CLAMP));
                washB.setShader(new RadialGradient(w * 0.90f, h * 0.24f, span * 0.56f,
                        new int[]{0x2a214a42, 0x00214a42}, null, Shader.TileMode.CLAMP));
                washC.setShader(new RadialGradient(w * 0.46f, h * 0.92f, span * 0.68f,
                        new int[]{0x2e35644a, 0x0035644a}, null, Shader.TileMode.CLAMP));
            } else {
                washA.setShader(new RadialGradient(w * 0.14f, h * 0.08f, span * 0.62f,
                        new int[]{0x2e9dd4ae, 0x009dd4ae}, null, Shader.TileMode.CLAMP));
                washB.setShader(new RadialGradient(w * 0.90f, h * 0.24f, span * 0.56f,
                        new int[]{0x28e2eca8, 0x00e2eca8}, null, Shader.TileMode.CLAMP));
                washC.setShader(new RadialGradient(w * 0.46f, h * 0.92f, span * 0.68f,
                        new int[]{0x2479a98a, 0x0079a98a}, null, Shader.TileMode.CLAMP));
            }
        }

        @Override public void draw(Canvas canvas) {
            Rect b = getBounds();
            if (b.isEmpty()) return;
            canvas.drawRect(b, base);
            canvas.drawRect(b, washA);
            canvas.drawRect(b, washB);
            canvas.drawRect(b, washC);
        }

        @Override public void setAlpha(int alpha) {}
        @Override public void setColorFilter(ColorFilter colorFilter) {}
        @Override public int getOpacity() { return PixelFormat.OPAQUE; }
    }

    static final class GlassDrawable extends Drawable {
        private final Ui ui;
        private final Tier tier;
        private final float radiusDp;
        private final boolean focused;
        private final RectF rect = new RectF();
        private final RectF insetRect = new RectF();
        private final Path clipPath = new Path();
        private final Paint body = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint refract = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint cool = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint warm = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float refractWidth;
        private final float fringeOffset;
        private final float rimWidth;
        private float cornerRadius;

        GlassDrawable(Ui ui, Tier tier, float radiusDp) {
            this(ui, tier, radiusDp, false);
        }

        GlassDrawable(Ui ui, Tier tier, float radiusDp, boolean focused) {
            this.ui = ui;
            this.tier = tier;
            this.radiusDp = radiusDp;
            this.focused = focused;
            float density = ui.dp(100) / 100f;
            refractWidth = Math.max(2f, (tier == Tier.CARD || tier == Tier.DIALOG || tier == Tier.DOCK ? 3.2f : 2.2f) * density);
            fringeOffset = Math.max(0.75f, 0.75f * density);
            rimWidth = Math.max(1f, (focused ? 1.5f : 1.0f) * density);
            refract.setStyle(Paint.Style.STROKE);
            refract.setStrokeWidth(refractWidth);
            cool.setStyle(Paint.Style.STROKE);
            cool.setStrokeWidth(Math.max(1f, 1.15f * density));
            warm.setStyle(Paint.Style.STROKE);
            warm.setStrokeWidth(Math.max(1f, 1.15f * density));
            rim.setStyle(Paint.Style.STROKE);
            rim.setStrokeWidth(rimWidth);
            configureFringes();
        }

        private void configureFringes() {
            boolean dark = ui.dark;
            if (tier == Tier.CAPSULE_ACTIVE) {
                cool.setColor(dark ? 0x2a76ecf8 : 0x2268d2e6);
                warm.setColor(dark ? 0x1ee8c486 : 0x18f0b880);
            } else if (tier == Tier.CAPSULE_DANGER) {
                cool.setColor(dark ? 0x1e88c8dc : 0x1874b8ce);
                warm.setColor(dark ? 0x36ff988c : 0x2ee07060);
            } else {
                cool.setColor(dark ? 0x3262d8e8 : 0x2856c4d8);
                warm.setColor(dark ? 0x28f2a97e : 0x20e89b72);
            }
        }

        @Override protected void onBoundsChange(Rect bounds) {
            super.onBoundsChange(bounds);
            float w = bounds.width();
            float h = bounds.height();
            if (w <= 0 || h <= 0) return;
            rect.set(bounds);
            cornerRadius = radiusDp < 0 ? h / 2f : Math.min(ui.dp(radiusDp), Math.min(w, h) / 2f);
            clipPath.rewind();
            clipPath.addRoundRect(rect, cornerRadius, cornerRadius, Path.Direction.CW);
            float refractInset = refractWidth / 2f + rimWidth * 0.4f;
            insetRect.set(rect.left + refractInset, rect.top + refractInset,
                    rect.right - refractInset, rect.bottom - refractInset);
            body.setShader(bodyShader(rect));
            refract.setShader(refractShader(rect));
            rim.setShader(rimShader(rect));
        }

        private Shader bodyShader(RectF r) {
            boolean dark = ui.dark;
            int[] colors = switch (tier) {
                case DOCK -> dark
                        ? new int[]{0xe6223128, 0xd819241d, 0xe2202d25}
                        : new int[]{0xecfbfdf7, 0xdceff4eb, 0xe6fafcf5};
                case DIALOG -> dark
                        ? new int[]{0xec25332b, 0xe41c2620, 0xe8212d26}
                        : new int[]{0xf2fcfef8, 0xecf3f7ef, 0xf0fafdf6};
                case HEADER_PILL -> dark
                        ? new int[]{0xa82a3b31, 0x861f2c24, 0x9c26352c}
                        : new int[]{0xccffffff, 0xaef4f7f0, 0xc0fbfcf6};
                case CARD -> dark
                        ? new int[]{0xbe24332a, 0xa41b2620, 0xb4202d25}
                        : new int[]{0xe6ffffff, 0xd4f7faf3, 0xe0fcfef8};
                case CARD_COMPACT -> dark
                        ? new int[]{0xb624332a, 0x9c1b2620, 0xac212e26}
                        : new int[]{0xe2ffffff, 0xcff5f8f1, 0xdcfafcf6};
                case FIELD -> dark
                        ? new int[]{0x961a241e, 0x80161e19, 0x8e19221c}
                        : new int[]{0xbcf4f7ef, 0xa6edf2e7, 0xb4f2f6ed};
                case CAPSULE_ACTIVE -> dark
                        ? new int[]{0xee4c7a5d, 0xe03a6048, 0xe8446e54}
                        : new int[]{0xf0375a48, 0xe2264033, 0xec2f4f3e};
                case CAPSULE_IDLE -> dark
                        ? new int[]{0xb02e4035, 0x9224332a, 0xa42a3a30}
                        : new int[]{0xd4eef3e7, 0xb8e2eada, 0xc8e9f0e2};
                case CAPSULE_DANGER -> dark
                        ? new int[]{0x528d3932, 0x3a642722, 0x487a3029}
                        : new int[]{0x42e48a7e, 0x2cd8766a, 0x36df8074};
                case NAV_ACTIVE -> dark
                        ? new int[]{0xbc3c5746, 0x9e2f4638, 0xb0375040}
                        : new int[]{0xdce6efe0, 0xc6d8e6cf, 0xd2e1ebda};
            };
            return new LinearGradient(r.left, r.top, r.right, r.bottom,
                    colors, new float[]{0f, 0.52f, 1f}, Shader.TileMode.CLAMP);
        }

        private Shader refractShader(RectF r) {
            boolean dark = ui.dark;
            int[] colors;
            if (tier == Tier.CAPSULE_ACTIVE) {
                colors = new int[]{dark ? 0x40dcf8e4 : 0x38e8f8ed, 0x00000000, dark ? 0x2ab8ebd0 : 0x24d8f2e0};
            } else if (tier == Tier.CAPSULE_DANGER) {
                colors = new int[]{dark ? 0x36ffc6be : 0x30f8aea4, 0x00000000, dark ? 0x22ff9a8d : 0x1ce88072};
            } else {
                colors = dark
                        ? new int[]{0x38e6f7ea, 0x0487a892, 0x24b7d9c0}
                        : new int[]{0x66ffffff, 0x05ffffff, 0x3cffffff};
            }
            return new LinearGradient(r.left, r.top, r.right, r.bottom,
                    colors, new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP);
        }

        private Shader rimShader(RectF r) {
            boolean dark = ui.dark;
            int[] colors;
            if (focused) {
                colors = new int[]{ui.accent, ui.accent, dark ? 0x80a8d7ac : 0x80294436};
            } else if (tier == Tier.CAPSULE_ACTIVE) {
                colors = dark
                        ? new int[]{0x86e0f8e5, 0x286da882, 0x52b8e8c6}
                        : new int[]{0x70e8f8ed, 0x2220382b, 0x44c2e0cc};
            } else if (tier == Tier.CAPSULE_DANGER) {
                colors = dark
                        ? new int[]{0x74ffb8ae, 0x288d3932, 0x46ff988a}
                        : new int[]{0x66e07468, 0x24c96054, 0x40e4887c};
            } else {
                colors = dark
                        ? new int[]{0x62e6f7ea, 0x1e87a892, 0x38b7d9c0}
                        : new int[]{0xf0ffffff, 0x389bb0a1, 0x8affffff};
            }
            return new LinearGradient(r.left, r.top, r.right, r.bottom,
                    colors, new float[]{0f, 0.48f, 1f}, Shader.TileMode.CLAMP);
        }

        @Override public void draw(Canvas canvas) {
            if (rect.isEmpty()) return;
            int save = canvas.save();
            canvas.clipPath(clipPath);
            // Layer 1: frosted translucent body keeping center crisp.
            canvas.drawRoundRect(rect, cornerRadius, cornerRadius, body);
            // Layer 2: edge-restricted refraction band.
            if (insetRect.width() > 0 && insetRect.height() > 0) {
                float ir = Math.max(0f, cornerRadius - refractWidth * 0.5f);
                canvas.drawRoundRect(insetRect, ir, ir, refract);
            }
            // Layer 3: subtle edge-only chromatic dispersion fringes.
            canvas.save();
            canvas.translate(-fringeOffset, -fringeOffset);
            canvas.drawRoundRect(rect, cornerRadius, cornerRadius, cool);
            canvas.restore();
            canvas.save();
            canvas.translate(fringeOffset, fringeOffset);
            canvas.drawRoundRect(rect, cornerRadius, cornerRadius, warm);
            canvas.restore();
            canvas.restoreToCount(save);

            // Layer 4: crisp directional specular highlight rim.
            float half = rimWidth / 2f;
            canvas.drawRoundRect(rect.left + half, rect.top + half,
                    rect.right - half, rect.bottom - half,
                    Math.max(0f, cornerRadius - half), Math.max(0f, cornerRadius - half), rim);
        }

        @Override public void getOutline(Outline outline) {
            if (rect.isEmpty()) return;
            outline.setRoundRect((int) rect.left, (int) rect.top, (int) rect.right, (int) rect.bottom, cornerRadius);
            outline.setAlpha(0.18f);
        }

        @Override public void setAlpha(int alpha) {}
        @Override public void setColorFilter(ColorFilter colorFilter) {}
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    @SuppressLint("ViewConstructor")
    static final class GlassDockLayout extends LinearLayout {
        private final Ui ui;
        private final GlassDrawable glass;
        private final Path clipPath = new Path();
        private final RectF pill = new RectF();
        private final Object liveBackdrop;
        private View backdropSource;
        private TabPager pager;
        private boolean backdropDirty = true;
        private boolean capturing;

        GlassDockLayout(Context context, Ui ui) {
            super(context);
            this.ui = ui;
            setOrientation(HORIZONTAL);
            setWillNotDraw(false);
            glass = new GlassDrawable(ui, Tier.DOCK, -1);
            liveBackdrop = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                    ? LiveBackdrop.create(ui.dp(14)) : null;
            setElevation(ui.dp(10));
            setOutlineProvider(new ViewOutlineProvider() {
                @Override public void getOutline(View view, Outline outline) {
                    int w = view.getWidth();
                    int h = view.getHeight();
                    if (w > 0 && h > 0) {
                        outline.setRoundRect(0, 0, w, h, h / 2f);
                        outline.setAlpha(0.18f);
                    }
                }
            });
            setClipToOutline(false);
        }

        void setBackdropSource(TabPager source) {
            this.backdropSource = source;
            this.pager = source;
            invalidateBackdrop();
        }

        void invalidateBackdrop() {
            backdropDirty = true;
            if (getVisibility() == VISIBLE) postInvalidateOnAnimation();
        }

        @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            pill.set(0, 0, w, h);
            glass.setBounds(0, 0, w, h);
            clipPath.rewind();
            clipPath.addRoundRect(pill, h / 2f, h / 2f, Path.Direction.CW);
            backdropDirty = true;
            invalidateOutline();
        }

        @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
            super.onLayout(changed, l, t, r, b);
            if (changed) backdropDirty = true;
        }

        @Override protected void onDraw(Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;
            glass.setBounds(0, 0, w, h);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                    && liveBackdrop != null
                    && backdropSource != null
                    && !capturing
                    && canvas.isHardwareAccelerated()
                    && backdropSource.getWidth() > 0
                    && backdropSource.getHeight() > 0
                    && (pager == null || !pager.isGesturing())) {
                capturing = true;
                int save = canvas.save();
                try {
                    canvas.clipPath(clipPath);
                    if (backdropDirty) {
                        LiveBackdrop.record(liveBackdrop, backdropSource, ui.paper, getLeft(), getTop(), w, h);
                        backdropDirty = false;
                    }
                    LiveBackdrop.draw(liveBackdrop, canvas);
                } catch (RuntimeException ignored) {
                    // Clean fallback to pure translucent glass layer on unsupported GPUs.
                } finally {
                    canvas.restoreToCount(save);
                    capturing = false;
                }
            }
            glass.draw(canvas);
        }
    }

    @android.annotation.TargetApi(Build.VERSION_CODES.S)
    private static final class LiveBackdrop {
        private final RenderNode node = new RenderNode("fittee-dock-backdrop");

        private LiveBackdrop(float blurPx) {
            ColorMatrix matrix = new ColorMatrix();
            matrix.setSaturation(1.22f);
            RenderEffect blur = RenderEffect.createBlurEffect(blurPx, blurPx, Shader.TileMode.CLAMP);
            RenderEffect saturate = RenderEffect.createColorFilterEffect(new ColorMatrixColorFilter(matrix));
            node.setRenderEffect(RenderEffect.createChainEffect(saturate, blur));
        }

        static Object create(float blurPx) {
            return new LiveBackdrop(blurPx);
        }

        static void record(Object holder, View source, int baseColor, int leftInRoot, int topInRoot, int width, int height) {
            LiveBackdrop backdrop = (LiveBackdrop) holder;
            backdrop.node.setPosition(0, 0, width, height);
            Canvas recording = backdrop.node.beginRecording(width, height);
            try {
                recording.drawColor(baseColor);
                recording.translate(-leftInRoot, -topInRoot);
                source.draw(recording);
            } finally {
                backdrop.node.endRecording();
            }
        }

        static void draw(Object holder, Canvas canvas) {
            canvas.drawRenderNode(((LiveBackdrop) holder).node);
        }
    }

    @android.annotation.TargetApi(Build.VERSION_CODES.S)
    private static final class DialogBlur {
        static void apply(Window window, int backgroundBlurPx, int behindBlurPx) {
            window.setBackgroundBlurRadius(backgroundBlurPx);
            window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND);
            WindowManager.LayoutParams params = window.getAttributes();
            params.setBlurBehindRadius(behindBlurPx);
            window.setAttributes(params);
        }
    }

    static Drawable rippleMask(Ui ui, float radiusDp) {
        GradientDrawable mask = new GradientDrawable();
        mask.setColor(Color.WHITE);
        mask.setCornerRadius(radiusDp < 0 ? ui.dp(999) : ui.dp(radiusDp));
        return mask;
    }

    static Drawable glassRipple(Ui ui, Tier tier, float radiusDp) {
        int ripple = ui.dark ? 0x33a8d7ac : 0x2a3b644a;
        if (tier == Tier.CAPSULE_ACTIVE) ripple = 0x38ffffff;
        else if (tier == Tier.CAPSULE_DANGER) ripple = ui.dark ? 0x38ffa79e : 0x2cac3a35;
        return new RippleDrawable(ColorStateList.valueOf(ripple),
                new GlassDrawable(ui, tier, radiusDp), rippleMask(ui, radiusDp));
    }

    static Drawable borderlessRipple(Ui ui) {
        int ripple = ui.dark ? 0x33a8d7ac : 0x264e7456;
        return new RippleDrawable(ColorStateList.valueOf(ripple), null, new ShapeDrawable(new OvalShape()));
    }

    @SuppressLint("ClickableViewAccessibility")
    static void attachSpring(View view, boolean subtle) {
        float down = subtle ? 0.985f : 0.96f;
        view.setOnTouchListener((target, event) -> {
            if (!target.isEnabled()) return false;
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN -> target.animate().cancel();
                case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    target.animate().scaleX(1f).scaleY(1f).setDuration(210).setInterpolator(PRESS_OUT).start();
                    return false;
                }
                default -> { return false; }
            }
            target.animate().scaleX(down).scaleY(down).setDuration(90).setInterpolator(PRESS_IN).start();
            return false;
        });
    }

    static void showDialog(AlertDialog dialog, Ui ui, Runnable onShow) {
        dialog.setOnShowListener(ignored -> {
            Window window = dialog.getWindow();
            if (window != null) {
                Drawable glass = new GlassDrawable(ui, Tier.DIALOG, 26);
                window.setBackgroundDrawable(new InsetDrawable(glass, ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12)));
                window.setDimAmount(ui.dark ? 0.48f : 0.28f);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    try {
                        DialogBlur.apply(window, ui.dp(24), ui.dp(18));
                    } catch (RuntimeException ignoredBlur) {
                        // Graceful degradation when window blur is unavailable.
                    }
                }
            }
            int titleId = dialog.getContext().getResources().getIdentifier("alertTitle", "id", "android");
            if (titleId != 0) {
                TextView title = dialog.findViewById(titleId);
                if (title != null) title.setTextColor(ui.ink);
            }
            TextView message = dialog.findViewById(android.R.id.message);
            if (message != null) message.setTextColor(ui.muted);
            styleDialogButton(dialog.getButton(AlertDialog.BUTTON_POSITIVE), ui, Tier.CAPSULE_ACTIVE, Color.WHITE);
            styleDialogButton(dialog.getButton(AlertDialog.BUTTON_NEGATIVE), ui, Tier.CAPSULE_IDLE, ui.ink);
            styleDialogButton(dialog.getButton(AlertDialog.BUTTON_NEUTRAL), ui, Tier.CAPSULE_IDLE, ui.accent);
            if (onShow != null) onShow.run();
        });
        dialog.show();
    }

    private static void styleDialogButton(Button button, Ui ui, Tier tier, int color) {
        if (button == null || button.getVisibility() != View.VISIBLE) return;
        button.setAllCaps(false);
        button.setTextSize(14);
        button.setTextColor(color);
        button.setMinHeight(ui.dp(40));
        button.setMinimumHeight(ui.dp(40));
        button.setMinWidth(ui.dp(60));
        button.setPadding(ui.dp(14), ui.dp(6), ui.dp(14), ui.dp(6));
        button.setBackground(glassRipple(ui, tier, -1));
        if (button.getLayoutParams() instanceof LinearLayout.LayoutParams params) {
            params.setMarginStart(ui.dp(6));
            params.setMarginEnd(ui.dp(2));
            button.setLayoutParams(params);
        }
        attachSpring(button, false);
    }

    private LiquidGlass() {}
}
