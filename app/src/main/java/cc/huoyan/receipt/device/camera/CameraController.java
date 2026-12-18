package cc.huoyan.receipt.device.camera;

import android.Manifest;
import android.content.pm.PackageManager;
import android.graphics.SurfaceTexture;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.TextureView;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

import cc.huoyan.receipt.BuildConfig;
import cc.huoyan.receipt.ReceiptApplication;
import cc.huoyan.receipt.R;
import cc.huoyan.receipt.ui.ReceiptText;
import cc.huoyan.receipt.common.ui.ToastEx;
import cc.huoyan.receipt.data.SPManager;

/**
 * 前台按物理设备共享秤台和人像连接。空闲时只保留连接，业务帧只交给最上层申请。
 */
public final class CameraController {
    public static final String UVC = "UVC";
    public static final String CAMERA2 = "CAMERA2";
    private static final CameraController INSTANCE = new CameraController();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<Preview> previews = new ArrayList<>();
    private final Map<String, FrameListener> listeners = new ConcurrentHashMap<>();
    private final Map<String, Connection> connections = new LinkedHashMap<>();
    private final Runnable prepare = this::warmCamera;
    private final Runnable prepareFace = () -> warmRole("face", true);
    private CameraSource source;
    private Profile connected;
    private volatile Preview output;
    private volatile long generation;
    private volatile long frameGeneration = -1;
    private long displayedGeneration = -1;
    private boolean foreground;
    private boolean failed;

    public interface FrameListener {
        /**
         * 相机线程在复制整帧前询问，只读取业务窗口的线程安全状态。
         */
        default boolean wantsFrame() {
            return true;
        }

        void onFrame(CameraFrame frame);
    }

    private CameraController() {
    }

    public static CameraController getInstance() {
        return INSTANCE;
    }

    /**
     * 记录每个窗口申请的实际设备和成像参数。弹窗切镜头时，底层窗口的选择保持不变。
     */
    public static final class Profile {
        public final String type;
        public final CameraDeviceInfo device;
        final String resolution;
        final int rotation;
        private final boolean mirror, automatic;

        private Profile(String type, CameraDeviceInfo device, boolean automatic, String resolution,
                        int rotation, boolean mirror) {
            this.type = type;
            this.device = device;
            this.automatic = automatic;
            this.resolution = resolution;
            this.rotation = rotation;
            this.mirror = mirror;
        }

        private boolean compatible(Profile other) {
            return other != null && type.equals(other.type) && device.id.equals(other.device.id)
                    && rotation == other.rotation && mirror == other.mirror && resolution.equals(other.resolution);
        }

        private String key() {
            return type + "\n" + device.id;
        }
    }

    public Profile profile(String role, String requestedType, String requestedId) {
        SPManager sp = SPManager.getInstance();
        String type = requestedType == null ? sp.getString(role + "_camera_type", UVC) : requestedType;
        String id = requestedId == null ? sp.getString(role + "_camera_id", "") : requestedId;
        CameraDeviceInfo selected = null;
        // 预热和实际取景共用同一设备。指定设备离线时不擅自改绑。
        for (Connection connection : connections.values()) {
            Profile saved = connection.profile;
            if (saved.type.equals(type) && (id.isEmpty() ? saved.automatic : id.equals(saved.device.id))) {
                selected = saved.device;
                break;
            }
        }
        if (selected == null) {
            List<CameraDeviceInfo> devices = getDevices(type);
            if (id.isEmpty() && devices.isEmpty() && requestedType == null) {
                type = UVC.equals(type) ? CAMERA2 : UVC;
                devices = getDevices(type);
            }
            for (CameraDeviceInfo device : devices) {
                if (id.isEmpty() || id.equals(device.id)) {
                    selected = device;
                    break;
                }
            }
        }
        if (selected == null) return null;
        return new Profile(type, selected, id.isEmpty(), sp.getString(role + "_resolution", "1280*720"),
                sp.getInt(role + "_rotation", 0), sp.getBoolean(role + "_mirror"));
    }

    /**
     * 扫码借用当前镜头。扫码窗口内的切换仅改变本次请求，不修改秤台、人像角色设置。
     */
    public Profile scannerProfile() {
        if (output != null) return output.profile;
        Profile profile = profile("material", null, null);
        if (profile == null) profile = profile("face", null, null);
        // 指定镜头失联时，扫码仍可临时借用其他设备，不更改任一业务角色的绑定。
        if (profile == null) profile = profile("material", type(), "");
        if (profile == null)
            profile = profile("material", CAMERA2.equals(type()) ? UVC : CAMERA2, "");
        return profile;
    }

    public Profile scannerDevice(Profile previous, CameraDeviceInfo device) {
        return new Profile(previous.type, device, false, previous.resolution, previous.rotation, previous.mirror);
    }

