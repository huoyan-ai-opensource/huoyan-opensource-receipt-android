package cc.huoyan.receipt.ui;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ImageFormat;
import android.graphics.Rect;
import android.graphics.YuvImage;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

import cc.huoyan.receipt.R;
import cc.huoyan.receipt.ReceiptApplication;
import cc.huoyan.receipt.data.SPManager;
import cc.huoyan.receipt.device.camera.AutoFitTextureView;
import cc.huoyan.receipt.device.camera.CameraController;
import cc.huoyan.receipt.device.camera.CameraDeviceInfo;
import cc.huoyan.receipt.device.camera.CameraFrame;
import cc.huoyan.receipt.device.camera.RecognizeAreaCrop;
import cc.huoyan.receipt.device.scale.ScaleReading;
import cc.huoyan.receipt.domain.StableMaterialMatch;
import cc.huoyan.receipt.domain.WeighingCycle;
import cc.huoyan.receipt.sdk.ReceiptSdk;
import cc.huoyan.receipt.sdk.client.HuoyanReceiptClient;

/**
 * 取景与称重持续运行。改变重量和主动重新识别共用同一称重确认流程。
 */
final class ReceiptLiveCapture implements AutoCloseable {
    enum Mode {
        AUTOMATIC, MANUAL
    }

    interface Listener {
        boolean ready();

        void error(String text);

        void captured(byte[] jpeg, String code, ScaleReading weight, Mode mode);

        default void detected(List<float[]> boxes, CameraFrame frame) {
        }

        default void recognized(List<float[]> boxes, CameraFrame frame, String code) {
        }

        default void status(String text, boolean error) {
        }

        default void placementChanged() {
        }

        default void previewReady() {
        }
    }

