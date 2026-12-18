package cc.huoyan.receipt.device.camera;

import android.graphics.SurfaceTexture;
import android.hardware.usb.UsbDevice;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.text.TextUtils;
import android.util.Log;
import android.view.TextureView;

import com.herohan.uvcapp.CameraHelper;
import com.herohan.uvcapp.ICameraHelper;

import cc.huoyan.receipt.R;
import cc.huoyan.receipt.ui.ReceiptText;
import cc.huoyan.receipt.data.SPManager;

import com.serenegiant.usb.Size;
import com.serenegiant.usb.UVCCamera;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;


public class CameraUsbManager {

    public interface CameraUsbManagerListener {
        default boolean wantsFrame() {
            return true;
        }

        void onFrame(CameraUsbEntity entity);
    }

    private final Map<String, CameraUsbManagerListener> listenerMap = new java.util.concurrent.ConcurrentHashMap<>();
    private final CameraController.Profile profile;
    private boolean streaming;
    private volatile int outputGeneration;
    private Size displaySize;
    private static final String TAG = CameraUsbManager.class.getSimpleName();
    public volatile static CameraUsbManager INSTANCE;

    private ICameraHelper mCameraHelper;

    private AutoFitTextureView mCameraViewMain;

    private TextureView mCameraView;

    private final Map<String, UsbDevice> usbDeviceHashMap = new LinkedHashMap<>();
    private String currentCameraId;

    public Size cameraSize;

    private final List<Size> cameraSizeList = new ArrayList<>();

    public int rotation;
    private boolean previewPaused = false;
    private volatile boolean mirrorEnabled = SPManager.getInstance().getBoolean("cameraMirror");
    // 相机重开在途标志（2026-08-27 用户反馈① 振荡根因）：startCameraPreview 发起
    // 重开到 onCameraOpen 完成之间相机处于"未开"态，看门狗/巡检若据此再次发起
    // 重开会周期性关开相机（黑 1-2s→恢复→再黑）；在途期间调用方应跳过重复发起
    private volatile boolean cameraRestarting = false;

    private boolean selected = false;
    private final Handler handler = new Handler(Looper.getMainLooper()) {
        @Override
        public void handleMessage(Message msg) {
            if (!usbDeviceHashMap.keySet().isEmpty()) {
                // 恢复下层窗口时，指定镜头可能已被拔掉。只允许未指定 ID 的请求选择首台设备。
                if (!selected && mCameraViewMain != null && TextUtils.isEmpty(currentCameraId)) {
                    UsbDevice usbDevice = usbDeviceHashMap.get(usbDeviceHashMap.keySet().iterator().next());
                    currentCameraId = usbDevice.getDeviceId() + "_" + usbDevice.getVendorId() + "_" + usbDevice.getProductId();
                    Log.d(TAG, "CameraId: " + currentCameraId);
                    SPManager.getInstance().putString("usb_camera", currentCameraId);
                    mCameraHelper.selectDevice(usbDevice);
                    selected = true;
                }
            }
        }
    };


    CameraUsbManager(CameraController.Profile profile) {
        this.profile = profile;
    }

    /**
     * USB 会话代次，过滤释放后已投递的回调。
     */
    private volatile int sessionGeneration;
    private CameraStateListener cameraStateListener;
    /**
     * 当前后端错误出口，释放时清除。
     */
    private java.util.function.Consumer<String> errorListener;

    /**
     * 设置统一入口的错误出口。
     */
    public void setErrorListener(java.util.function.Consumer<String> listener) {
        errorListener = listener;
    }

    /**
     * 完全释放旧 USB 会话与监控，供相机类型切换使用。
     */
    public void releaseCamera() {
        sessionGeneration++;
        handler.removeCallbacksAndMessages(null);
        cameraRestarting = false;
        streaming = false;
        outputGeneration++;
        displaySize = null;
        cameraStateListener = null;
        errorListener = null;
        selected = false;
        previewPaused = false;
        if (mCameraViewMain != null) mCameraViewMain.removeOnLayoutChangeListener(layoutListener);
        if (mCameraHelper != null) {
            mCameraHelper.setStateCallback(null);
            mCameraHelper.stopPreview();
            mCameraHelper.closeCamera();
            mCameraHelper.release();
            mCameraHelper = null;
        }
        mCameraViewMain = null;
        mCameraView = null;
        cameraSize = null;
        cameraSizeList.clear();
        usbDeviceHashMap.clear();
    }


