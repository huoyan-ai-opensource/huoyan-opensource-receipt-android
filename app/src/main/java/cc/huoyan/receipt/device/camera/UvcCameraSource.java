package cc.huoyan.receipt.device.camera;

import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbManager;

import java.util.ArrayList;
import java.util.List;

import cc.huoyan.receipt.ReceiptApplication;

/**
 * 现有 UVC 驱动适配，保留 USB 权限与设备兼容逻辑。
 */
final class UvcCameraSource implements CameraSource {
    /**
     * 每台物理设备独立持有 USB 会话和回调，不能复用另一台的监听器。
     */
    private final CameraUsbManager camera;
    private boolean started;

    UvcCameraSource(CameraController.Profile profile) {
        camera = new CameraUsbManager(profile);
    }

    /**
     * 枚举设备，屏蔽 UsbDevice 类型。
     */
    @Override
    public List<CameraDeviceInfo> devices() {
        List<CameraDeviceInfo> result = new ArrayList<>();
        for (UsbDevice device : videoDevices()) {
            result.add(new CameraDeviceInfo(CameraUsbManager.deviceId(device),
                    (device.getProductName() == null ? "USB Camera" : device.getProductName()) + " " + device.getDeviceId()));
        }
        return result;
    }

    static boolean hasVideoDevice() {
        return !videoDevices().isEmpty();
    }

    private static List<UsbDevice> videoDevices() {
        List<UsbDevice> result = new ArrayList<>();
        UsbManager usb = ReceiptApplication.getInstance().getSystemService(UsbManager.class);
        if (usb == null) return result;
        for (UsbDevice device : UsbDeviceEnumerator.getDeviceList(usb).values()) {
            boolean video = device.getDeviceClass() == UsbConstants.USB_CLASS_VIDEO;
            for (int i = 0; i < device.getInterfaceCount() && !video; i++)
                video = device.getInterface(i).getInterfaceClass() == UsbConstants.USB_CLASS_VIDEO;
            if (video) result.add(device);
        }
        result.sort(java.util.Comparator.comparing(UsbDevice::getDeviceName));
        return result;
    }

    /**
     * 转换 UVC 尺寸，不暴露驱动类型。
     */
    @Override
    public List<CameraSize> sizes() {
        List<CameraSize> result = new ArrayList<>();
        for (com.serenegiant.usb.Size size : camera.getCameraSize())
            result.add(new CameraSize(size.width, size.height));
        return result;
    }

    /**
     * 返回已选择的 USB 标识。
     */
    @Override
    public String id() {
        return camera.getCurrentCameraId();
    }

    /**
     * 挂接预览，在设备枚举后应用原有分辨率配置。
     */
    @Override
    public void start(AutoFitTextureView view, Callback callback) {
        camera.removeListener("camera_source");
        camera.setErrorListener(callback::error);
        if (view != null) {
            view.setTransform(new android.graphics.Matrix());
            camera.addListener("camera_source", new CameraUsbManager.CameraUsbManagerListener() {
                @Override
                public boolean wantsFrame() {
                    return callback.wantsFrame();
                }

                @Override
                public void onFrame(CameraUsbEntity frame) {
                    callback.frame(frame.getNv(), frame.getWidth(), frame.getHeight());
                }
            });
        }
        if (started) {
            camera.replacePreview(view);
            return;
        }
        started = true;
        camera.startCameraPreview(view);
    }

    /**
     * 关闭 USB 监控，防止切到原生后再次抢占设备。
     */
    @Override
    public void stop() {
        camera.removeListener("camera_source");
        camera.releaseCamera();
        started = false;
    }

    /**
     * 返回驱动打开状态。
     */
    @Override
    public boolean open() {
        return camera.isCameraOpen();
    }

    /**
     * 返回设备选择或重开状态。
     */
    @Override
    public boolean opening() {
        return camera.isCameraRestarting();
    }

    /**
     * 沿用 UVC 像素及预览同步镜像。
     */
    @Override
    public void mirror(boolean enabled) {
        camera.setMirrorEnabled(enabled);
    }
}
