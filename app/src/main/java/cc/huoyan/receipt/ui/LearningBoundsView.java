package cc.huoyan.receipt.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.View;

import java.util.Collections;
import java.util.List;

import cc.huoyan.receipt.R;

/**
 * 只绘制当前相机会话的真实 SDK 框，坐标跟随实际预览边界。
 */
public final class LearningBoundsView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private List<float[]> boxes = Collections.emptyList();
    private View preview;
    /** 画面在控件内的实际矩形；null 表示贴合控件。 */
    private android.graphics.RectF content;

    public LearningBoundsView(Context context, AttributeSet attrs) {
        super(context, attrs);
        paint.setColor(0xFFFFFFFF);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(getResources().getDimension(R.dimen.dp_1));
    }

    void show(List<float[]> boxes, View preview) {
        show(boxes, preview, null);
    }

    /**
     * @param content 画面在控件内的像素矩形，null 表示无黑边
     */
    void show(List<float[]> boxes, View preview, android.graphics.RectF content) {
        this.content = content;
        this.boxes = boxes;
        this.preview = preview;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (preview == null) return;
        float left = preview.getLeft(), top = preview.getTop();
        float width = preview.getWidth(), height = preview.getHeight();
        if (content != null) {
            left += content.left;
            top += content.top;
            width = content.width();
            height = content.height();
        }
        for (float[] box : boxes)
            canvas.drawRect(left + box[0] * width, top + box[1] * height,
                    left + (box[0] + box[2]) * width, top + (box[1] + box[3]) * height, paint);
    }
}