    public void addListener(String key, CameraUsbManagerListener listener) {
        listenerMap.put(key, listener);
    }

    public void removeListener(String key) {
        listenerMap.remove(key);
    }

    public static CameraUsbManager getInstance() {
        if (INSTANCE == null) {
            synchronized (CameraUsbManager.class) {
                if (INSTANCE == null) {
                    INSTANCE = new CameraUsbManager(null);
                }
            }
        }
        return INSTANCE;
    }

    static String deviceId(UsbDevice device) {
        return device.getDeviceId() + "_" + device.getVendorId() + "_" + device.getProductId();
    }

    private void selectDevice(UsbDevice device) {
        String cameraId = deviceId(device);
        Log.d(TAG, "cameraId：" + cameraId);
        Log.d(TAG, "currentCameraId：" + currentCameraId);
        if (!selected && cameraId.equals(currentCameraId)) {
            if (mCameraViewMain == null && !CameraController.usbAuthorized(cameraId)) {
                if (errorListener != null)
                    errorListener.accept(ReceiptText.get(R.string.receipt_runtime_usb_camera_permission_was_cancelled));
                return;
            }
            mCameraHelper.selectDevice(device);
            Log.d(TAG, "CameraId: " + currentCameraId);
            selected = true;
        }
    }

    public static String getDefaultId(int type) {
        Log.d("getDefaultId", "getPreviewSize:" + Build.MODEL);
        if (Build.MODEL.equals("C50")) {
            if (type == 1) {
                return "2008_3034_20871";
            } else if (type == 2) {
                return "2007_2316_13179";
            }
        } else {
            return "";
        }
        return "";
    }

    private final ICameraHelper.StateCallback mStateListener = new ICameraHelper.StateCallback() {
        @Override
        public void onAttach(UsbDevice device) {
            Log.d(TAG, "onAttach:");
            usbDeviceHashMap.put(device.getDeviceName(), device);
            selectDevice(device);
        }

        @Override
        public void onDeviceOpen(UsbDevice device, boolean isFirstOpen) {
            Log.d(TAG, "onDeviceOpen:");
            getPreviewSize();
            if (cameraSize != null) {
                mCameraHelper.openCamera(cameraSize);
            } else {
                mCameraHelper.openCamera();
            }

        }

        @Override
        public void onCameraOpen(UsbDevice device) {
            Log.d(TAG, "onCameraOpen:");
            cameraRestarting = false;

            Size size = mCameraHelper.getPreviewSize();
            if (size == null) {
                if (errorListener != null)
                    errorListener.accept(ReceiptText.get(R.string.receipt_pages_camera_frame_check));
                return;
            }
            cameraSize = size;
            displaySize = size;
            // 首开拿到驱动支持列表后先确定业务尺寸，再交付第一帧，避免默认大图覆盖设置。
            if (profile != null) {
                for (Size option : getCameraSize()) {
                    if (profile.resolution.equals(option.width + "*" + option.height)) {
                        cameraSize = option;
                        break;
                    }
                }
            }
            updateStream();

            if (mCameraViewMain != null && mCameraViewMain.isAvailable() && mCameraViewMain.getSurfaceTexture() != null) {
                mCameraHelper.addSurface(mCameraViewMain.getSurfaceTexture(), false);
            }

            if (mCameraView != null && mCameraView.isAvailable() && mCameraView.getSurfaceTexture() != null) {
                mCameraHelper.addSurface(mCameraView.getSurfaceTexture(), false);
            }

            if (cameraStateListener != null) {
                cameraStateListener.onConnect(currentCameraId);
            }
        }

        @Override
        public void onCameraClose(UsbDevice device) {
            Log.d(TAG, "onCameraClose:");

            removeSurfaceQuietly(mCameraViewMain == null ? null : mCameraViewMain.getSurfaceTexture());
        }

        @Override
        public void onDeviceClose(UsbDevice device) {
            Log.d(TAG, "onDeviceClose:");
        }

        @Override
        public void onDetach(UsbDevice device) {
            Log.d(TAG, "onDetach:");
        }

        @Override
        public void onCancel(UsbDevice device) {
            cameraRestarting = false;
            if (errorListener != null)
                errorListener.accept(ReceiptText.get(R.string.receipt_runtime_usb_camera_permission_was_cancelled));
        }

    };

