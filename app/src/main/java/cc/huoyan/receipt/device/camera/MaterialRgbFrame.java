package cc.huoyan.receipt.device.camera;

import android.graphics.Bitmap;
import android.graphics.Rect;

/**
 * 同帧物料 RGB888；推理期间只读，裁剪不编码 JPEG、不改变方向或分辨率。
 */
public final class MaterialRgbFrame {
    private static final int MAX_IMAGE_EDGE = 4096;
    private static final long MAX_IMAGE_PIXELS = 8L * 1024 * 1024;

    public final byte[] pixels;
    public final int width;
    public final int height;

    private MaterialRgbFrame(byte[] pixels, int width, int height) {
        this.pixels = pixels;
        this.width = width;
        this.height = height;
    }

    /**
     * 沿用相机的原尺寸 RGA/CPU 转换，源 NV21 不被改写。
     */
    public static MaterialRgbFrame fromCamera(CameraFrame frame) {
        Nv21Rgb.Frame rgb = Nv21Rgb.convert(frame.getNv(), frame.getWidth(), frame.getHeight(), 0);
        return new MaterialRgbFrame(rgb.pixels, rgb.width, rgb.height);
    }

    /** 从原凭证直接读取检测框内像素，避免先为整张大图分配 RGB888 副本。 */
    public static MaterialRgbFrame sampleFromBitmap(Bitmap source, float[] box) {
        if (source == null || source.isRecycled())
            throw new IllegalArgumentException("物料图片无效");
        Rect bounds = sampleBounds(box, source.getWidth(), source.getHeight());
        int width = bounds.width(), height = bounds.height();
        long pixels = (long) width * height;
        if (width <= 0 || height <= 0 || width > MAX_IMAGE_EDGE || height > MAX_IMAGE_EDGE
                || pixels > MAX_IMAGE_PIXELS)
            throw new IllegalArgumentException("物料 RGB888 图像超过 4096 边长或 8 Mi 像素限制");
        byte[] rgb = new byte[(int) (pixels * 3)];
        int[] row = new int[width];
        int offset = 0;
        for (int y = bounds.top; y < bounds.bottom; y++) {
            source.getPixels(row, 0, width, bounds.left, y, width, 1);
            for (int color : row) {
                rgb[offset++] = (byte) (color >> 16);
                rgb[offset++] = (byte) (color >> 8);
                rgb[offset++] = (byte) color;
            }
        }
        return new MaterialRgbFrame(rgb, width, height);
    }

    /**
     * 保留既有识别区域和接近整图时不裁剪的口径。
     */
    public Rect recognitionArea() {
        return recognitionArea(width, height);
    }

    /** 仅计算区域，不需要预先转换相机像素。 */
    public static Rect recognitionArea(int width, int height) {
        Rect area = RecognizeAreaCrop.areaFor(width, height);
        if (area.width() <= 0 || area.height() <= 0
                || area.width() >= width * 0.98f && area.height() >= height * 0.98f)
            return new Rect(0, 0, width, height);
        return new Rect(area);
    }

    /**
     * 裁剪像素矩形；整图复用只读数据，其余按行复制成独立紧凑 RGB888。
     */
    public MaterialRgbFrame crop(Rect area) {
        if (area == null || area.left < 0 || area.top < 0 || area.right > width || area.bottom > height
                || area.width() <= 0 || area.height() <= 0)
            throw new IllegalArgumentException("物料裁剪区域无效");
        if (area.left == 0 && area.top == 0 && area.right == width && area.bottom == height)
            return this;
        long pixelCount = (long) area.width() * area.height();
        if (area.width() > MAX_IMAGE_EDGE || area.height() > MAX_IMAGE_EDGE || pixelCount > MAX_IMAGE_PIXELS)
            throw new IllegalArgumentException("物料 RGB888 图像超过 4096 边长或 8 Mi 像素限制");
        int rowBytes = area.width() * 3;
        byte[] output = new byte[rowBytes * area.height()];
        for (int row = 0; row < area.height(); row++)
            System.arraycopy(this.pixels, ((area.top + row) * width + area.left) * 3,
                    output, row * rowBytes, rowBytes);
        return new MaterialRgbFrame(output, area.width(), area.height());
    }

    /**
     * 与学习小图一致，归一化框按左上 floor、右下 ceil 并夹紧到原图。
     */
    public MaterialRgbFrame sample(float[] box) {
        return crop(sampleBounds(box, width, height));
    }

    public static Rect sampleBounds(float[] box, int width, int height) {
        if (box == null || box.length != 4) throw new IllegalArgumentException("物料检测框无效");
        for (float value : box)
            if (!Float.isFinite(value)) throw new IllegalArgumentException("物料检测框无效");
        if (box[2] <= 0 || box[3] <= 0) throw new IllegalArgumentException("物料检测框无效");
        int left = Math.max(0, (int) Math.floor(box[0] * width));
        int top = Math.max(0, (int) Math.floor(box[1] * height));
        int right = Math.min(width, (int) Math.ceil((box[0] + box[2]) * width));
        int bottom = Math.min(height, (int) Math.ceil((box[1] + box[3]) * height));
        return new Rect(left, top, right, bottom);
    }
}
