package cc.huoyan.receipt.device.camera;

import cc.huoyan.image.RgaImage;

/**
 * 已转正的紧凑 NV21 帧直接转换为 RGB888；不编码 JPEG、不旋转、不镜像或修改源数组。
 */
public final class Nv21Rgb {
    private static final int MAX_DIMENSION = 4096;
    private static final int MAX_SOURCE_DIMENSION = 16384;
    private static final long MAX_PIXELS = 8L * 1024 * 1024;
    private static final long MAX_SOURCE_PIXELS = 32L * 1024 * 1024;
    private static final int FRACTION = 256;

    private Nv21Rgb() {
    }

    /**
     * 正 maxSide 可进一步限制长边；无论其值如何，SDK 输入都限制为 4096 边长和 8 Mi 像素。
     * 超出 SDK 输入上限时按比例缩小，避免创建过大的 RGB 缓冲区或跨进程发送失败。
     * 返回独立的 RGB888 HWC 数据，由调用方持有，不能在 SDK 使用期间修改。
     */
    public static Frame convert(byte[] nv21, int width, int height, int maxSide) {
        if (maxSide < 0)
            throw new IllegalArgumentException("缩放长边不能为负数");
        if (width <= 0 || height <= 0 || (width & 1) != 0 || (height & 1) != 0)
            throw new IllegalArgumentException("NV21 画面必须为正偶数尺寸");
        if (width > MAX_SOURCE_DIMENSION || height > MAX_SOURCE_DIMENSION
                || (long) width * height > MAX_SOURCE_PIXELS)
            throw new IllegalArgumentException("NV21 画面边长超过相机输入上限");
        long count = (long) width * height;
        long required = count + count / 2;
        if (nv21 == null || required > Integer.MAX_VALUE || nv21.length < required)
            throw new IllegalArgumentException("NV21 画面数据不完整");

        int outputWidth = width;
        int outputHeight = height;
        int longest = Math.max(width, height);
        double scale = 1.0;
        if (maxSide > 0) scale = Math.min(scale, maxSide / (double) longest);
        if (longest > MAX_DIMENSION) scale = Math.min(scale, MAX_DIMENSION / (double) longest);
        if (count > MAX_PIXELS) scale = Math.min(scale, Math.sqrt(MAX_PIXELS / (double) count));
        if (scale < 1.0) {
            outputWidth = Math.max(1, (int) Math.round(width * scale));
            outputHeight = Math.max(1, (int) Math.round(height * scale));
            if ((long) outputWidth * outputHeight > MAX_PIXELS) {
                outputWidth = Math.max(1, (int) Math.floor(width * scale));
                outputHeight = Math.max(1, (int) Math.floor(height * scale));
            }
        }
        long outputPixels = (long) outputWidth * outputHeight;
        // 正常尺寸沿用 RGA；只有超限或硬件不可用时才走下方 CPU 转换。
        if (outputWidth == width && outputHeight == height) {
            byte[] accelerated = RgaImage.tryRgb(nv21, width, height);
            if (accelerated != null) return new Frame(accelerated, width, height);
        }
        byte[] rgb = new byte[(int) (outputPixels * 3)];
        if (outputWidth == width && outputHeight == height) {
            convertOriginal(nv21, width, height, (int) count, rgb);
        } else {
            convertScaled(nv21, width, height, (int) count, outputWidth, outputHeight, rgb);
        }
        return new Frame(rgb, outputWidth, outputHeight);
    }

    private static void convertOriginal(byte[] nv21, int width, int height, int lumaSize, byte[] rgb) {
        int destination = 0;
        for (int row = 0; row < height; row++) {
            int lumaRow = row * width;
            int chromaRow = lumaSize + (row >> 1) * width;
            for (int col = 0; col < width; col++) {
                int chroma = chromaRow + (col & ~1);
                write(rgb, destination, nv21[lumaRow + col] & 255,
                        nv21[chroma + 1] & 255, nv21[chroma] & 255);
                destination += 3;
            }
        }
    }

    private static void convertScaled(byte[] nv21, int width, int height, int lumaSize,
                                      int outputWidth, int outputHeight, byte[] rgb) {
        // 横向坐标及权重只算一次；逐行求纵坐标，避免创建整幅 RGB 或中间位图。
        Axis horizontal = new Axis(width, outputWidth);
        int destination = 0;
        for (int row = 0; row < outputHeight; row++) {
            double sourceY = coordinate(row, height, outputHeight);
            int top = (int) sourceY;
            int bottom = Math.min(top + 1, height - 1);
            int verticalWeight = weight(sourceY - top);
            int lumaTop = top * width;
            int lumaBottom = bottom * width;
            int chromaTop = lumaSize + (top >> 1) * width;
            int chromaBottom = lumaSize + (bottom >> 1) * width;
            for (int col = 0; col < outputWidth; col++) {
                int left = horizontal.before[col];
                int right = horizontal.after[col];
                int horizontalWeight = horizontal.weights[col];
                int y = interpolate(nv21, lumaTop + left, lumaTop + right,
                        lumaBottom + left, lumaBottom + right, horizontalWeight, verticalWeight);
                int vuTopLeft = chromaTop + (left & ~1);
                int vuTopRight = chromaTop + (right & ~1);
                int vuBottomLeft = chromaBottom + (left & ~1);
                int vuBottomRight = chromaBottom + (right & ~1);
                // VU 取四个亮度邻点各自所属的色度对，再用同一双线性权重插值。
                // 这保留 NV21 的 2×2 色度归属；边缘重复采样，不越界读取相邻行。
                int u = interpolate(nv21, vuTopLeft + 1, vuTopRight + 1,
                        vuBottomLeft + 1, vuBottomRight + 1, horizontalWeight, verticalWeight);
                int v = interpolate(nv21, vuTopLeft, vuTopRight,
                        vuBottomLeft, vuBottomRight, horizontalWeight, verticalWeight);
                write(rgb, destination, y, u, v);
                destination += 3;
            }
        }
    }