    /**
     * 将库内已排队的状态事件限制在本次 USB 会话内。
     */
    private ICameraHelper.StateCallback guardedCallback(int token) {
        return new ICameraHelper.StateCallback() {
            /** 设备接入只交给当前会话。 */
            @Override
            public void onAttach(UsbDevice d) {
                if (token == sessionGeneration) mStateListener.onAttach(d);
            }

            /** 设备授权后打开当前相机。 */
            @Override
            public void onDeviceOpen(UsbDevice d, boolean first) {
                if (token == sessionGeneration && currentCameraId.equals(deviceId(d)))
                    mStateListener.onDeviceOpen(d, first);
            }

            /** 当前相机就绪后挂接预览。 */
            @Override
            public void onCameraOpen(UsbDevice d) {
                if (token == sessionGeneration && currentCameraId.equals(deviceId(d)))
                    mStateListener.onCameraOpen(d);
            }

            /** 旧会话关闭不能移除新预览。 */
            @Override
            public void onCameraClose(UsbDevice d) {
                if (token == sessionGeneration && currentCameraId.equals(deviceId(d)))
                    mStateListener.onCameraClose(d);
            }

            /** 当前设备关闭事件。 */
            @Override
            public void onDeviceClose(UsbDevice d) {
                if (token == sessionGeneration && currentCameraId.equals(deviceId(d)))
                    mStateListener.onDeviceClose(d);
            }

            /** 拔出当前设备后由统一入口提示。 */
            @Override
            public void onDetach(UsbDevice d) {
                if (token != sessionGeneration) return;
                mStateListener.onDetach(d);
                String id = deviceId(d);
                if (id.equals(currentCameraId) && errorListener != null)
                    errorListener.accept(ReceiptText.get(R.string.receipt_runtime_usb_camera_disconnected));
            }

            /** 用户取消授权后停止在途标志。 */
            @Override
            public void onCancel(UsbDevice d) {
                if (token == sessionGeneration && currentCameraId.equals(deviceId(d)))
                    mStateListener.onCancel(d);
            }

            /** 驱动错误统一使用项目提示。 */
            @Override
            public void onError(UsbDevice d, com.herohan.uvcapp.CameraException e) {
                if (token != sessionGeneration || (d != null && !currentCameraId.equals(deviceId(d))))
                    return;
                cameraRestarting = false;
                if (errorListener != null)
                    errorListener.accept(ReceiptText.get(R.string.receipt_runtime_usb_camera_open_failed, e.getMessage()));
            }
        };
    }

    public void startCameraPreview(AutoFitTextureView cameraViewMain) {
        handler.removeCallbacksAndMessages(null);
        if (mCameraHelper != null) {
            mCameraHelper.setStateCallback(null);
            mCameraHelper.release();
        }
        selected = false;
        mCameraHelper = new CameraHelper();
        streaming = false;
        outputGeneration++;
        displaySize = null;
        this.currentCameraId = profile == null ? SPManager.getInstance().getString("usb_camera", getDefaultId(1))
                : profile.device.id;
        mCameraViewMain = cameraViewMain;
        if (mCameraViewMain != null) mCameraViewMain.addOnLayoutChangeListener(layoutListener);
        applyMirror(mCameraViewMain);
        previewPaused = false;
        usbDeviceHashMap.clear();
        // 重开在途置位（onCameraOpen 清零）：设备选择/打开全程相机未开，调用方
        // 据此跳过重复发起（2026-08-27 用户反馈① 振荡根因）
        cameraRestarting = true;
        int token = ++sessionGeneration;
        mCameraHelper.setStateCallback(guardedCallback(token));
        handler.sendEmptyMessageDelayed(1, 500);
        handler.postDelayed(() -> {
            if (token == sessionGeneration && cameraRestarting && errorListener != null)
                errorListener.accept(ReceiptText.get(R.string.receipt_pages_camera_frame_check));
        }, 10000);
    }