    private static final long RETRY_TAP_WINDOW_MS = 600L;
    private final CameraController camera = CameraController.getInstance();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final String id = "receipt-live-" + UUID.randomUUID();
    private final AutoFitTextureView preview;
    private final Listener listener;
    private final WeighingCycle cycle;
    private final Supplier<HuoyanReceiptClient> sdkFactory;
    private final StableMaterialMatch matches;
    private volatile CameraFrame latest;
    private boolean closed, working;
    private boolean recognitionPaused;
    private Mode activeMode;
    private boolean manualPending;
    private ScaleReading weight;
    private long lastDispatchedAt = -1;
    private long requestGeneration;
    private long retryAt = -1;
    private long boxesAt;
    private boolean showingBoxes;
    private String lastStatus;
    private boolean statusError;
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (closed) return;
            process();
            main.postDelayed(this, 400);
        }
    };

    ReceiptLiveCapture(AutoFitTextureView preview, WeighingCycle cycle, Listener listener) {
        this(preview, cycle, listener, StableMaterialMatch.REQUIRED_MATCHES, ReceiptSdk::open);
    }

    ReceiptLiveCapture(AutoFitTextureView preview, WeighingCycle cycle, Listener listener, int requiredMatches) {
        this(preview, cycle, listener, requiredMatches, ReceiptSdk::open);
    }

    ReceiptLiveCapture(AutoFitTextureView preview, WeighingCycle cycle, Listener listener,
                       Supplier<HuoyanReceiptClient> sdkFactory) {
        this(preview, cycle, listener, StableMaterialMatch.REQUIRED_MATCHES, sdkFactory);
    }

    ReceiptLiveCapture(AutoFitTextureView preview, WeighingCycle cycle, Listener listener, int requiredMatches,
                       Supplier<HuoyanReceiptClient> sdkFactory) {
        this.preview = preview;
        this.cycle = cycle;
        this.listener = listener;
        this.matches = new StableMaterialMatch(requiredMatches);
        this.sdkFactory = sdkFactory;
    }

    void start() {
        if (closed) return;
        SPManager sp = SPManager.getInstance();
        camera.stopCamera();
        String type = sp.getString("material_camera_type", CameraController.UVC);
        camera.selectType(type);
        String device = sp.getString("material_camera_id", "");
        if (device.isEmpty()) {
            List<CameraDeviceInfo> devices = camera.getDevices();
            if (devices.isEmpty()) {
                listener.error(preview.getContext().getString(R.string.receipt_pages_camera_material_missing));
                return;
            }
            device = devices.get(0).id;
        }
        camera.selectCamera(device);
        sp.putString(CameraController.CAMERA2.equals(type) ? "camera2_resolution_" + device : "fbl_" + device,
                sp.getString("material_resolution", "1280*720"));
        sp.putInt("cameraRotation", sp.getInt("material_rotation", 0));
        camera.setMirrorEnabled(sp.getBoolean("material_mirror"));
        camera.addListener(id, frame -> latest = frame);
        camera.bind(preview, null, () -> {
            if (!closed) listener.previewReady();
        });
        main.post(tick);
    }

    void weight(ScaleReading value, boolean isStable) {
        if (closed || value.receivedAt <= retryAt) return;
        boolean wasLocked = cycle.isLocked();
        cycle.weight(value.kg, isStable);
        weight = value;
        long now = SystemClock.elapsedRealtime();
        matches.weight(value.kg, isStable, value.receivedAt, now, cycle.generation());
        if (wasLocked && !cycle.isLocked()) {
            lastDispatchedAt = Math.max(lastDispatchedAt, value.receivedAt);
            clearBoxes();
            listener.placementChanged();
        }
        if (wasLocked) {
            showWeightStatus(now);
        }
    }

    void unavailable() {
        if (closed) return;
        weight = null;
        matches.unavailable();
        showWeightStatus(SystemClock.elapsedRealtime());
    }

    private void process() {
        if (closed) return;
        long now = SystemClock.elapsedRealtime();
        if (!listener.ready()) {
            pauseRecognition();
            if (cycle.isLocked()) showWeightStatus(now);
            return;
        }
        recognitionPaused = false;
        if (cycle.isLocked()) {
            showWeightStatus(now);
            return;
        }
        if (showingBoxes && now - boxesAt > 1500) clearBoxes();
        matches.expire(now);
        CameraFrame frame = latest;
        if (!fresh(frame, now)) {
            matches.reset();
            clearBoxes();
            if (matches.hasFreshWeight(now))
                updateStatus(preview.getContext().getString(R.string.receipt_pages_waiting_material_camera), true);
            else showWeightStatus(now);
            return;
        }
        if (matches.count() == 0 && (!preview.getContext().getString(R.string.receipt_pages_material_not_detected).equals(lastStatus) || !matches.settled(now)))
            showWeightStatus(now);
        if (working) return;
        if (frame.getCapturedAt() <= lastDispatchedAt) return;
        lastDispatchedAt = frame.getCapturedAt();
        boolean identifying = weight != null && cycle.ready(weight.kg) && matches.ready(now, frame.getCapturedAt());
        recognize(frame, Mode.AUTOMATIC, identifying);
    }

    /**
     * 弹窗只暂停识别，保留已经呈现的最后一帧和已确认的放置状态。
     */
    void pauseRecognition() {
        if (closed || recognitionPaused) return;
        recognitionPaused = true;
        requestGeneration++;
        manualPending = false;
        matches.reset();
    }

    private void showWeightStatus(long now) {
        if (!matches.hasFreshWeight(now))
            updateStatus(preview.getContext().getString(R.string.receipt_pages_waiting_scale), true);
        else if (cycle.isLocked())
            updateStatus(preview.getContext().getString(R.string.receipt_pages_material_replace), false);
        else if (!cycle.ready(weight.kg))
            updateStatus(preview.getContext().getString(R.string.receipt_pages_material_place), false);
        else
            updateStatus(preview.getContext().getString(R.string.receipt_pages_material_keep_still), false);
    }

    private void updateStatus(String text, boolean error) {
        if (text.equals(lastStatus) && error == statusError) return;
        lastStatus = text;
        statusError = error;
        listener.status(text, error);
    }

    void retry() {
        if (closed || !listener.ready() || manualPending || (working && activeMode == Mode.MANUAL))
            return;
        long now = SystemClock.elapsedRealtime();
        // 连续点击只开启一次，不能不断延长新一轮的稳定等待。
        if (retryAt >= 0 && now - retryAt < RETRY_TAP_WINDOW_MS) return;
        retryAt = now;
        lastDispatchedAt = Math.max(lastDispatchedAt, now);
        recognitionPaused = false;
        requestGeneration++;
        cycle.restart();
        matches.restart();
        clearBoxes();
        listener.placementChanged();
        showWeightStatus(now);
    }

    void manual() {
        if (closed || !listener.ready()) return;
        if (working && activeMode == Mode.MANUAL) return;
        recognitionPaused = false;
        matches.reset();
        ++requestGeneration;
        if (working) {
            // 先废弃在途的自动回执，结束后只执行最近一次人工操作。
            manualPending = true;
            return;
        }
        manualPending = false;
        CameraFrame frame = latest;
        if (!fresh(frame, SystemClock.elapsedRealtime())) {
            listener.error(preview.getContext().getString(R.string.receipt_pages_camera_frame_check));
            return;
        }
        recognize(frame, Mode.MANUAL, false);
    }

    private boolean fresh(CameraFrame frame, long now) {
        return frame != null && camera.isCurrent(frame) && now >= frame.getCapturedAt()
                && now - frame.getCapturedAt() <= 1000;
    }

    private void recognize(CameraFrame frame, Mode mode, boolean identifying) {
        working = true;
        activeMode = mode;
        long request = requestGeneration;
        long token = matches.generation();
        long placement = cycle.generation();
        long now = SystemClock.elapsedRealtime();
        BigDecimal weightAtRequest = matches.hasFreshWeight(now) ? weight.kg : null;
        ScaleReading snapshot = matches.settled(now) ? weight : null;
        ReceiptApplication.getInstance().worker.execute(() -> {
            byte[] jpeg = null;
            String code = "";
            String failure = "";
            List<float[]> boxes = Collections.emptyList();
            try {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                if (!new YuvImage(frame.getNv(), ImageFormat.NV21, frame.getWidth(), frame.getHeight(), null)
                        .compressToJpeg(new Rect(0, 0, frame.getWidth(), frame.getHeight()), 95, out))
                    throw new IllegalStateException("物料照片编码失败");
                jpeg = out.toByteArray();
                if (mode != Mode.MANUAL) {
                    Rect crop = effectiveArea(frame);
                    byte[] image = crop(jpeg, crop, frame.getWidth(), frame.getHeight());
                    try (HuoyanReceiptClient sdk = sdkFactory.get()) {
                        List<float[]> detected = sdk.detect(image, crop.width(), crop.height());
                        boxes = restore(detected, crop, frame.getWidth(), frame.getHeight());
                        if (identifying && detected.size() == 1)
                            code = sdk.recognize(image);
                    }
                }
            } catch (Exception e) {
                failure = preview.getContext().getString(R.string.receipt_pages_recognition_manual_fallback);
            }
            byte[] fullImage = jpeg;
            String result = code;
            String message = failure;
            List<float[]> detections = boxes;
            main.post(() -> complete(frame, mode, identifying, request, token, placement,
                    fullImage, result, message, detections, snapshot, weightAtRequest));
        });
    }

    private void complete(CameraFrame frame, Mode mode, boolean identifying, long request, long token,
                          long placement, byte[] image, String code, String failure, List<float[]> boxes,
                          ScaleReading snapshot, BigDecimal weightAtRequest) {
        working = false;
        if (closed) return;
        if (request != requestGeneration) {
            if (manualPending) {
                manualPending = false;
                manual();
            }
            return;
        }
        long now = SystemClock.elapsedRealtime();
        if (!listener.ready()) {
            pauseRecognition();
            return;
        }
        if (placement != cycle.generation()) return;
        if (!camera.isCurrent(frame) || !fresh(latest, now) || now - frame.getCapturedAt() >= 5000) {
            matches.reset();
            if (!cycle.isLocked()) clearBoxes();
            return;
        }
        matches.expire(now);
        if (mode != Mode.AUTOMATIC) {
            if (weightAtRequest != null && matches.hasFreshWeight(now)
                    && WeighingCycle.weightChanged(weightAtRequest, weight.kg)) {
                listener.error(preview.getContext().getString(R.string.receipt_pages_weight_changed));
                return;
            }
            if (image == null) {
                listener.error(preview.getContext().getString(R.string.receipt_pages_material_photo_failed));
                return;
            }
            cycle.lock();
            publishDetection(boxes, frame, now);
            listener.recognized(boxes, frame, code);
            showWeightStatus(now);
            if (!failure.isEmpty()) listener.error(failure);
            listener.captured(image, code, token == matches.generation() ? snapshot : null, mode);
            return;
        }
        if (cycle.isLocked() || token != matches.generation()) return;
        publishDetection(boxes, frame, now);
        if (!failure.isEmpty() || boxes.size() != 1) {
            matches.reset();
            if (identifying)
                updateStatus(preview.getContext().getString(R.string.receipt_pages_material_not_detected), true);
            return;
        }
        if (!identifying) return;
        boolean confirmed = matches.accept(code, frame.getCapturedAt(), token, placement, now);
        if (matches.count() == 0) return;
        listener.recognized(boxes, frame, code);
        updateStatus(preview.getContext().getString(R.string.receipt_pages_recognition_confirmation, matches.count(), matches.requiredMatches()), false);
        if (confirmed) {
            cycle.lock();
            matches.reset();
            showWeightStatus(now);
            listener.captured(image, code, weight, Mode.AUTOMATIC);
        }
    }

    private void publishDetection(List<float[]> boxes, CameraFrame frame, long now) {
        listener.detected(boxes, frame);
        showingBoxes = !boxes.isEmpty();
        boxesAt = now;
    }

    private static Rect effectiveArea(CameraFrame frame) {
        int width = frame.getWidth(), height = frame.getHeight();
        Rect area = RecognizeAreaCrop.areaFor(width, height);
        if (area.width() <= 0 || area.height() <= 0
                || area.width() >= width * 0.98f && area.height() >= height * 0.98f)
            return new Rect(0, 0, width, height);
        return new Rect(area);
    }

    private static byte[] crop(byte[] jpeg, Rect area, int width, int height) {
        if (area.left == 0 && area.top == 0 && area.width() == width && area.height() == height)
            return jpeg;
        Bitmap source = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length);
        if (source == null) throw new IllegalStateException("物料照片解码失败");
        Bitmap cropped = null;
        try {
            cropped = Bitmap.createBitmap(source, area.left, area.top, area.width(), area.height());
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            if (!cropped.compress(Bitmap.CompressFormat.JPEG, 95, bytes))
                throw new IllegalStateException("物料区域编码失败");
            return bytes.toByteArray();
        } finally {
            if (cropped != null && cropped != source) cropped.recycle();
            source.recycle();
        }
    }

    private static List<float[]> restore(List<float[]> boxes, Rect crop, int width, int height) {
        List<float[]> restored = new ArrayList<>(boxes.size());
        for (float[] box : boxes)
            restored.add(new float[]{(crop.left + box[0] * crop.width()) / width,
                    (crop.top + box[1] * crop.height()) / height,
                    box[2] * crop.width() / width, box[3] * crop.height() / height});
        return restored;
    }

    private void clearBoxes() {
        listener.detected(Collections.emptyList(), null);
        showingBoxes = false;
    }

    @Override
    public void close() {
        closed = true;
        ++requestGeneration;
        matches.reset();
        main.removeCallbacks(tick);
        latest = null;
        clearBoxes();
        camera.removeListener(id);
        camera.unbind(preview);
    }
}