    void setForeground(boolean visible) {
        foreground = visible;
        if (!visible) stopCamera();
        else distribute();
    }

    void cancelWarm() {
        main.removeCallbacks(prepare);
        main.removeCallbacks(prepareFace);
    }

    void scheduleWarm() {
        cancelWarm();
        if (foreground) main.postDelayed(prepare, 250);
    }

    private void warmCamera() {
        cancelWarm();
        if (!foreground) return;
        warmRole("material", true);
        // 错开两路驱动初始化，避免首屏同时协商两个 USB 设备。
        main.postDelayed(prepareFace, 450);
    }

    private void warmRole(String role, boolean retry) {
        ReceiptApplication app = ReceiptApplication.getInstance();
        if (!foreground
                || app.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED)
            return;
        try {
            for (Connection connection : new ArrayList<>(connections.values())) {
                if (!connection.inUse() && !connection.saved()) connection.close();
            }
            Profile profile = profile(role, null, null);
            if (profile == null || connections.containsKey(profile.key()) || connections.size() >= 2
                    || UVC.equals(profile.type) && !usbAuthorized(profile.device.id)) return;
            // 不支持并发的系统相机由业务入口按需接管，避免预热抢占正在显示的镜头。
            if (CAMERA2.equals(profile.type) && !canOpenSystemCamera(profile)) return;
            Connection connection = connect(profile);
            if (retry) connection.retryRole = role;
            connection.show(null);
        } catch (RuntimeException failure) {
            android.util.Log.w("CameraController", "全局相机预热", failure);
        }
    }

    private boolean canOpenSystemCamera(Profile profile) {
        for (Connection other : connections.values()) {
            if (!CAMERA2.equals(other.profile.type) || other.profile.key().equals(profile.key()))
                continue;
            return Camera2Source.concurrent(other.profile.device.id, profile.device.id);
        }
        return true;
    }

    static boolean usbAuthorized(String id) {
        UsbManager usb = ReceiptApplication.getInstance().getSystemService(UsbManager.class);
        if (usb == null) return false;
        for (UsbDevice device : UsbDeviceEnumerator.getDeviceList(usb).values()) {
            if (id.equals(CameraUsbManager.deviceId(device)))
                return usb.hasPermission(device);
        }
        return false;
    }

    public String type() {
        if (connected != null) return connected.type;
        return CAMERA2.equals(SPManager.getInstance().getString("camera_source", UVC)) ? CAMERA2 : UVC;
    }

    private CameraSource driver(String type) {
        if (source != null && type.equals(type())) return source;
        return CAMERA2.equals(type) ? new Camera2Source(null) : new UvcCameraSource(null);
    }

    /**
     * 枚举设备不切换正在供帧的驱动。
     */
    public List<CameraDeviceInfo> getDevices(String type) {
        return driver(type).devices();
    }

    public boolean isCameraOpen() {
        return output != null && source != null && source.open();
    }

    public boolean isCameraOpening() {
        return output != null && source != null && source.opening();
    }

    public boolean isCameraRestarting() {
        return failed || (source != null && source.opening());
    }

    /**
     * 设备验收用的全局观察者。业务窗口仅通过自己的 Preview 接收帧。
     */
    public void addListener(String key, FrameListener listener) {
        listeners.put(key, listener);
    }

    public void removeListener(String key) {
        listeners.remove(key);
    }

    public boolean isCurrent(CameraFrame frame) {
        return frame != null && frame.generation == generation;
    }

    public void selectType(String type) {
        if (!UVC.equals(type) && !CAMERA2.equals(type))
            throw new IllegalArgumentException("未知相机类型");
        if (type.equals(type())) return;
        stopCamera();
        source = null;
        SPManager.getInstance().putString("camera_source", type);
    }

    /**
     * 每次申请返回独立句柄。弹窗覆盖页面，后开的弹窗优先；迟到的关闭只撤销自己的申请。
     */
    public Preview bind(AutoFitTextureView view, Profile profile, boolean dialog, FrameListener frames,
                        Consumer<String> error, Runnable ready, Runnable suspended) {
        for (Preview previous : new ArrayList<>(previews)) {
            if (previous.view == view) previous.remove();
        }
        Preview owner = new Preview(view, profile, dialog, frames, error, ready, suspended);
        previews.add(owner);
        view.setSurfaceTextureListener(owner);
        distribute();
        return owner;
    }

    /**
     * 带预览的弹窗正在等待相机权限或镜头接入，底层窗口不能先行取帧。
     */
    public Preview reserveDialog(AutoFitTextureView view) {
        return bind(view, null, true, null, null, null, null);
    }