    /**
     * 保留已协商的 USB 连接，仅替换显示输出，空闲时不持有页面纹理。
     */
    void replacePreview(AutoFitTextureView view) {
        if (mCameraViewMain == view) return;
        if (mCameraViewMain != null) {
            mCameraViewMain.removeOnLayoutChangeListener(layoutListener);
            removeSurfaceQuietly(mCameraViewMain.getSurfaceTexture());
        }
        mCameraViewMain = view;
        if (view != null) view.addOnLayoutChangeListener(layoutListener);
        applyMirror(view);
        if (cameraRestarting || cameraSize == null || mCameraHelper == null) return;
        updateStream();
        if (view == null) return;
        if (view.isAvailable() && view.getSurfaceTexture() != null)
            mCameraHelper.addSurface(view.getSurfaceTexture(), false);
    }

    /**
     * 空闲时保留已协商的连接，停掉 USB 视频流和分析输出。
     */
    private void updateStream() {
        boolean visible = mCameraViewMain != null || mCameraView != null;
        boolean frames = visible && !listenerMap.isEmpty();
        int token = ++outputGeneration;
        if (streaming) {
            // 重拍凭证也会切换预览。两项操作在同一相机队列执行，先停流并等待采集线程退出，
            // 再清除 JNI 回调，避免正在转换的帧回调到空对象。
            mCameraHelper.stopPreview();
            mCameraHelper.setFrameCallback(null, UVCCamera.PIXEL_FORMAT_NV21);
            streaming = false;
        }
        Size size = cameraSize;
        if (size.width != displaySize.width || size.height != displaySize.height
                || size.fps != displaySize.fps || size.type != displaySize.type) {
            mCameraHelper.setPreviewSize(size);
            displaySize = size;
        }
        if (!visible) return;
        int angle = profile == null ? 0 : profile.rotation;
        int width = angle % 180 == 0 ? size.width : size.height;
        int height = angle % 180 == 0 ? size.height : size.width;
        if (mCameraViewMain != null) {
            mCameraViewMain.setAspectRatio(width, height);
            rotatePreview(mCameraViewMain);
        }
        if (frames) {
            CameraUsbManagerListener[] targets = listenerMap.values().toArray(new CameraUsbManagerListener[0]);
            mCameraHelper.setFrameCallback(frame -> {
                if (token != outputGeneration || frame.remaining() != size.width * size.height * 3 / 2)
                    return;
                // JNI 的帧只在回调内有效。按需拷贝，已交给识别和凭证编码的数组不能再覆盖。
                if (targets.length == 1 && !targets[0].wantsFrame()) return;
                byte[] nv21 = new byte[frame.remaining()];
                frame.get(nv21, 0, nv21.length);
                nv21 = YuvFrames.rotate(nv21, size.width, size.height, angle);
                if (mirrorEnabled) Nv21Mirror.mirror(nv21, width, height);
                if (token != outputGeneration) return;
                for (CameraUsbManagerListener listener : targets)
                    listener.onFrame(new CameraUsbEntity(nv21, width, height));
            }, UVCCamera.PIXEL_FORMAT_NV21);
        }
        streaming = true;
        mCameraHelper.startPreview();
    }

    /**
     * 次级相机页面（学习页/相机设置页/扫码弹窗等）挂接预览 surface。
     * <p>2026-08-27 根因修复：MainActivity.onPause → {@link #pausePreview()} 置位
     * previewPaused 并摘除全部 surface 后进入次级页面，本方法仅 addSurface 新视图而
     * 未恢复标记，导致预览链路停摆（黑屏、帧回调停、拍照帧无效）。此处对齐
     * {@link #startCameraPreview(AutoFitTextureView)} / {@link #resumePreview()} 语义：
     * 恢复标记并幂等重启预览（CameraInternal.startPreview 为 synchronized 且重设
     * display，预览运行中重复调用安全；相机未开时为 no-op）。
     *
     * @param cameraView 次级页面预览视图（可用状态时挂接 surface）
     */
    public void cameraPreview(TextureView cameraView) {
        if (mCameraHelper == null) {
            return;
        }
        this.mCameraView = cameraView;
        applyMirror(mCameraView);

        if (previewPaused) {
            previewPaused = false;
            if (mCameraHelper.isCameraOpened()) {
                mCameraHelper.startPreview();
            }
        }
        if (mCameraView != null && mCameraView.isAvailable() && mCameraView.getSurfaceTexture() != null) {
            mCameraHelper.addSurface(mCameraView.getSurfaceTexture(), false);
        }
    }

