package cc.huoyan.receipt.device.camera;

import android.graphics.ImageFormat;
import android.graphics.Rect;
import android.graphics.YuvImage;
import android.os.SystemClock;

import java.io.ByteArrayOutputStream;

/**
 * 已转正并应用镜像的独立 NV21 帧，发布后禁止修改像素。
 */
public final class CameraFrame {
    /**
     * 独占的只读像素。
     */
    private final byte[] nv;
    /**
     * 规范化宽度。
     */
    private final int width;
    /**
     * 规范化高度。
     */
    private final int height;
    /**
     * 相机入口代次，切换后旧帧失效。
     */
    final long generation;
    private final long capturedAt;

    /**
     * 包装后端交付的独立缓冲。
     */
    CameraFrame(byte[] nv, int width, int height, long generation) {
        this.nv = nv;
        this.width = width;
        this.height = height;
        this.generation = generation;
        capturedAt = SystemClock.elapsedRealtime();
    }

    /**
     * 只读访问像素，写入前应复制。
     */
    public byte[] getNv() {
        return nv;
    }

    /**
     * 返回图像宽度。
     */
    public int getWidth() {
        return width;
    }

    /**
     * 返回图像高度。
     */
    public int getHeight() {
        return height;
    }

    /**
     * 帧发布时的单调时钟，与像素一起发布，避免把新帧时间误配给旧帧。
     */
    public long getCapturedAt() {
        return capturedAt;
    }

    /** 将 WS 裁剪区对齐到 NV21 色度采样边界，供编码和回执坐标统一使用。 */
    public Rect jpegArea(Rect area) {
        return new Rect(area.left & ~1, area.top & ~1,
                Math.min(width, (area.right + 1) & ~1),
                Math.min(height, (area.bottom + 1) & ~1));
    }

    /** 直接压缩相机 NV21；调用者应使用 jpegArea 得到实际编码区。 */
    public byte[] jpeg(Rect area) {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        if (!new YuvImage(nv, ImageFormat.NV21, width, height, null)
                .compressToJpeg(new Rect(area), 90, output))
            throw new IllegalStateException("相机帧 JPEG 编码失败");
        return output.toByteArray();
    }
}
