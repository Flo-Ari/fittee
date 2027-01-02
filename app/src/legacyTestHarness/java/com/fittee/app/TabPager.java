package com.fittee.app;

import android.annotation.SuppressLint;
import android.animation.ValueAnimator;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ScrollView;

@SuppressLint("ViewConstructor") // The pager is created in code with its tab host.
final class TabPager extends FrameLayout {
    private final LegacyActivity app;
    private final int slop;
    private final int edge;
    private final int flingSpeed;
    private View current;
    private ViewGroup neighbor;
    private LegacyActivity.Tab target;
    private VelocityTracker velocity;
    private ValueAnimator settle;
    private float downX;
    private float downY;
    private float offset;
    private int direction;
    private int leftInset;
    private int rightInset;
    private boolean keyboard;
    private boolean dragging;
    private Runnable afterGesture;

    TabPager(LegacyActivity app, Ui ui) {
        super(app);
        this.app = app;
        slop = ViewConfiguration.get(app).getScaledTouchSlop();
        edge = ui.dp(26);
        flingSpeed = ui.dp(650);
    }

    static void reserveHorizontal(View view) {
        view.setTag(R.id.own_horizontal_gesture, true);
    }

    void setTouchBounds(int left, int right, boolean keyboard) {
        leftInset = left;
        rightInset = right;
        this.keyboard = keyboard;
        if (keyboard && dragging) finish(false);
    }

    void setPage(View page) {
        if (settle != null) {
            settle.removeAllListeners();
            settle.cancel();
            settle = null;
        }
        endTracking();
        dragging = false;
        offset = 0;
        removeAllViews();
        current = page;
        neighbor = null;
        target = null;
        addView(page, new LayoutParams(-1, -1));
        runAfterGesture();
    }

    <T extends View> T activeView(int id) {
        return current == null ? null : current.findViewById(id);
    }

    void whenIdle(Runnable action) {
        if (dragging || settle != null) afterGesture = action;
        else action.run();
    }

    private void runAfterGesture() {
        Runnable action = afterGesture;
        afterGesture = null;
        if (action != null) post(action);
    }

    boolean isGesturing() {
        return dragging || settle != null;
    }

    void setScrollBottomPadding(int bottom) {
        if (current instanceof ViewGroup screen && screen.getChildAt(1) instanceof ScrollView scroll) {
            if (scroll.getPaddingBottom() != bottom) {
                scroll.setPadding(scroll.getPaddingLeft(), scroll.getPaddingTop(), scroll.getPaddingRight(), bottom);
            }
        }
    }

    int scrollY() {
        if (current instanceof ViewGroup screen && screen.getChildAt(1) instanceof ScrollView scroll) {
            if (scroll instanceof LegacyActivity.RestoringScrollView restoring) return restoring.scrollPosition();
            return scroll.getScrollY();
        }
        return 0;
    }