    /**
     * 切换摄像头。
     * <p>mCameraViewMain 允许为 null（surfaceView 未 attach 时切换）：摄像头枚举/打开照常进行，
     * onCameraOpen 已对 mCameraViewMain 判空（2026-08-27 崩溃修复），预览 surface 由后续
     * attach 后的 cameraPreview/resumePreview 补挂。
     *
     * @param camaraId 目标摄像头 id
     */
    public void switchCamara(String camaraId) {
        if (mCameraHelper != null && mCameraHelper.isCameraOpened() && camaraId.equals(currentCameraId)) {
            return;
        }
        mCameraHelper.closeCamera();
        startCameraPreview(mCameraViewMain);
    }

    /**
     * 重设预览尺寸后重开摄像头（分辨率切换）。
     * <p>同 {@link #switchCamara(String)}：mCameraViewMain 为 null 时允许重开，判空见 onCameraOpen。
     */
    public void setCamaraSize() {
        if (mCameraHelper != null && mCameraHelper.isCameraOpened()) {
            mCameraHelper.closeCamera();
            startCameraPreview(mCameraViewMain);
        }
    }


    public List<UsbDevice> getUsbDeviceList() {
        List<UsbDevice> usbDeviceList = new ArrayList<>();
        usbDeviceHashMap.forEach((s, usbDevice) -> usbDeviceList.add(usbDevice));
        return usbDeviceList;
    }

    public List<Size> getCameraSize() {
        // 设备打开时读取一次，协商期间的设置页只看本连接的缓存，避免主线程等待 USB。
        if (cameraRestarting || cameraSize == null || !cameraSizeList.isEmpty())
            return cameraSizeList;
        List<Size> sizeList = mCameraHelper == null ? null : mCameraHelper.getSupportedSizeList();
        if (sizeList == null || sizeList.isEmpty()) {
            return cameraSizeList;
        }
        cameraSizeList.clear();
        int type = 0;
        if (cameraSize == null) {
            type = sizeList.get(0).type;
        } else {
            type = cameraSize.type;
        }
        for (Size size : sizeList) {
            if (size.width <= 0 || size.height <= 0) continue;
            if (size.type == type) {
                cameraSizeList.add(size);
            }
        }
        return cameraSizeList;
    }

    public void getPreviewSize() {
        String fbl = profile == null ? SPManager.getInstance().getString("fbl_" + currentCameraId, "0")
                : profile.resolution;
        int width = CameraPreviewSize.width;
        int height = CameraPreviewSize.height;
        if (!TextUtils.isEmpty(fbl)) {
            String[] fblwh = fbl.split("\\*");
            if (fblwh.length > 1) {
                width = Integer.parseInt(fblwh[0]);
                height = Integer.parseInt(fblwh[1]);
            }
        }
        for (Size size : cameraSizeList) {
            if (size.width == width && size.height == height) {
                cameraSize = size;
                return;
            }
        }
    }

    public void stopCamera() {
        cameraStateListener = null;
        cameraSize = null;
        previewPaused = false;
        // 主动关相机不是重开在途：在途重开若被本方法打断，onCameraOpen 不会到来，
        // 标志不清零会永久阻塞后续重开（学习页/相机页看门狗）
        cameraRestarting = false;
        if (mCameraHelper != null) {
            mCameraHelper.closeCamera();
            if (mCameraViewMain != null) {
                removeSurfaceQuietly(mCameraViewMain.getSurfaceTexture());
                mCameraViewMain = null;
            }
        }
    }

    public void pausePreview() {
        if (mCameraHelper == null || previewPaused) {
            return;
        }
        if (mCameraViewMain != null) {
            removeSurfaceQuietly(mCameraViewMain.getSurfaceTexture());
        }
        if (mCameraView != null) {
            removeSurfaceQuietly(mCameraView.getSurfaceTexture());
        }
        previewPaused = true;
    }