    public final class Preview implements AutoCloseable, TextureView.SurfaceTextureListener {
        private final AutoFitTextureView view;
        private final Profile profile;
        private final boolean dialog;
        private final FrameListener frames;
        private final Consumer<String> error;
        private final Runnable ready, suspended;
        private boolean available, paused;
        private long startedAt;

        private Preview(AutoFitTextureView view, Profile profile, boolean dialog, FrameListener frames,
                        Consumer<String> error, Runnable ready, Runnable suspended) {
            this.view = view;
            this.profile = profile;
            this.dialog = dialog;
            this.frames = frames;
            this.error = error;
            this.ready = ready;
            this.suspended = suspended;
            available = view.isAvailable();
        }

        public boolean active() {
            return output == this;
        }

        /**
         * 只读取当前申请实际挂接的设备，避免角色切换后读到另一台相机的尺寸。
         */
        public List<CameraSize> sizes() {
            return active() && source != null ? source.sizes() : java.util.Collections.emptyList();
        }

        /**
         * 取景窗口被覆盖时仍持有有效申请，只有打开失败或申请已撤销才需要重新申请。
         */
        public boolean needsRestart() {
            return !previews.contains(this) || failed && top() == this && available && !paused;
        }

        public void pause() {
            paused = true;
            distribute();
        }

        public void resume() {
            if (!paused) return;
            paused = false;
            distribute();
        }

        private void remove() {
            previews.remove(this);
            if (view.getSurfaceTextureListener() == this) view.setSurfaceTextureListener(null);
        }

        @Override
        public void close() {
            if (!previews.contains(this)) return;
            remove();
            distribute();
        }

        @Override
        public void onSurfaceTextureAvailable(SurfaceTexture texture, int width, int height) {
            available = true;
            distribute();
        }

        @Override
        public void onSurfaceTextureSizeChanged(SurfaceTexture texture, int width, int height) {
        }

        @Override
        public boolean onSurfaceTextureDestroyed(SurfaceTexture texture) {
            // 纹理可以在同一个窗口内重建，保留窗口申请，等新纹理就绪再挂接。
            available = false;
            distribute();
            return true;
        }

        @Override
        public void onSurfaceTextureUpdated(SurfaceTexture texture) {
            if (!active() || frameGeneration != generation || displayedGeneration == generation)
                return;
            displayedGeneration = generation;
            android.util.Log.i("CameraController", "预览首帧，类型=" + profile.type + "，绑定耗时="
                    + (SystemClock.elapsedRealtime() - startedAt) + "毫秒");
            if (ready != null) ready.run();
        }
    }

    private Preview top() {
        Preview page = null;
        for (int i = previews.size() - 1; i >= 0; i--) {
            Preview owner = previews.get(i);
            if (owner.dialog) return owner;
            if (page == null) page = owner;
        }
        return page;
    }

    private void distribute() {
        if (!foreground) return;
        Preview owner = top();
        // 顶层还在等纹理或已暂停拍照时，下层也不能继续自动识别。
        if (owner != null && (!owner.available || owner.paused || owner.profile == null))
            owner = null;
        if (output == owner) return;
        detachOutput();
        if (owner != null) startSource(owner.profile, owner);
        else scheduleWarm();
    }

    private void detachOutput() {
        Preview previous = output;
        output = null;
        generation++;
        if (previous == null) return;
        Connection connection = connections.get(previous.profile.key());
        if (connection != null && connection.owner == previous) connection.park();
        if (previous.suspended != null) previous.suspended.run();
    }

    public void stopCamera() {
        for (Preview owner : new ArrayList<>(previews)) owner.remove();
        cancelWarm();
        detachOutput();
        for (Connection connection : new ArrayList<>(connections.values())) connection.close();
        connected = null;
        source = null;
        failed = false;
    }

    private Connection connect(Profile profile) {
        Connection existing = connections.get(profile.key());
        if (existing != null) {
            if (profile.compatible(existing.profile)) return existing;
            existing.close();
        }
        if (CAMERA2.equals(profile.type) && !canOpenSystemCamera(profile)) {
            for (Connection other : new ArrayList<>(connections.values()))
                if (CAMERA2.equals(other.profile.type) && !other.inUse()) other.close();
        }
        if (connections.size() >= 2) {
            for (Connection other : new ArrayList<>(connections.values())) {
                if (other.inUse()) continue;
                other.close();
                break;
            }
        }
        Connection connection = new Connection(profile);
        connections.put(profile.key(), connection);
        return connection;
    }

    private void startSource(Profile profile, Preview owner) {
        Connection previous = connections.get(profile.key());
        Connection connection = connect(profile);
        connected = profile;
        source = connection.driver;
        output = owner;
        failed = false;
        owner.startedAt = SystemClock.elapsedRealtime();
        long token = ++generation;
        connection.show(owner);
        if (previous == connection) main.postDelayed(() -> {
            if (token == generation && displayedGeneration != token && !connection.driver.opening())
                retryPreview(connection);
        }, 2500);
    }

