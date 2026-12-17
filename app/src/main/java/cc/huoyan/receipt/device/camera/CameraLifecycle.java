package cc.huoyan.receipt.device.camera;

import android.app.Activity;
import android.app.Application;
import android.os.Bundle;

/**
 * 应用前台共享设备，后台释放连接，预热不创建隐藏窗口或缓存照片。
 */
public final class CameraLifecycle implements Application.ActivityLifecycleCallbacks {
    private final CameraController camera = CameraController.getInstance();
    private int started;

    @Override
    public void onActivityStarted(Activity activity) {
        if (++started == 1) camera.setForeground(true);
    }

    @Override
    public void onActivityResumed(Activity activity) {
        camera.scheduleWarm();
    }

    @Override
    public void onActivityPaused(Activity activity) {
        camera.cancelWarm();
    }

    @Override
    public void onActivityStopped(Activity activity) {
        if (--started == 0) camera.setForeground(false);
    }

    @Override
    public void onActivityCreated(Activity activity, Bundle state) {
    }

    @Override
    public void onActivitySaveInstanceState(Activity activity, Bundle state) {
    }

    @Override
    public void onActivityDestroyed(Activity activity) {
    }
}