    public void resumePreview() {
        if (mCameraHelper == null || !mCameraHelper.isCameraOpened() || !previewPaused) {
            return;
        }
        if (mCameraViewMain != null && mCameraViewMain.isAvailable() && mCameraViewMain.getSurfaceTexture() != null) {
            mCameraHelper.addSurface(mCameraViewMain.getSurfaceTexture(), false);
        }
        if (mCameraView != null && mCameraView.isAvailable() && mCameraView.getSurfaceTexture() != null) {
            mCameraHelper.addSurface(mCameraView.getSurfaceTexture(), false);
        }
        previewPaused = false;
    }

    /**
     * 防御性摘除预览 surface（2026-08-27 C50 崩溃根源修复）。
     * <p>崩溃链路：识别页进设置页触发 MainActivity 销毁 → stopCamera/closeCamera →
     * onCameraClose 对已销毁页面的 TextureView 取 {@code getSurfaceTexture()} 得
     * null 仍调 {@code CameraHelper.removeSurface(null)}——库侧 removeSurface 仅把
     * 摘除投递到相机 HandlerThread，其 {@code fetchSurface(null)} 因 instanceof 全
     * 不命中抛 {@link UnsupportedOperationException} 且异常表未覆盖该段（调用点
     * try-catch 无法捕获异步异常），未捕获即进程崩溃（tombstone 实证：崩溃时刻
     * 12:33:15.400 = onCameraClose 回调后 16ms）。此处统一空值跳过 + 同步异常吞掉，
     * 从源头保证不向库传入非法 surface；null 摘除本就无意义，跳过不影响正常摘除。
     *
     * @param surfaceTexture 预览 surface；null/已失效安全跳过
     */
    private void removeSurfaceQuietly(SurfaceTexture surfaceTexture) {
        if (mCameraHelper == null || surfaceTexture == null) {
            return;
        }
        try {
            mCameraHelper.removeSurface(surfaceTexture);
        } catch (Exception e) {
            Log.e(TAG, "removeSurface: " + e.getMessage());
        }
    }

    public void removePreview(SurfaceTexture surfaceTexture) {
        removeSurfaceQuietly(surfaceTexture);
    }

    public void setCameraStateListener(CameraStateListener cameraStateListener) {
        this.cameraStateListener = cameraStateListener;
    }

    public String getCurrentCameraId() {
        return currentCameraId;
    }

    //旋转摄像头
    public void rotateBy() {
        rotation = profile == null ? SPManager.getInstance().getInt("cameraRotation", 180) : profile.rotation;
        if (mCameraHelper != null) {
            mCameraHelper.setPreviewConfig(
                    mCameraHelper.getPreviewConfig().setRotation(rotation));
        }
    }

    /**
     * 同步预览和识别输入的镜像方向，保证检测坐标与图像一致。
     */
    public void setMirrorEnabled(boolean enabled) {
        mirrorEnabled = enabled;
        if (profile == null) SPManager.getInstance().putBoolean("cameraMirror", enabled);
        applyMirror(mCameraViewMain);
        applyMirror(mCameraView);
    }

    private final android.view.View.OnLayoutChangeListener layoutListener =
            (v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> rotatePreview((TextureView) v);

    // 预览与 NV21 使用相同的顺时针角度，镜像在转正后应用。
    private void rotatePreview(TextureView view) {
        int angle = profile == null ? 0 : profile.rotation;
        float w = view.getWidth(), h = view.getHeight();
        if (w == 0 || h == 0 || angle == 0) return;
        android.graphics.Matrix matrix = new android.graphics.Matrix();
        matrix.setRotate(angle, w / 2, h / 2);
        if (angle % 180 != 0) matrix.postScale(w / h, h / w, w / 2, h / 2);
        view.setTransform(matrix);
    }

    private void applyMirror(TextureView view) {
        if (view != null) view.setScaleX(mirrorEnabled ? -1f : 1f);
    }

    public boolean isCameraOpen() {
        return mCameraHelper != null && mCameraHelper.isCameraOpened();
    }

    /**
     * 相机重开是否在途（startCameraPreview 发起后尚未收到 onCameraOpen）。
     * <p>2026-08-27 用户反馈①：学习页/相机页看门狗在重开在途期间观察到相机
     * "未开"会再次发起重开，造成周期性关开振荡；重开决策前应检查本标志。
     *
     * @return true=重开在途（不应再发起重开）
     */
    public boolean isCameraRestarting() {
        return cameraRestarting;
    }
}
