package cc.huoyan.receipt.ui;

import android.content.Context;
import android.util.AttributeSet;
import android.widget.FrameLayout;

/**
 * 与识物学习页共用 16:9 取景比例，按可用空间等比居中。
 */
public final class LearningPreviewFrame extends FrameLayout {
    public LearningPreviewFrame(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int width = Math.min(MeasureSpec.getSize(widthSpec), MeasureSpec.getSize(heightSpec) * 16 / 9);
        int height = width * 9 / 16;
        setMeasuredDimension(width, height);
        for (int i = 0; i < getChildCount(); i++)
            getChildAt(i).measure(
                    MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY));
    }
}
