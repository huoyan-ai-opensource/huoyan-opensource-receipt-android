package cc.huoyan.receipt.ui;

import android.os.Handler;

import java.util.concurrent.atomic.AtomicBoolean;

import cc.huoyan.receipt.device.camera.CameraFrame;

/**
 * 相机新帧和上一轮回执都可唤醒取景。只排一个主线程通知，不把图片排入消息队列。
 */
final class PreviewFrameDispatch {
    private final Handler main;
    private final AtomicBoolean posted = new AtomicBoolean();
    private final Runnable dispatch;
    private volatile long resumedAt = -1;

    PreviewFrameDispatch(Handler main, Runnable process) {
        this.main = main;
        dispatch = () -> {
            posted.set(false);
            process.run();
        };
    }

    /**
     * 即使主线程正忙，恢复送帧时也能识别两次定时检查之间的断流。
     */
    void trackGap(CameraFrame previous, CameraFrame next) {
        if (previous != null && next.getCapturedAt() - previous.getCapturedAt() > 1000)
            resumedAt = next.getCapturedAt();
    }

    boolean interruptedSince(long capturedAt) {
        return capturedAt < resumedAt;
    }

    boolean pending() {
        return posted.get();
    }

    void request() {
        if (posted.compareAndSet(false, true) && !main.post(dispatch)) posted.set(false);
    }

    void cancel() {
        main.removeCallbacks(dispatch);
        posted.set(false);
    }
}
