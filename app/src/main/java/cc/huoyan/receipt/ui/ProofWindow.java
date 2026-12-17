package cc.huoyan.receipt.ui;

import android.view.View;
import android.view.Window;

/**
 * 取景与凭证预览共用等比窗口。实测标题和操作区占用的空间，避免改变图像比例。
 */
final class ProofWindow {
    private ProofWindow() {
    }

    static void fit(Window window, View frame, int sourceWidth, int sourceHeight,
                    int maxWidth, int maxHeight, int minWidth) {
        View decor = window.getDecorView();
        int width = maxWidth;
        int height = maxHeight;
        if (sourceWidth > 0 && sourceHeight > 0 && frame.getWidth() > 0 && frame.getHeight() > 0) {
            int horizontal = decor.getWidth() - frame.getWidth();
            int vertical = decor.getHeight() - frame.getHeight();
            if (maxWidth > horizontal && maxHeight > vertical) {
                float scale = Math.min((maxWidth - horizontal) / (float) sourceWidth,
                        (maxHeight - vertical) / (float) sourceHeight);
                width = Math.min(maxWidth, Math.max(minWidth, horizontal + Math.round(sourceWidth * scale)));
                height = vertical + Math.round(sourceHeight * scale);
            }
        }
        if (window.getAttributes().width != width || window.getAttributes().height != height)
            window.setLayout(width, height);
    }
}
