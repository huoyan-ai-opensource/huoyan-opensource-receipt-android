package cc.huoyan.receipt.common.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.widget.Switch;

import cc.huoyan.receipt.R;

/**
 * 复用识物的开关外观，保留原生触摸、键盘及无障碍语义。
 */
public final class LandscapeSwitch extends Switch {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

    public LandscapeSwitch(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float width = getResources().getDimension(R.dimen.dp_26);
        float height = getResources().getDimension(R.dimen.dp_15);
        float radius = height / 2f;
        float left = (getWidth() - width) / 2f;
        float top = (getHeight() - height) / 2f;
        paint.setColor(Color.parseColor(isChecked() ? "#3F3EED" : "#CBD2DF"));
        paint.setAlpha(isEnabled() ? 255 : 128);
        canvas.drawRoundRect(left, top, left + width, top + height, radius, radius, paint);
        paint.setColor(Color.WHITE);
        float center = isChecked() ? width - radius : radius;
        canvas.drawCircle(left + center, top + radius,
                getResources().getDimension(R.dimen.dp_5_5), paint);
    }
}
