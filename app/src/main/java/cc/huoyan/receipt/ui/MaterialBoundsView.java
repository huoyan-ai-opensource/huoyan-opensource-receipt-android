package cc.huoyan.receipt.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.view.View;

import java.util.List;

import cc.huoyan.receipt.R;

/**
 * 物料检测框按原始帧坐标映射到真实画面，留黑区域不参与缩放。
 */
public final class MaterialBoundsView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelBackground = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint labelText = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint.FontMetrics labelFont = new Paint.FontMetrics();
    private final RectF previewArea = new RectF();
    private final RectF imageArea = new RectF();
    private final RectF contentArea = new RectF();
    private final RectF box = new RectF();
    private final float labelInset;
    private final float labelGap;
    private final float labelCornerRadius;
    private float[] boxes = new float[0];
    private int boxCount;
    private View preview;
    private boolean hasContent;
    private String label;

    public MaterialBoundsView(Context context, AttributeSet attrs) {
        super(context, attrs);
        paint.setColor(0xFF32D583);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(1f, getResources().getDimension(R.dimen.dp_1)));
        labelBackground.setColor(0xE61B2638);
        labelText.setColor(0xFFFFFFFF);
        labelText.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        labelText.setTextSize(getResources().getDimension(R.dimen.sp_9));
        labelText.getFontMetrics(labelFont);
        labelInset = getResources().getDimension(R.dimen.dp_4);
        labelGap = getResources().getDimension(R.dimen.dp_2);
        labelCornerRadius = getResources().getDimension(R.dimen.receipt_corner_control);
        setClickable(false);
        setFocusable(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    /**
     * 与学习取景一致，原始帧在预览控件内等比居中显示。
     */
    public static RectF contentRect(View preview, int frameWidth, int frameHeight) {
        float viewWidth = preview.getWidth(), viewHeight = preview.getHeight();
        if (viewWidth <= 0f || viewHeight <= 0f || frameWidth <= 0 || frameHeight <= 0)
            return new RectF(0f, 0f, viewWidth, viewHeight);
        float scale = Math.min(viewWidth / frameWidth, viewHeight / frameHeight);
        float width = frameWidth * scale, height = frameHeight * scale;
        return new RectF((viewWidth - width) / 2f, (viewHeight - height) / 2f,
                (viewWidth + width) / 2f, (viewHeight + height) / 2f);
    }

    /**
     * content 是原始帧完整画面在预览控件内的矩形；为空时使用控件自身边界。
     */
    public void show(List<float[]> bounds, View preview, RectF content) {
        show(bounds, preview, content, null);
    }

    /**
     * 同轮识别只有一个类别时，每个检测框都展示相同物料名称。
     */
    public void show(List<float[]> bounds, View preview, RectF content, String label) {
        this.preview = preview;
        this.label = label;
        hasContent = content != null;
        if (hasContent) contentArea.set(content);
        boxCount = 0;
        if (bounds != null) {
            int capacity = bounds.size() * 4;
            if (boxes.length < capacity) boxes = new float[capacity];
            for (float[] values : bounds) {
                if (values == null || values.length < 4
                        || !Float.isFinite(values[0]) || !Float.isFinite(values[1])
                        || !Float.isFinite(values[2]) || !Float.isFinite(values[3])
                        || values[2] <= 0f || values[3] <= 0f) continue;
                System.arraycopy(values, 0, boxes, boxCount * 4, 4);
                boxCount++;
            }
        }
        invalidate();
    }

    public void clear() {
        boxCount = 0;
        preview = null;
        hasContent = false;
        label = null;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (boxCount == 0 || preview == null) return;
        // 取景和覆盖层为同一 FrameLayout 的兄弟节点，保留居中预览的实际偏移。
        float left = preview.getLeft() - getLeft();
        float top = preview.getTop() - getTop();
        previewArea.set(left, top, left + preview.getWidth(), top + preview.getHeight());
        if (hasContent) {
            imageArea.set(contentArea);
            imageArea.offset(left, top);
        } else imageArea.set(previewArea);
        if (imageArea.isEmpty() || !previewArea.intersect(imageArea)
                || !previewArea.intersect(0, 0, getWidth(), getHeight())) return;
        float width = imageArea.width(), height = imageArea.height();
        int saved = canvas.save();
        canvas.clipRect(previewArea);
        for (int index = 0; index < boxCount; index++) {
            int offset = index * 4;
            box.set(imageArea.left + boxes[offset] * width,
                    imageArea.top + boxes[offset + 1] * height,
                    imageArea.left + (boxes[offset] + boxes[offset + 2]) * width,
                    imageArea.top + (boxes[offset + 1] + boxes[offset + 3]) * height);
            if (!RectF.intersects(box, previewArea)) continue;
            canvas.drawRect(box, paint);
            if (!TextUtils.isEmpty(label)) drawLabel(canvas);
        }
        canvas.restoreToCount(saved);
    }

    private void drawLabel(Canvas canvas) {
        float textWidthLimit = previewArea.width() - labelInset * 2;
        float height = labelFont.bottom - labelFont.top + labelGap * 2;
        if (textWidthLimit <= 0 || height > previewArea.height()) return;
        String text = TextUtils.ellipsize(label, labelText, textWidthLimit, TextUtils.TruncateAt.END).toString();
        if (text.isEmpty()) return;
        float width = labelText.measureText(text) + labelInset * 2;
        float left = Math.max(previewArea.left, Math.min(box.centerX() - width / 2, previewArea.right - width));
        float top = box.top - height - labelGap;
        if (top < previewArea.top) top = Math.max(previewArea.top, box.top);
        top = Math.min(top, previewArea.bottom - height);
        canvas.drawRoundRect(left, top, left + width, top + height, labelCornerRadius, labelCornerRadius,
                labelBackground);
        canvas.drawText(text, left + labelInset, top + labelGap - labelFont.top, labelText);
    }
}
