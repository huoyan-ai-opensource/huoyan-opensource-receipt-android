package cc.huoyan.receipt.ui;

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
import java.util.function.Supplier;

import cc.huoyan.receipt.R;
import cc.huoyan.receipt.ReceiptApplication;
import cc.huoyan.receipt.device.camera.AutoFitTextureView;
import cc.huoyan.receipt.device.camera.CameraController;
import cc.huoyan.receipt.device.camera.CameraFrame;
import cc.huoyan.receipt.device.camera.MaterialRgbFrame;
import cc.huoyan.receipt.device.camera.RecognizeAreaCrop;
import cc.huoyan.receipt.device.scale.ScaleReading;
import cc.huoyan.receipt.domain.StableMaterialMatch;
import cc.huoyan.receipt.domain.WeighingCycle;
import cc.huoyan.receipt.sdk.ReceiptSdk;
import cc.huoyan.receipt.sdk.client.HuoyanReceiptClient;

/**
 * 自动收菜等待稳定正重量；主动重新识别独立确认物料，重量有效时才附带秤快照。
 */
final class ReceiptLiveCapture implements AutoCloseable, CameraController.FrameListener {
    enum Mode {
        AUTOMATIC, RETRY, MANUAL
    }

    interface Listener {
        boolean ready();

        default void refreshWeight() {
        }

        void error(String text);

        void captured(byte[] jpeg, String code, ScaleReading weight, Mode mode);

        default void capturedBatch(byte[] jpeg, List<MaterialRecognition> results, ScaleReading weight, Mode mode) {
            captured(jpeg, results.isEmpty() ? "" : results.get(0).code, weight, mode);
        }

        default void capturedManual(byte[] jpeg, ScaleReading weight, String plannedId) {
            capturedBatch(jpeg, Collections.emptyList(), weight, Mode.MANUAL);
        }

        default void detected(List<float[]> boxes, CameraFrame frame) {
        }

        default void recognized(List<float[]> boxes, CameraFrame frame, String code) {
        }

        default void recognizedBatch(List<MaterialRecognition> results, CameraFrame frame) {
            List<float[]> boxes = new ArrayList<>();
            for (MaterialRecognition item : results)
                if (item.bounds != null) boxes.add(item.bounds.clone());
            recognized(boxes, frame, results.isEmpty() ? "" : results.get(0).code);
        }

        default void status(String text, boolean error) {
        }

        default void placementChanged() {
        }

        default void previewReady() {
        }

        default void negativeWeight() {
        }
    }