    void restoreScroll(int y) {
        if (current instanceof ViewGroup screen && screen.getChildAt(1) instanceof ScrollView scroll) {
            if (scroll instanceof LegacyActivity.RestoringScrollView restoring) {
                restoring.restoreScrollY(y);
            } else {
                scroll.post(() -> scroll.scrollTo(0, Math.max(0, y)));
            }
        }
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (settle != null) return true;
        if (action == MotionEvent.ACTION_DOWN) {
            endTracking();
            downX = event.getX();
            downY = event.getY();
            if (current != null && app.canSwipeTabs() && !keyboard
                    && downX > Math.max(leftInset, edge) && downX < getWidth() - Math.max(rightInset, edge)
                    && !ownsHorizontal(current, downX, downY)) {
                velocity = VelocityTracker.obtain();
            }
        }
        if (velocity != null) velocity.addMovement(event);
        boolean handled = super.dispatchTouchEvent(event);
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL
                || action == MotionEvent.ACTION_POINTER_DOWN) endTracking();
        return handled;
    }

    @Override public boolean onInterceptTouchEvent(MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_MOVE && velocity != null) {
            return startDrag(event);
        }
        return dragging;
    }

    @SuppressLint("ClickableViewAccessibility") // The bottom navigation provides accessible tab actions.
    @Override public boolean onTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                return velocity != null;
            case MotionEvent.ACTION_MOVE:
                if (dragging) move(event.getX() - downX);
                else if (velocity != null) startDrag(event);
                return true;
            case MotionEvent.ACTION_UP:
                if (dragging) {
                    float delta = event.getX() - downX;
                    move(delta);
                    velocity.computeCurrentVelocity(1000);
                    float speed = velocity.getXVelocity();
                    boolean fling = Math.abs(speed) >= flingSpeed && speed * delta > 0
                            && Math.abs(speed) > Math.abs(velocity.getYVelocity())
                            && Math.abs(delta) > slop * 1.5f;
                    finish(target != null && (Math.abs(delta) >= getWidth() * .28f || fling));
                }
                return true;
            case MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN:
                if (dragging) finish(false);
                return true;
            default:
                return dragging;
        }
    }

    private boolean startDrag(MotionEvent event) {
        float dx = event.getX() - downX;
        float dy = event.getY() - downY;
        if (Math.abs(dy) > slop && Math.abs(dy) >= Math.abs(dx)) {
            endTracking();
            return false;
        }
        if (Math.abs(dx) <= slop || Math.abs(dx) < 1.35f * Math.abs(dy)) return false;
        dragging = true;
        move(dx);
        return true;
    }

    private void move(float delta) {
        int nextDirection = delta < 0 ? 1 : -1;
        if (direction != nextDirection || (offset == 0 && neighbor == null)) {
            direction = nextDirection;
            if (neighbor != null) removeView(neighbor);
            neighbor = null;
            LegacyActivity.Tab[] tabs = LegacyActivity.Tab.values();
            int index = app.tab.ordinal() + direction;
            target = index >= 0 && index < tabs.length ? tabs[index] : null;
            if (target != null) {
                neighbor = app.previewTab(target);
                neighbor.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
                neighbor.setDescendantFocusability(FOCUS_BLOCK_DESCENDANTS);
                addView(neighbor, 0, new LayoutParams(-1, -1));
                // It must be placed during this frame, before the next traversal draws the drag.
                neighbor.measure(MeasureSpec.makeMeasureSpec(getWidth(), MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(getHeight(), MeasureSpec.EXACTLY));
                neighbor.layout(0, 0, getWidth(), getHeight());
            }
        }
        float width = getWidth();
        translate(Math.max(-width, Math.min(width, target == null ? delta * .25f : delta)));
    }

    private void translate(float value) {
        offset = value;
        current.setTranslationX(value);
        if (neighbor != null) neighbor.setTranslationX(value + direction * getWidth());
    }

    private void finish(boolean commit) {
        dragging = false;
        LegacyActivity.Tab next = commit ? target : null;
        settle = ValueAnimator.ofFloat(offset, commit ? -direction * getWidth() : 0);
        settle.setDuration(180);
        settle.setInterpolator(new DecelerateInterpolator());
        settle.addUpdateListener(animation -> translate((float) animation.getAnimatedValue()));
        settle.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator animation) {
                settle = null;
                if (next != null) app.switchTab(next);
                else {
                    if (neighbor != null) removeView(neighbor);
                    neighbor = null;
                    target = null;
                    runAfterGesture();
                }
            }
        });
        settle.start();
    }

    private void endTracking() {
        if (velocity != null) velocity.recycle();
        velocity = null;
    }

    private static boolean ownsHorizontal(View view, float x, float y) {
        if (view.getVisibility() != View.VISIBLE || x < 0 || x >= view.getWidth()
                || y < 0 || y >= view.getHeight()) return false;
        if (view instanceof EditText || view instanceof HorizontalScrollView
                || Boolean.TRUE.equals(view.getTag(R.id.own_horizontal_gesture))) return true;
        if (view instanceof ViewGroup group) {
            for (int i = group.getChildCount() - 1; i >= 0; i--) {
                View child = group.getChildAt(i);
                if (ownsHorizontal(child, x + group.getScrollX() - child.getX(),
                        y + group.getScrollY() - child.getY())) return true;
            }
        }
        return false;
    }
}
