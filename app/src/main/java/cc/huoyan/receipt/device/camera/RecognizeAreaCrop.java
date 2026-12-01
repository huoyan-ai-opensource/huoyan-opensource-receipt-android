package cc.huoyan.receipt.device.camera;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.PointF;
import android.graphics.Rect;

import java.io.ByteArrayOutputStream;
import java.util.List;

import cc.huoyan.receipt.data.SPManager;

/**
 * 识别区域裁剪：学习与识别都只使用框内画面，与识物 App 口径一致。
 */
public final class RecognizeAreaCrop {

    private RecognizeAreaCrop() {
    }

    /** 按识别区域裁剪位图；区域接近整幅时返回原图。 */
    public static Bitmap crop(Bitmap source) {
        if (source == null) return null;
        Rect rect = areaFor(source.getWidth(), source.getHeight());
        int width = rect.width();
        int height = rect.height();
        if (width <= 0 || height <= 0) return source;
        if (width >= source.getWidth() * 0.98f && height >= source.getHeight() * 0.98f) return source;
        Bitmap cropped = Bitmap.createBitmap(source, rect.left, rect.top, width, height);
        return cropped == null ? source : cropped;
    }

    /** 按识别区域裁剪 JPEG，输出仍为 JPEG（学习与检测接口都用字节流传图）。 */
    public static byte[] cropJpeg(byte[] jpeg) {
        if (jpeg == null || jpeg.length == 0) return jpeg;
        Bitmap source = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length);
        if (source == null) return jpeg;
        Bitmap area = crop(source);
        try {
            if (area == source) return jpeg;
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            area.compress(Bitmap.CompressFormat.JPEG, 95, out);
            return out.toByteArray();
        } finally {
            if (area != source) area.recycle();
            source.recycle();
        }
    }

    /** 当前识别区域外接矩形（像素坐标）。 */
    public static Rect areaFor(int width, int height) {
        return rect(SPManager.getInstance().getRecognizeArea(width, height));
    }

    /** 四点转外接矩形，并夹紧到画面内。 */
    private static Rect rect(RecognizeAreaEntity area) {
        List<PointF> points = area == null ? null : area.getPoints();
        if (points == null || points.size() != 4) return new Rect(0, 0, 0, 0);
        float minX = Float.MAX_VALUE, minY = Float.MAX_VALUE, maxX = -Float.MAX_VALUE, maxY = -Float.MAX_VALUE;
        for (PointF point : points) {
            minX = Math.min(minX, point.x);
            minY = Math.min(minY, point.y);
            maxX = Math.max(maxX, point.x);
            maxY = Math.max(maxY, point.y);
        }
        int left = Math.max(0, Math.round(minX));
        int top = Math.max(0, Math.round(minY));
        int right = Math.min(area.getWidth(), Math.round(maxX));
        int bottom = Math.min(area.getHeight(), Math.round(maxY));
        if (right <= left || bottom <= top) return new Rect(0, 0, 0, 0);
        return new Rect(left, top, right, bottom);
    }
}