    private static final long RETRY_TAP_WINDOW_MS = 600L;
    private static final long BUSY_FRAME_INTERVAL_MS = 100;
    private final CameraController camera = CameraController.getInstance();
    private final Handler main = new Handler(Looper.getMainLooper());
    private CameraController.Preview binding;
    private final AutoFitTextureView preview;
    private final Listener listener;
    private final WeighingCycle cycle;
    private final Supplier<HuoyanReceiptClient> sdkFactory;
    private final StableMaterialMatch matches;
    private volatile CameraFrame latest;
    private volatile boolean closed, working;
    private final PreviewFrameDispatch frames = new PreviewFrameDispatch(main, this::process);
    private volatile boolean recognitionPaused;
    private volatile boolean waitingForPlacement;
    private Mode activeMode;
    private boolean manualPending;
    private long lastPlacementChangedAt = -1;
    private String manualPlanId = "";
    private boolean lastReportedNegativeWeight;
    private boolean retryPending;
    private boolean negativeWeightNotified;
    private String retryCode = "";
    private int retryCount;
    private long retryLastFrameAt = -1;
    private long retryPlacement = -1;
    private ScaleReading weight;
    private long lastDispatchedAt = -1;
    private volatile long requestGeneration;
    private long retryAt = -1;
    private long boxesAt;
    private boolean showingBoxes;
    private String lastStatus;
    private boolean statusError;
    private final Runnable manualFrameTimeout = this::expireManualFrame;
    // 定时器仅处理相机、秤断流。下一轮检测由新帧或本轮回执触发。
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (closed) return;
            long now = SystemClock.elapsedRealtime();
            matches.expire(now);
            if (!cycle.isLocked() && !fresh(latest, now)) {
                // 断流后即使相机在同一会话恢复，旧的主动识别结果也不能参与新一轮确认。
                if (working && activeMode != Mode.MANUAL) requestGeneration++;
                matches.reset();
                resetRetryMatches();
                if (showingBoxes) clearBoxes();
                if (listener.ready() && matches.hasFreshWeight(now))
                    updateStatus(preview.getContext().getString(R.string.receipt_pages_waiting_material_camera), true);
            }
            if (!matches.hasFreshWeight(now)) showWeightStatus(now);
            main.postDelayed(this, 1000);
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
        CameraController.Profile profile = camera.profile("material", null, null);
        if (profile == null) {
            listener.error(preview.getContext().getString(R.string.receipt_pages_camera_material_missing));
            return;
        }
        binding = camera.bind(preview, profile, false, this, null, () -> {
            if (!closed) listener.previewReady();
        }, () -> {
            latest = null;
            frames.cancel();
            ++requestGeneration;
            matches.reset();
            resetRetryMatches();
            if (!closed) clearBoxes();
        });
        main.post(tick);
    }

    @Override
    public boolean wantsFrame() {
        if (closed) return false;
        // 预览仍由原生画面连续输出。忙碌时只保留近期取景，供手动拍照、断流判断和下一轮识别。
        if (!working && !waitingForPlacement && !recognitionPaused && !frames.pending())
            return true;
        CameraFrame current = latest;
        return current == null || SystemClock.elapsedRealtime() - current.getCapturedAt() >= BUSY_FRAME_INTERVAL_MS;
    }

    @Override
    public void onFrame(CameraFrame frame) {
        if (closed || !camera.isCurrent(frame)) return;
        frames.trackGap(latest, frame);
        latest = frame;
        if (!working) frames.request();
    }

    void weight(ScaleReading value, boolean isStable) {
        if (closed) return;
        // 读数提示与结算快照分别处理，点击同毫秒的负重包也不能静默吞掉。
        lastReportedNegativeWeight = value.kg.signum() < 0;
        if (value.receivedAt <= retryAt) return;
        boolean wasLocked = cycle.isLocked();
        cycle.weight(value.kg, isStable);
        weight = value;
        long now = SystemClock.elapsedRealtime();
        matches.weight(value.kg, isStable, value.receivedAt, now, cycle.generation());
        if (wasLocked && !cycle.isLocked()) {
            waitingForPlacement = false;
            lastPlacementChangedAt = value.receivedAt;
            lastDispatchedAt = Math.max(lastDispatchedAt, value.receivedAt);
            clearBoxes();
            listener.placementChanged();
        }
        if (wasLocked) {
            showWeightStatus(now);
        }
    }

    void resetScale() {
        if (closed) return;
        pauseRecognition();
        lastDispatchedAt = Math.max(lastDispatchedAt, SystemClock.elapsedRealtime());
        latest = null;
        clearBoxes();
        unavailable();
    }

    void unavailable() {
        if (closed) return;
        weight = null;
        lastReportedNegativeWeight = false;
        matches.unavailable();
        showWeightStatus(SystemClock.elapsedRealtime());
    }

    private void process() {
        if (closed) return;
        listener.refreshWeight();
        long now = SystemClock.elapsedRealtime();
        if (!listener.ready()) {
            pauseRecognition();
            if (cycle.isLocked()) showWeightStatus(now);
            return;
        }
        recognitionPaused = false;
        if (manualPending && !working) {
            CameraFrame frame = latest;
            if (frame != null && frame.getCapturedAt() > lastPlacementChangedAt)
                manual(manualPlanId);
            return;
        }
        waitingForPlacement = cycle.isLocked();
        if (waitingForPlacement) {
            showWeightStatus(now);
            return;
        }
        if (!working && showingBoxes && now - boxesAt > 1500) clearBoxes();
        matches.expire(now);
        CameraFrame frame = latest;
        if (!fresh(frame, now)) {
            matches.reset();
            resetRetryMatches();
            clearBoxes();
            if (matches.hasFreshWeight(now))
                updateStatus(preview.getContext().getString(R.string.receipt_pages_waiting_material_camera), true);
            else showWeightStatus(now);
            return;
        }
        if (!retryPending && matches.count() == 0 && (!preview.getContext().getString(R.string.receipt_pages_material_not_detected).equals(lastStatus) || !matches.settled(now)))
            showWeightStatus(now);
        if (working) return;
        if (frame.getCapturedAt() <= lastDispatchedAt) return;
        if (frames.interruptedSince(lastDispatchedAt)) {
            matches.reset();
            resetRetryMatches();
            if (showingBoxes) clearBoxes();
        }
        lastDispatchedAt = frame.getCapturedAt();
        if (retryPending) {
            if (!negativeWeightNotified && lastReportedNegativeWeight) {
                negativeWeightNotified = true;
                listener.negativeWeight();
            }
            recognize(frame, Mode.RETRY, true);
            return;
        }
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
        main.removeCallbacks(manualFrameTimeout);
        retryPending = false;
        resetRetryMatches();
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
        listener.refreshWeight();
        long now = SystemClock.elapsedRealtime();
        // 连续点击只开启一次，不能不断清空新一轮的连续确认。
        if (retryAt >= 0 && now - retryAt < RETRY_TAP_WINDOW_MS) return;
        retryAt = now;
        lastPlacementChangedAt = now;
        lastDispatchedAt = Math.max(lastDispatchedAt, now);
        recognitionPaused = false;
        requestGeneration++;
        retryPending = true;
        negativeWeightNotified = false;
        resetRetryMatches();
        cycle.restart();
        waitingForPlacement = false;
        matches.restart();
        clearBoxes();
        listener.placementChanged();
        showWeightStatus(now);
    }

    void manual() {
        manual("");
    }

    void manual(String plannedId) {
        if (closed || !listener.ready()) return;
        if (working && activeMode == Mode.MANUAL) return;
        listener.refreshWeight();
        // 计划行只随这次手工拍摄传递，自动回执和下一次普通录入不会复用它。
        manualPlanId = plannedId;
        recognitionPaused = false;
        retryPending = false;
        resetRetryMatches();
        matches.reset();
        ++requestGeneration;
        if (working) {
            // 先废弃在途的自动回执，结束后只执行最近一次人工操作。
            manualPending = true;
            return;
        }
        manualPending = false;
        main.removeCallbacks(manualFrameTimeout);
        CameraFrame frame = latest;
        if (!fresh(frame, SystemClock.elapsedRealtime())) {
            listener.error(preview.getContext().getString(R.string.receipt_pages_camera_frame_check));
            return;
        }
        // 刚移盘时相机缓存可能仍是上一盘，等待第一张新帧，不能取旧图作为新凭证。
        if (frame.getCapturedAt() <= lastPlacementChangedAt) {
            manualPending = true;
            main.postDelayed(manualFrameTimeout, 1000);
            return;
        }
        recognize(frame, Mode.MANUAL, false);
    }

    private void expireManualFrame() {
        if (closed || !manualPending) return;
        manualPending = false;
        if (listener.ready())
            listener.error(preview.getContext().getString(R.string.receipt_pages_camera_frame_check));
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
            if (closed || request != requestGeneration || !fresh(frame, SystemClock.elapsedRealtime())) {
                main.post(() -> {
                    working = false;
                    if (closed) return;
                    if (manualPending) {
                        manualPending = false;
                        manual(manualPlanId);
                    } else if (mode == Mode.MANUAL && request == requestGeneration)
                        listener.error(preview.getContext().getString(R.string.receipt_pages_camera_frame_check));
                    if (!working && latest != frame) frames.request();
                });
                return;
            }
            byte[] jpeg = null;
            String failure = "";
            List<float[]> boxes = Collections.emptyList();
            List<MaterialRecognition> results = new ArrayList<>();
            try {
                if (mode != Mode.MANUAL) {
                    try (HuoyanReceiptClient sdk = sdkFactory.get()) {
                        int width = frame.getWidth(), height = frame.getHeight();
                        Rect crop = effectiveArea(width, height);
                        MaterialRgbFrame image = null;
                        byte[] encoded = null;
                        List<float[]> detected;
                        if (sdk.usesAidl()) {
                            image = MaterialRgbFrame.fromCamera(frame).crop(crop);
                            detected = checkedBoxes(sdk.detectRgb(image.pixels, image.width, image.height));
                        } else {
                            crop = frame.jpegArea(crop);
                            encoded = frame.jpeg(crop);
                            detected = checkedBoxes(sdk.detect(encoded, crop.width(), crop.height()));
                        }
                        boxes = restore(detected, crop, width, height);
                        if (identifying)
                            for (int index = 0; index < detected.size(); index++) {
                                if (closed || request != requestGeneration || !camera.isCurrent(frame)
                                        || frames.interruptedSince(frame.getCapturedAt())) break;
                                Rect region = detected.size() == 1 ? null
                                        : pixelBounds(detected.get(index), crop.width(), crop.height());
                                String recognition;
                                if (image != null) {
                                    MaterialRgbFrame instance = region == null ? image : image.crop(region);
                                    recognition = sdk.recognizeRgb(instance.pixels, instance.width, instance.height);
                                } else {
                                    if (region != null) region.offset(crop.left, crop.top);
                                    recognition = sdk.recognize(region == null ? encoded
                                            : frame.jpeg(frame.jpegArea(region)));
                                }
                                results.add(new MaterialRecognition(recognition, boxes.get(index)));
                            }
                    }
                }
            } catch (Exception e) {
                failure = preview.getContext().getString(R.string.receipt_pages_recognition_manual_fallback);
            }
            // 仅有可能提交明细的帧才编码凭证，画框预览帧只转换 RGB。
            if (!closed && request == requestGeneration
                    && (mode == Mode.MANUAL || (failure.isEmpty() && identifying && !results.isEmpty()))) {
                try {
                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    if (!new YuvImage(frame.getNv(), ImageFormat.NV21, frame.getWidth(), frame.getHeight(), null)
                            .compressToJpeg(new Rect(0, 0, frame.getWidth(), frame.getHeight()), 95, out))
                        throw new IllegalStateException(ReceiptText.get(R.string.receipt_runtime_could_not_encode_the_material_photo));
                    jpeg = out.toByteArray();
                } catch (Exception e) {
                    failure = preview.getContext().getString(R.string.receipt_pages_recognition_manual_fallback);
                }
            }
            byte[] fullImage = jpeg;
            String message = failure;
            List<float[]> detections = boxes;
            List<MaterialRecognition> recognized = Collections.unmodifiableList(results);
            main.post(() -> {
                complete(frame, mode, identifying, request, token, placement,
                        fullImage, recognized, message, detections, snapshot, weightAtRequest);
                if (!closed && !working && latest != frame) frames.request();
            });
        });
    }

    private void complete(CameraFrame frame, Mode mode, boolean identifying, long request, long token,
                          long placement, byte[] image, List<MaterialRecognition> results, String failure, List<float[]> boxes,
                          ScaleReading snapshot, BigDecimal weightAtRequest) {
        working = false;
        if (closed) return;
        // 先处理本次拍照期间的失稳、移盘或毛净切换，再检查采集代次和称重快照。
        listener.refreshWeight();
        if (request != requestGeneration) {
            if (manualPending) {
                manualPending = false;
                manual(manualPlanId);
            }
            return;
        }
        long now = SystemClock.elapsedRealtime();
        if (!listener.ready()) {
            pauseRecognition();
            return;
        }
        if (placement != cycle.generation()) {
            resetRetryMatches();
            return;
        }
        if (!camera.isCurrent(frame) || !fresh(latest, now) || now - frame.getCapturedAt() >= 5000
                || frames.interruptedSince(frame.getCapturedAt())) {
            matches.reset();
            resetRetryMatches();
            if (!cycle.isLocked()) clearBoxes();
            return;
        }
        matches.expire(now);
        if (mode == Mode.MANUAL) {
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
            listener.recognizedBatch(results, frame);
            showWeightStatus(now);
            if (!failure.isEmpty()) listener.error(failure);
            listener.capturedManual(image, token == matches.generation() ? snapshot : null, manualPlanId);
            return;
        }
        if (mode == Mode.RETRY) {
            if (!retryPending || cycle.isLocked()) return;
            publishDetection(boxes, frame, now);
            if (!failure.isEmpty() || boxes.isEmpty() || results.size() != boxes.size()) {
                resetRetryMatches();
                updateStatus(preview.getContext().getString(R.string.receipt_pages_material_not_detected), true);
                return;
            }
            String signature = batchSignature(results);
            if (signature.isEmpty()) {
                resetRetryMatches();
                return;
            }
            if (frame.getCapturedAt() <= retryAt || frame.getCapturedAt() <= retryLastFrameAt)
                return;
            retryLastFrameAt = frame.getCapturedAt();
            if (placement != retryPlacement || !signature.equals(retryCode)) {
                retryPlacement = placement;
                retryCode = signature;
                retryCount = 0;
            }
            retryCount = Math.min(matches.requiredMatches(), retryCount + 1);
            listener.recognizedBatch(results, frame);
            updateStatus(preview.getContext().getString(R.string.receipt_pages_recognition_confirmation,
                    retryCount, matches.requiredMatches()), false);
            if (retryCount == matches.requiredMatches()) {
                // 主动识物不以秤状态阻断，但不能把负重、失稳或在途变化后的重量用于结算。
                ScaleReading capturedWeight = token == matches.generation() ? snapshot : null;
                retryPending = false;
                resetRetryMatches();
                cycle.lock();
                matches.reset();
                showWeightStatus(now);
                listener.capturedBatch(image, results, capturedWeight, Mode.RETRY);
            }
            return;
        }
        if (cycle.isLocked() || token != matches.generation()) return;
        publishDetection(boxes, frame, now);
        if (!failure.isEmpty() || boxes.isEmpty()) {
            matches.reset();
            if (identifying)
                updateStatus(preview.getContext().getString(R.string.receipt_pages_material_not_detected), true);
            return;
        }
        if (!identifying) return;
        if (results.size() != boxes.size()) {
            matches.reset();
            return;
        }
        boolean confirmed = matches.accept(batchSignature(results), frame.getCapturedAt(), token, placement, now);
        if (matches.count() == 0) return;
        listener.recognizedBatch(results, frame);
        updateStatus(preview.getContext().getString(R.string.receipt_pages_recognition_confirmation, matches.count(), matches.requiredMatches()), false);
        if (confirmed) {
            cycle.lock();
            matches.reset();
            showWeightStatus(now);
            listener.capturedBatch(image, results, snapshot, Mode.AUTOMATIC);
        }
    }

    private void publishDetection(List<float[]> boxes, CameraFrame frame, long now) {
        listener.detected(boxes, frame);
        showingBoxes = !boxes.isEmpty();
        boxesAt = now;
    }

    private void resetRetryMatches() {
        retryCode = "";
        retryCount = 0;
        retryLastFrameAt = -1;
        retryPlacement = -1;
    }

    private static String batchSignature(List<MaterialRecognition> results) {
        List<String> codes = new ArrayList<>();
        for (MaterialRecognition result : results) {
            if (result.code.isEmpty()) return "";
            codes.add(result.code);
        }
        Collections.sort(codes);
        StringBuilder signature = new StringBuilder();
        // 分类和件数都参与连续确认，检测框返回顺序变化不影响累计。
        for (String code : codes)
            signature.append(code.length()).append(':').append(code).append(';');
        return signature.toString();
    }

    private static List<float[]> checkedBoxes(List<float[]> detected) {
        if (detected == null)
            throw new IllegalStateException(ReceiptText.get(R.string.receipt_runtime_the_material_detection_response_is_invalid));
        List<float[]> checked = new ArrayList<>();
        for (float[] box : detected) {
            if (box == null || box.length < 4)
                throw new IllegalStateException(ReceiptText.get(R.string.receipt_runtime_the_material_detection_box_is_invalid));
            for (int index = 0; index < 4; index++)
                if (Float.isNaN(box[index]) || Float.isInfinite(box[index]))
                    throw new IllegalStateException(ReceiptText.get(R.string.receipt_runtime_the_material_detection_box_is_invalid));
            if (box[2] <= 0 || box[3] <= 0)
                throw new IllegalStateException(ReceiptText.get(R.string.receipt_runtime_the_material_detection_box_is_invalid));
            float left = Math.max(0, box[0]), top = Math.max(0, box[1]);
            float right = Math.min(1, box[0] + box[2]), bottom = Math.min(1, box[1] + box[3]);
            if (left >= right || top >= bottom)
                throw new IllegalStateException(ReceiptText.get(R.string.receipt_runtime_the_material_detection_box_is_outside_the_image));
            checked.add(new float[]{left, top, right - left, bottom - top});
        }
        return checked;
    }

    private static Rect pixelBounds(float[] box, int width, int height) {
        int left = Math.max(0, Math.min(width - 1, (int) Math.floor(box[0] * width)));
        int top = Math.max(0, Math.min(height - 1, (int) Math.floor(box[1] * height)));
        int right = Math.max(left + 1, Math.min(width, (int) Math.ceil((box[0] + box[2]) * width)));
        int bottom = Math.max(top + 1, Math.min(height, (int) Math.ceil((box[1] + box[3]) * height)));
        return new Rect(left, top, right, bottom);
    }

    private static Rect effectiveArea(int width, int height) {
        Rect area = RecognizeAreaCrop.areaFor(width, height);
        if (area.width() <= 0 || area.height() <= 0
                || area.width() >= width * 0.98f && area.height() >= height * 0.98f)
            return new Rect(0, 0, width, height);
        return new Rect(area);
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
        retryPending = false;
        resetRetryMatches();
        matches.reset();
        main.removeCallbacks(tick);
        main.removeCallbacks(manualFrameTimeout);
        frames.cancel();
        latest = null;
        clearBoxes();
        if (binding != null) binding.close();
        binding = null;
    }
}