    /**
     * 连接独立计代，另一台相机预热、断开或切换显示均不能改变业务帧代次。
     */
    private final class Connection {
        final Profile profile;
        final CameraSource driver;
        private volatile long sequence;
        private Preview owner;
        private String retryRole;

        Connection(Profile profile) {
            this.profile = profile;
            driver = CAMERA2.equals(profile.type) ? new Camera2Source(profile) : new UvcCameraSource(profile);
            driver.mirror(profile.mirror);
        }

        boolean inUse() {
            return owner != null;
        }

        boolean saved() {
            return savedFor("material") || savedFor("face");
        }

        private boolean savedFor(String role) {
            SPManager sp = SPManager.getInstance();
            String id = sp.getString(role + "_camera_id", "");
            String type = sp.getString(role + "_camera_type", UVC);
            boolean selected = profile.type.equals(type) ? (id.isEmpty() ? profile.automatic : id.equals(profile.device.id))
                    : id.isEmpty() && profile.automatic && getDevices(type).isEmpty();
            return selected
                    && profile.resolution.equals(sp.getString(role + "_resolution", "1280*720"))
                    && profile.mirror == sp.getBoolean(role + "_mirror")
                    && profile.rotation == sp.getInt(role + "_rotation", 0);
        }

        void park() {
            if (!foreground)
                close();
            else show(null);
        }

        void close() {
            if (!connections.remove(profile.key(), this)) return;
            sequence++;
            if (source == driver) {
                connected = null;
                source = null;
            }
            owner = null;
            try {
                driver.stop();
            } catch (RuntimeException | LinkageError failure) {
                android.util.Log.w("CameraController", "释放相机", failure);
            }
        }

        void show(Preview target) {
            if (target != null) retryRole = null;
            owner = target;
            boolean reused = sequence != 0;
            long request = ++sequence;
            long token = generation;
            CameraSource.Callback callback = new CameraSource.Callback() {
                @Override
                public boolean wantsFrame() {
                    return target != null && request == sequence && token == generation && output == target
                            && (frameGeneration != token || !listeners.isEmpty()
                            || target.frames == null || target.frames.wantsFrame());
                }

                @Override
                public void frame(byte[] nv, int width, int height) {
                    if (target == null || request != sequence || token != generation || output != target)
                        return;
                    if (frameGeneration != token) {
                        frameGeneration = token;
                        if (BuildConfig.DEBUG)
                            android.util.Log.d("CameraController", "相机首帧，尺寸=" + width + "x" + height);
                    }
                    CameraFrame frame = new CameraFrame(nv, width, height, token);
                    if (target.frames != null) target.frames.onFrame(frame);
                    for (FrameListener listener : listeners.values()) {
                        if (token != generation) return;
                        listener.onFrame(frame);
                    }
                }

                @Override
                public void error(String message) {
                    main.post(() -> {
                        if (request != sequence) return;
                        if (target == null) {
                            close();
                            if (retryRole != null && UVC.equals(profile.type)) {
                                // 上个应用刚退到后台时，USB 设备可能仍在异步关闭。只重试一次。
                                main.postDelayed(() -> {
                                    if (foreground && savedFor(retryRole))
                                        warmRole(retryRole, false);
                                }, 1200);
                            }
                            android.util.Log.w("CameraController", "空闲相机已释放，下次使用时重新打开");
                        } else if (token == generation && output == target) {
                            if (reused && displayedGeneration != token && retryPreview(Connection.this))
                                return;
                            close();
                            detachOutput();
                            failed = true;
                            if (target.error == null)
                                ToastEx.createToast(ReceiptApplication.getInstance(), message);
                            else target.error.accept(message);
                        }
                    });
                }
            };
            try {
                driver.start(target == null ? null : target.view, callback);
            } catch (RuntimeException | LinkageError failure) {
                android.util.Log.w("CameraController", "相机预览切换", failure);
                callback.error(ReceiptText.get(R.string.receipt_pages_camera_frame_check));
            }
        }
    }

    /**
     * 复用后仍未收到首帧时仅完整重开一次。
     */
    private boolean retryPreview(Connection connection) {
        Preview owner = output;
        if (owner == null || connection.owner != owner || !owner.available || !foreground || owner.paused)
            return false;
        if (UVC.equals(owner.profile.type) && !usbAuthorized(owner.profile.device.id)) return false;
        android.util.Log.w("CameraController", "复用相机未出画面，重新打开");
        connection.close();
        detachOutput();
        startSource(owner.profile, owner);
        return true;
    }
}
