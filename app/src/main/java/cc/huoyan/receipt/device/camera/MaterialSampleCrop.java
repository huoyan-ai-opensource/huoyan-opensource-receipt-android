package cc.huoyan.receipt.device.camera;

import android.graphics.Bitmap;

import java.io.ByteArrayOutputStream;

/**
 * 学习管理与收菜纠正共用的同帧物料小图裁切。
 */
public final class MaterialSampleCrop {
    private MaterialSampleCrop() {
    }

    /**
     * 按归一化 x、y、w、h 裁切并编码 JPEG；调用者仍拥有原图，本方法只回收临时裁图。
     */
    public static byte[] jpeg(Bitmap source, float[] normalizedBox) {
        if (source == null || source.isRecycled())
            throw new IllegalStateException("学习图片无效，请重新拍摄");
        if (normalizedBox == null || normalizedBox.length != 4)
            throw new IllegalStateException("物料检测框无效，请重新拍摄");
        for (float value : normalizedBox)
            if (!Float.isFinite(value))
                throw new IllegalStateException("物料检测框无效，请重新拍摄");
        if (normalizedBox[2] <= 0 || normalizedBox[3] <= 0)
            throw new IllegalStateException("物料检测框无效，请重新拍摄");

        int width = source.getWidth(), height = source.getHeight();
        int left = Math.max(0, (int) Math.floor(normalizedBox[0] * width));
        int top = Math.max(0, (int) Math.floor(normalizedBox[1] * height));
        int right = Math.min(width, (int) Math.ceil((normalizedBox[0] + normalizedBox[2]) * width));
        int bottom = Math.min(height, (int) Math.ceil((normalizedBox[1] + normalizedBox[3]) * height));
        if (right <= left || bottom <= top)
            throw new IllegalStateException("物料检测框无效，请重新拍摄");

        Bitmap sample = Bitmap.createBitmap(source, left, top, right - left, bottom - top);
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            if (!sample.compress(Bitmap.CompressFormat.JPEG, 95, bytes))
                throw new IllegalStateException("学习小图编码失败，请重新拍摄");
            return bytes.toByteArray();
        } finally {
            // 全图检测框可能直接返回原图，不能提前释放调用者后续仍要使用的像素。
            if (sample != source) sample.recycle();
        }
    }
}
