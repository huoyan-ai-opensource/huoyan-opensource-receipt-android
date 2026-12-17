package cc.huoyan.receipt.common.ui;

import android.content.Context;
import android.graphics.Rect;
import android.util.AttributeSet;
import android.view.View;
import android.widget.EditText;
import android.widget.ScrollView;

/**
 * 键盘缩小表单区域时，保持整个输入框位于可见区，而非只露出光标。
 */
public final class FormScrollView extends ScrollView {
    private EditText cursorField;

    public FormScrollView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    /**
     * 多行输入框高于键盘上方的可见区域时，优先保留当前输入行。
     */
    public void followCursorWhenClipped(EditText field) {
        cursorField = field;
    }

    @Override
    protected int computeScrollDeltaToGetChildRectOnScreen(Rect rect) {
        if (getChildCount() == 0) return 0;
        int top = getScrollY() + getPaddingTop();
        int bottom = getScrollY() + getHeight() - getPaddingBottom();
        if (rect.height() > bottom - top) return rect.top - top;
        if (rect.bottom > bottom) return rect.bottom - bottom;
        if (rect.top < top) return rect.top - top;
        return 0;
    }

    @Override
    public boolean requestChildRectangleOnScreen(View child, Rect rectangle, boolean immediate) {
        Rect requested = new Rect(rectangle);
        requested.offset(child.getLeft() - child.getScrollX(), child.getTop() - child.getScrollY());
        View focus = findFocus();
        if (focus instanceof EditText) {
            Rect field = fieldBounds(focus);
            // EditText 后续请求的光标区域不能把输入框的边缘重新滚到固定底栏后面。
            if (Rect.intersects(requested, field)) {
                if (followCursor(focus)) requested.set(field);
                else requested.union(field);
            }
        }
        int delta = computeScrollDeltaToGetChildRectOnScreen(requested);
        if (immediate) scrollBy(0, delta);
        else smoothScrollBy(0, delta);
        return delta != 0;
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        View focus = findFocus();
        if (focus instanceof EditText)
            scrollBy(0, computeScrollDeltaToGetChildRectOnScreen(fieldBounds(focus)));
    }

    private boolean followCursor(View field) {
        return field == cursorField && field.getHeight() > getHeight() - getPaddingTop() - getPaddingBottom();
    }

    private Rect fieldBounds(View field) {
        Rect rect = new Rect();
        if (followCursor(field)) field.getFocusedRect(rect);
        else field.getDrawingRect(rect);
        offsetDescendantRectToMyCoords(field, rect);
        return rect;
    }
}