    private static double coordinate(int index, int sourceLength, int outputLength) {
        // 以像素中心对齐，和线性缩放一致；夹紧后可安全处理最外侧像素。
        return Math.max(0, Math.min(sourceLength - 1,
                (index + 0.5) * sourceLength / outputLength - 0.5));
    }

    private static int weight(double fraction) {
        return Math.max(0, Math.min(FRACTION, (int) Math.round(fraction * FRACTION)));
    }

    private static int interpolate(byte[] source, int topLeft, int topRight, int bottomLeft,
                                   int bottomRight, int horizontalWeight, int verticalWeight) {
        int inverseHorizontal = FRACTION - horizontalWeight;
        int upper = (source[topLeft] & 255) * inverseHorizontal
                + (source[topRight] & 255) * horizontalWeight;
        int lower = (source[bottomLeft] & 255) * inverseHorizontal
                + (source[bottomRight] & 255) * horizontalWeight;
        // 8 位小数权重的双线性总和不超过 255×256²，int 范围内完成并四舍五入。
        return (upper * (FRACTION - verticalWeight) + lower * verticalWeight + 32768) >> 16;
    }

    private static void write(byte[] rgb, int offset, int y, int u, int v) {
        // BT.601 limited range：Y 黑电平为 16，UV 中性值为 128。
        int luminance = 298 * Math.max(0, y - 16);
        int blueDifference = u - 128;
        int redDifference = v - 128;
        rgb[offset] = clamp((luminance + 409 * redDifference + 128) >> 8);
        rgb[offset + 1] = clamp((luminance - 100 * blueDifference - 208 * redDifference + 128) >> 8);
        rgb[offset + 2] = clamp((luminance + 516 * blueDifference + 128) >> 8);
    }

    private static byte clamp(int value) {
        return (byte) Math.max(0, Math.min(255, value));
    }

    public static final class Frame {
        public final byte[] pixels;
        public final int width;
        public final int height;

        private Frame(byte[] pixels, int width, int height) {
            this.pixels = pixels;
            this.width = width;
            this.height = height;
        }

        /**
         * 按单脸检测的归一化框从当前帧裁出紧凑 RGB888，四周各留 20% 供人脸对齐。
         */
        public Frame cropFace(float[] bounds) {
            if (bounds == null || bounds.length != 4)
                throw new IllegalArgumentException("SDK 人脸坐标无效");
            for (float value : bounds)
                if (!Float.isFinite(value) || value < 0 || value > 1)
                    throw new IllegalArgumentException("SDK 人脸坐标无效");
            double left = bounds[0], top = bounds[1];
            double right = Math.min(1, left + bounds[2]), bottom = Math.min(1, top + bounds[3]);
            if (right <= left || bottom <= top)
                throw new IllegalArgumentException("SDK 人脸坐标无效");

            double padX = (right - left) * .2, padY = (bottom - top) * .2;
            int x = Math.max(0, (int) Math.floor((left - padX) * width));
            int y = Math.max(0, (int) Math.floor((top - padY) * height));
            int endX = Math.min(width, (int) Math.ceil((right + padX) * width));
            int endY = Math.min(height, (int) Math.ceil((bottom + padY) * height));
            // 近距离拍摄时扩边可能覆盖整帧，改用原检测框，不能把完整相机画面当样本提交。
            if (x == 0 && y == 0 && endX == width && endY == height) {
                x = (int) Math.floor(left * width);
                y = (int) Math.floor(top * height);
                endX = (int) Math.ceil(right * width);
                endY = (int) Math.ceil(bottom * height);
            }
            int sampleWidth = endX - x, sampleHeight = endY - y;
            if (sampleWidth <= 0 || sampleHeight <= 0 || (sampleWidth == width && sampleHeight == height))
                throw new IllegalArgumentException("人脸图像无效，请重新拍摄");
            int rowBytes = sampleWidth * 3;
            byte[] sample = new byte[rowBytes * sampleHeight];
            for (int row = 0; row < sampleHeight; row++)
                System.arraycopy(pixels, ((y + row) * width + x) * 3, sample, row * rowBytes, rowBytes);
            return new Frame(sample, sampleWidth, sampleHeight);
        }
    }

    private static final class Axis {
        final int[] before;
        final int[] after;
        final int[] weights;

        Axis(int sourceLength, int outputLength) {
            before = new int[outputLength];
            after = new int[outputLength];
            weights = new int[outputLength];
            for (int index = 0; index < outputLength; index++) {
                double source = coordinate(index, sourceLength, outputLength);
                before[index] = (int) source;
                after[index] = Math.min(before[index] + 1, sourceLength - 1);
                weights[index] = weight(source - before[index]);
            }
        }
    }
}

