package cc.huoyan.receipt.common.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.widget.ProgressBar;

import cc.huoyan.receipt.R;

/**
 * 与识物开源 App 相同的进度条绘制，供通用等待弹窗恢复视图时使用。
 */
public class TextProgressBar extends ProgressBar {
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    public TextProgressBar(Context context) {
        this(context, null);
    }

    public TextProgressBar(Context context, AttributeSet attrs) {
        this(context, attrs, android.R.attr.progressBarStyle);
    }

    public TextProgressBar(Context context, AttributeSet attrs, int style) {
        super(context, attrs, style);
        textPaint.setColor(Color.WHITE);
        textPaint.setTextSize(getResources().getDimension(R.dimen.sp_9));
        textPaint.setTextAlign(Paint.Align.CENTER);
    }

    @Override
    protected synchronized void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (isIndeterminate() || getMax() <= 0) return;
        float ratio = (float) getProgress() / getMax();
        String label = (int) (ratio * 100) + "%";
        float inset = textPaint.measureText(label) / 2 + getResources().getDimension(R.dimen.dp_2);
        float x = Math.max(inset, Math.min(ratio * getWidth(), getWidth() - inset));
        Paint.FontMetrics metrics = textPaint.getFontMetrics();
        canvas.drawText(label, x, (getHeight() - metrics.ascent - metrics.descent) / 2, textPaint);
    }
}
