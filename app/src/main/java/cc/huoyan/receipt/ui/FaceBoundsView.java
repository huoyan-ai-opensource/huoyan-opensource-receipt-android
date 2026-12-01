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

import cc.huoyan.receipt.R;

/**
 * 根据实际预览视图边界映射 SDK 框，包含等比预览的留黑区域。
 */
public final class FaceBoundsView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelBackground = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint labelText = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint.FontMetrics labelFont = new Paint.FontMetrics();
    private final RectF previewArea = new RectF();
    private final RectF imageArea = new RectF();
    private final RectF box = new RectF();
    private final float labelInset;
    private final float labelGap;
    private final float labelCornerRadius;
    private float[] bounds;
    private View preview;
    private RectF content;
    private String name;

    public FaceBoundsView(Context context, AttributeSet attrs) {
        super(context, attrs);
        paint.setColor(0xFF32D583);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(3 * getResources().getDisplayMetrics().density);
        labelBackground.setColor(0xE61B2638);
        labelText.setColor(0xFFFFFFFF);
        labelText.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        labelText.setTextSize(getResources().getDimension(R.dimen.sp_9));
        labelText.getFontMetrics(labelFont);
        labelInset = getResources().getDimension(R.dimen.dp_4);
        labelGap = getResources().getDimension(R.dimen.dp_2);
        labelCornerRadius = getResources().getDimension(R.dimen.receipt_corner_control);
    }

    public void show(float[] bounds, View preview) {
        show(bounds, preview, null, null);
    }

    public void show(float[] bounds, View preview, String name) {
        show(bounds, preview, null, name);
    }

    /**
     * 人脸框坐标以实际画面为基准，content 是该画面在预览控件内的矩形。
     */
    public void show(float[] bounds, View preview, RectF content, String name) {
        this.bounds = bounds;
        this.preview = preview;
        this.content = content == null ? null : new RectF(content);
        this.name = name;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (bounds == null || preview == null) return;
        float left = preview.getLeft() - getLeft();
        float top = preview.getTop() - getTop();
        previewArea.set(left, top, left + preview.getWidth(), top + preview.getHeight());
        if (content == null) {
            imageArea.set(previewArea);
        } else {
            imageArea.set(content);
            imageArea.offset(left, top);
        }
        if (!previewArea.intersect(imageArea) || !previewArea.intersect(0, 0, getWidth(), getHeight()))
            return;
        float width = imageArea.width(), height = imageArea.height();
        box.set(imageArea.left + bounds[0] * width, imageArea.top + bounds[1] * height,
                imageArea.left + (bounds[0] + bounds[2]) * width,
                imageArea.top + (bounds[1] + bounds[3]) * height);
        if (!RectF.intersects(box, previewArea)) return;
        int saved = canvas.save();
        canvas.clipRect(previewArea);
        canvas.drawRect(box, paint);
        if (!TextUtils.isEmpty(name)) drawName(canvas);
        canvas.restoreToCount(saved);
    }

    private void drawName(Canvas canvas) {
        float textWidthLimit = previewArea.width() - labelInset * 2;
        float height = labelFont.bottom - labelFont.top + labelGap * 2;
        if (textWidthLimit <= 0 || height > previewArea.height()) return;
        String label = TextUtils.ellipsize(name, labelText, textWidthLimit, TextUtils.TruncateAt.END).toString();
        if (label.isEmpty()) return;
        float width = labelText.measureText(label) + labelInset * 2;
        float left = Math.max(previewArea.left, Math.min(box.centerX() - width / 2, previewArea.right - width));
        float top = box.top - height - labelGap;
        if (top < previewArea.top) top = Math.max(previewArea.top, box.top);
        top = Math.min(top, previewArea.bottom - height);
        canvas.drawRoundRect(left, top, left + width, top + height, labelCornerRadius, labelCornerRadius,
                labelBackground);
        canvas.drawText(label, left + labelInset, top + labelGap - labelFont.top, labelText);
    }
}
