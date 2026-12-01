package cc.huoyan.receipt.ui;

import android.content.Context;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewParent;
import android.widget.FrameLayout;

import androidx.core.view.ViewCompat;

import java.util.function.Consumer;

import cc.huoyan.receipt.R;

/**
 * 收菜明细向侧边拖动后露出按钮，只有点击按钮才进入删除确认。
 */
public final class ReceiptLineSwipeLayout extends FrameLayout {
    private final int touchSlop;
    private View content;
    private View delete;
    private boolean swipeEnabled;
    private boolean revealed;
    private boolean dragging;
    private boolean gestureRejected;
    private float downX;
    private float downY;
    private int accessibilityAction = View.NO_ID;
    private Consumer<ReceiptLineSwipeLayout> revealListener;

    public ReceiptLineSwipeLayout(Context context, AttributeSet attrs) {
        super(context, attrs);
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
    }

    @Override
    protected void onFinishInflate() {
        super.onFinishInflate();
        content = findViewById(R.id.lineContent);
        delete = findViewById(R.id.lineDelete);
    }

    public void setSwipeEnabled(boolean enabled) {
        if (swipeEnabled == enabled) return;
        swipeEnabled = enabled;
        if (enabled) updateAccessibilityAction();
        else closeSwipe();
    }

    public void setOnRevealListener(Consumer<ReceiptLineSwipeLayout> listener) {
        revealListener = listener;
    }

    public boolean isRevealed() {
        return revealed;
    }

    public void closeSwipe() {
        if (dragging) holdParentInterception(false);
        dragging = false;
        gestureRejected = true;
        settle(false);
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        if (!dragging) content.setTranslationX(revealed ? direction() * revealWidth() : 0f);
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent event) {
        if (!swipeEnabled) return false;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = event.getX();
                downY = event.getY();
                gestureRejected = false;
                dragging = false;
                break;
            case MotionEvent.ACTION_MOVE:
                if (gestureRejected) break;
                float horizontal = Math.abs(event.getX() - downX);
                float vertical = Math.abs(event.getY() - downY);
                if (vertical > touchSlop && vertical >= horizontal) {
                    gestureRejected = true;
                } else if (horizontal > touchSlop && horizontal > vertical) {
                    dragging = true;
                    holdParentInterception(true);
                    delete.setVisibility(View.VISIBLE);
                    delete.setEnabled(false);
                    moveContent(event.getX());
                    return true;
                }
                break;
            case MotionEvent.ACTION_POINTER_DOWN:
                gestureRejected = true;
                break;
            default:
                break;
        }
        return false;
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (!dragging) return super.onTouchEvent(event);
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_MOVE:
                moveContent(event.getX());
                break;
            case MotionEvent.ACTION_UP:
                moveContent(event.getX());
                finishDrag(Math.abs(content.getTranslationX()) >= revealWidth() / 2f);
                break;
            case MotionEvent.ACTION_CANCEL:
            case MotionEvent.ACTION_POINTER_DOWN:
                finishDrag(revealed);
                break;
            default:
                break;
        }
        return true;
    }

    private void moveContent(float pointerX) {
        int width = revealWidth();
        float distance = (revealed ? width : 0f) + (pointerX - downX) * direction();
        content.setTranslationX(direction() * Math.max(0f, Math.min(distance, width)));
    }

    private void finishDrag(boolean reveal) {
        dragging = false;
        holdParentInterception(false);
        settle(reveal);
    }

    private void holdParentInterception(boolean hold) {
        ViewParent parent = getParent();
        if (parent != null) parent.requestDisallowInterceptTouchEvent(hold);
    }

    private void settle(boolean reveal) {
        boolean newlyRevealed = reveal && !revealed;
        revealed = reveal;
        content.setTranslationX(reveal ? direction() * revealWidth() : 0f);
        delete.setVisibility(reveal ? View.VISIBLE : View.INVISIBLE);
        delete.setEnabled(reveal);
        delete.setImportantForAccessibility(reveal ? IMPORTANT_FOR_ACCESSIBILITY_AUTO : IMPORTANT_FOR_ACCESSIBILITY_NO);
        updateAccessibilityAction();
        if (newlyRevealed && revealListener != null) revealListener.accept(this);
    }

    private int revealWidth() {
        return direction() < 0 ? getWidth() - delete.getLeft() : delete.getRight();
    }

    private int direction() {
        return getLayoutDirection() == LAYOUT_DIRECTION_RTL ? 1 : -1;
    }

    private void updateAccessibilityAction() {
        if (accessibilityAction != View.NO_ID) {
            ViewCompat.removeAccessibilityAction(content, accessibilityAction);
            accessibilityAction = View.NO_ID;
        }
        if (swipeEnabled) {
            int label = revealed ? R.string.receiving_line_delete_hide : R.string.receiving_line_delete_show;
            accessibilityAction = ViewCompat.addAccessibilityAction(content, getContext().getText(label),
                    (view, arguments) -> {
                        if (!swipeEnabled) return false;
                        settle(!revealed);
                        return true;
                    });
        }
    }
}
