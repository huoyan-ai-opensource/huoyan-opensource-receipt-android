package cc.huoyan.receipt.ui;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.*;
import android.view.View;
import android.widget.TextView;

import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import cc.huoyan.receipt.R;
import cc.huoyan.receipt.ReceiptApplication;
import cc.huoyan.receipt.device.camera.*;
import cc.huoyan.receipt.domain.Records.Master;
import cc.huoyan.receipt.sdk.ReceiptSdk;
import cc.huoyan.receipt.sdk.client.*;

import java.util.*;
import java.util.concurrent.*;
import java.util.function.Supplier;

/**
 * 识物同款学习工作页；业务资料由收菜管理，样本以外部 SDK 为准。
 */
public final class MaterialLearningActivity extends ScreenActivity {
    /**
     * 隔离回归直接替换客户端来源，不改写设备的正式 SDK 连接参数。
     */
    static Supplier<HuoyanReceiptClient> sdkFactory = ReceiptSdk::open;
    private final CameraController camera = CameraController.getInstance();
    private CameraController.Preview binding;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService reader = Executors.newSingleThreadExecutor();
    private AutoFitTextureView preview;
    private LearningBoundsView bounds;
    private LearningPictureAdapter adapter;
    private volatile CameraFrame latest;
    private volatile long cameraEpoch;
    private long queryEpoch, nextDetectAt, lastDetectedAt = -1;
    private boolean resumed, loading, failed;
    private volatile boolean detecting;
    private final PreviewFrameDispatch previewFrames = new PreviewFrameDispatch(main, this::detectPreview);
    private int page, pages, learnedCount;
    private String materialId, code, materialName;
    private final List<SdkLearningPage.Image> images = new ArrayList<>();

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.receipt_material_learning);
        materialId = state == null ? getIntent().getStringExtra("materialId") : state.getString("materialId");
        learnedCount = state == null ? 0 : state.getInt("learnedCount");
        preview = findViewById(R.id.imageView);
        preview.setFitInside(true);
        bounds = findViewById(R.id.drawView);
        RecyclerView list = findViewById(R.id.picRecycler);
        GridLayoutManager grid = new GridLayoutManager(this, 3);
        list.setLayoutManager(grid);
        list.setItemAnimator(null);
        adapter = new LearningPictureAdapter(this::removeImage);
        if (state != null) adapter.restoreCaptured(state.getLongArray("captured"));
        list.setAdapter(adapter);
        list.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(RecyclerView view, int dx, int dy) {
                if (dy > 0 && grid.findLastVisibleItemPosition() >= adapter.getItemCount() - grid.getSpanCount())
                    loadImages(false);
            }
        });
        list.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            int span = Math.max(1, (r - l - list.getPaddingLeft() - list.getPaddingRight()) /
                    getResources().getDimensionPixelSize(R.dimen.dp_48));
            if (grid.getSpanCount() != span) grid.setSpanCount(span);
        });
        findViewById(R.id.quit).setOnClickListener(v -> onBackPressed());
        findViewById(R.id.learningSwitchGoods).setOnClickListener(v -> switchMaterial());
        findViewById(R.id.capture).setOnClickListener(v -> capture());
        findViewById(R.id.clearStudy).setOnClickListener(v -> forget());
        findViewById(R.id.learningMoreImages).setOnClickListener(v -> loadImages(false));
        findViewById(R.id.learningEmptyRetry).setOnClickListener(v -> {
            if (!loading) loadImages(true);
        });
        getSupportFragmentManager().setFragmentResultListener(MaterialPickerDialog.RESULT, this, (key, result) -> {
            if (!busy && "learning".equals(result.getString("purpose")))
                select(result.getString("id"));
        });
        task(getString(R.string.receipt_pages_material_read), () -> requireMaterial(materialId), material -> {
            applyMaterial(material);
            loadImages(true);
        });
    }

    private Master requireMaterial(String id) {
        Master material = ReceiptApplication.getInstance().store.master(id);
        if (material == null || !"material".equals(material.kind) || !material.enabled)
            throw new IllegalStateException(ReceiptText.get(R.string.receipt_runtime_this_material_is_missing_or_disabled_return_to_material_management));
        return material;
    }

    private void applyMaterial(Master material) {
        if (!Objects.equals(materialId, material.id)) adapter.clearCaptured();
        materialId = material.id;
        code = material.code;
        materialName = material.name;
        // Intent 只用于回传入口兼容；实际学习始终使用重新读取的已保存资料。
        getIntent().putExtra("code", code).putExtra("materialName", materialName);
        ((TextView) findViewById(R.id.selectedGoodsName)).setText(getString(R.string.receipt_learning_selected, code, materialName));
        ((TextView) findViewById(R.id.selectedGoodsName)).setContentDescription(getString(R.string.receipt_pages_material_description, materialName, code));
        images.clear();
        page = 0;
        pages = 0;
        failed = false;
        loading = false;
        queryEpoch++;
        adapter.replace(images);
        updateImages();
        if (resumed && (binding == null || binding.needsRestart())) startCamera();
    }

    private void select(String id) {
        task(getString(R.string.receipt_pages_material_switch), () -> requireMaterial(id), material -> {
            applyMaterial(material);
            loadImages(true);
        });
    }

    private void switchMaterial() {
        if (busy) return;
        task(getString(R.string.receipt_pages_materials_read), () -> {
            ArrayList<String> ids = new ArrayList<>();
            for (Master m : ReceiptApplication.getInstance().store.masters())
                if ("material".equals(m.kind) && m.enabled) ids.add(m.id);
            return ids;
        }, ids -> MaterialPickerDialog.create(getString(R.string.receipt_pages_material_switch), "learning", "", ids, materialId)
                .show(getSupportFragmentManager(), "learningMaterial"));
    }

    /**
     * 查询与写操作分代；写入开始后，旧分页不能重新盖回过期图片。
     */
    private void loadImages(boolean reset) {
        if (loading || busy || code == null) return;
        if (!reset && page >= pages && !failed) return;
        int requested = reset ? 1 : page + 1;
        String selectedCode = code;
        long token = ++queryEpoch;
        loading = true;
        failed = false;
        updateImages();
        reader.execute(() -> {
            SdkLearningPage value = null;
            Exception failure = null;
            try (HuoyanReceiptClient sdk = sdkFactory.get()) {
                value = sdk.learningImages(selectedCode, requested, 24);
            } catch (Exception e) {
                failure = e;
            }
            SdkLearningPage result = value;
            Exception error = failure;
            main.post(() -> {
                if (token != queryEpoch || isDestroyed() || isFinishing()) return;
                loading = false;
                failed = error != null;
                if (result != null) {
                    if (reset) {
                        adapter.invalidateImages();
                        images.clear();
                    }
                    Set<Long> ids = new HashSet<>();
                    for (SdkLearningPage.Image image : images) ids.add(image.uid);
                    for (SdkLearningPage.Image image : result.images)
                        if (ids.add(image.uid)) images.add(image);
                    page = result.current;
                    pages = result.pages;
                    adapter.replace(images);
                }
                updateImages();
            });
        });
    }

    private void updateImages() {
        findViewById(R.id.learningEmpty).setVisibility(images.isEmpty() ? View.VISIBLE : View.GONE);
        findViewById(R.id.learningEmptyIcon).setVisibility(loading ? View.GONE : View.VISIBLE);
        ((TextView) findViewById(R.id.learningEmptyText)).setText(loading ? R.string.receipt_learning_data_loading
                : failed ? R.string.receipt_learning_data_unavailable : R.string.receipt_learning_no_data);
        TextView description = findViewById(R.id.learningEmptyDescription);
        description.setVisibility(loading ? View.GONE : View.VISIBLE);
        description.setText(failed ? R.string.receipt_learning_data_unavailable_hint : R.string.receipt_learning_no_data_hint);
        findViewById(R.id.learningEmptyRetry).setVisibility(failed && !loading ? View.VISIBLE : View.GONE);
        TextView more = findViewById(R.id.learningMoreImages);
        more.setVisibility(!images.isEmpty() && (page < pages || failed) ? View.VISIBLE : View.GONE);
        more.setText(loading ? getString(R.string.receipt_pages_images_loading_more) : failed ? getString(R.string.receipt_pages_images_load_failed) : getString(R.string.receipt_pages_images_load_more));
        more.setEnabled(!loading && !busy);
    }

    private void invalidateQuery() {
        queryEpoch++;
        loading = false;
        bounds.show(Collections.emptyList(), preview);
    }

    private void capture() {
        if (busy || code == null) return;
        CameraFrame frame = latest;
        if (frame == null || !camera.isCurrent(frame) || SystemClock.elapsedRealtime() - frame.getCapturedAt() > 1000) {
            error(getString(R.string.receipt_pages_camera_frame_missing));
            return;
        }
        invalidateQuery();
        String id = materialId, selectedCode = code;
        // CameraFrame 独占点击时的像素；提交固定帧即可，相机继续预览，避免 USB 重开黑屏。
        task(getString(R.string.receipt_pages_learning_capture), () -> {
            Master material = requireMaterial(id);
            if (!selectedCode.equals(material.code))
                throw new IllegalStateException(ReceiptText.get(R.string.receipt_runtime_the_material_code_changed_open_learning_management_again));
            return learnSamples(frame, selectedCode);
        }, result -> {
            learnedCount += result.uids.size();
            for (long uid : result.uids) adapter.markCaptured(uid);
            if (!result.uids.isEmpty())
                setResult(RESULT_OK, new Intent().putExtra("role", "learn").putExtra("learnedCount", learnedCount));
            if (result.failure == null)
                success(getString(R.string.receipt_learning_crop_success, result.uids.size()));
            else if (result.failure instanceof SdkException && ((SdkException) result.failure).isResultUnknown())
                error(getString(R.string.receipt_learning_crop_unknown, result.uids.size(), result.total, result.uids.size() + 1));
            else
                error(getString(R.string.receipt_learning_crop_failed, result.uids.size(), result.total,
                        result.uids.size() + 1, result.failure.getMessage() == null ? getString(R.string.receipt_pages_learning_failed) : ReceiptText.message(this, result.failure.getMessage())));
            resumeCamera();
            loadImages(true);
        });
    }

    private LearningBatch learnSamples(CameraFrame frame, String selectedCode) throws Exception {
        try (HuoyanReceiptClient sdk = sdkFactory.get()) {
            boolean aidl = sdk.usesAidl();
            android.graphics.Rect area = MaterialRgbFrame.recognitionArea(frame.getWidth(), frame.getHeight());
            if (!aidl) area = frame.jpegArea(area);
            MaterialRgbFrame source = aidl ? MaterialRgbFrame.fromCamera(frame).crop(area) : null;
            // 重新检测点击时的同一帧，不能用仍在更新的预览框裁切另一张图。
            List<float[]> detected = aidl ? sdk.detectRgb(source.pixels, source.width, source.height)
                    : sdk.detect(frame.jpeg(area), area.width(), area.height());
            if (detected.isEmpty())
                throw new IllegalStateException(getString(R.string.receipt_learning_crop_no_material));
            LearningBatch result = new LearningBatch(detected.size());
            for (float[] box : detected) {
                try {
                    if (aidl) {
                        MaterialRgbFrame sample = source.sample(box);
                        result.uids.add(sdk.learnRgb(selectedCode, sample.pixels, sample.width, sample.height));
                    } else {
                        android.graphics.Rect sample = MaterialRgbFrame.sampleBounds(box, area.width(), area.height());
                        sample.offset(area.left, area.top);
                        result.uids.add(sdk.learn(selectedCode, frame.jpeg(frame.jpegArea(sample))));
                    }
                } catch (Exception failure) {
                    // 已成功的样本必须回传；失败后停止，尤其不能重放结果未知的写请求。
                    result.failure = failure;
                    break;
                }
            }
            return result;
        }
    }

    private static final class LearningBatch {
        final List<Long> uids = new ArrayList<>();
        final int total;
        Exception failure;

        LearningBatch(int total) {
            this.total = total;
        }
    }

    private void removeImage(long uid) {
        if (busy) return;
        confirm(getString(R.string.receipt_pages_learning_delete_title), getString(R.string.receipt_pages_learning_delete_confirm), () -> {
            invalidateQuery();
            task(getString(R.string.receipt_pages_learning_delete_title), () -> {
                try (HuoyanReceiptClient sdk = sdkFactory.get()) {
                    sdk.forgetImage(uid);
                }
                return true;
            }, done -> {
                images.removeIf(image -> image.uid == uid);
                adapter.unmarkCaptured(uid);
                adapter.replace(images);
                updateImages();
                success(getString(R.string.receipt_pages_learning_deleted));
                loadImages(true);
            });
        });
    }

    private void forget() {
        if (busy || code == null) return;
        String selectedCode = code;
        confirm(getString(R.string.receipt_pages_learning_forget), getString(R.string.receipt_pages_learning_forget_confirm, materialName), () -> {
            invalidateQuery();
            task(getString(R.string.receipt_pages_learning_forgetting), () -> {
                try (HuoyanReceiptClient sdk = sdkFactory.get()) {
                    sdk.forget(selectedCode);
                }
                return true;
            }, done -> {
                images.clear();
                page = pages = 0;
                adapter.clearCaptured();
                adapter.replace(images);
                updateImages();
                success(getString(R.string.receipt_pages_learning_forgotten));
                loadImages(true);
            });
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.CAMERA}, 71);
        else startCamera();
    }

    private void startCamera() {
        if (busy || !resumed) return;
        long token = ++cameraEpoch;
        previewFrames.cancel();
        lastDetectedAt = -1;
        nextDetectAt = 0;
        latest = null;
        CameraController.Profile profile = camera.profile("material", null, null);
        if (profile == null) {
            if (binding != null) binding.close();
            binding = null;
            error(getString(R.string.receipt_pages_camera_material_missing));
            return;
        }
        binding = camera.bind(preview, profile, false, frame -> {
            if (token == cameraEpoch && camera.isCurrent(frame)) {
                latest = frame;
                if (!detecting) previewFrames.request();
            }
        }, null, null, () -> {
            latest = null;
            previewFrames.cancel();
            bounds.show(Collections.emptyList(), preview);
        });
    }

    private void resumeCamera() {
        // 仅补回退到后台后释放的相机，普通学习完成及失败都沿用当前预览会话。
        if (resumed && (binding == null || binding.needsRestart())) startCamera();
    }

    private void detectPreview() {
        CameraFrame frame = latest;
        if (!resumed || isFinishing() || isDestroyed() || busy || loading || detecting
                || !camera.isCurrent(frame) || frame.getCapturedAt() <= lastDetectedAt
                || SystemClock.elapsedRealtime() < nextDetectAt
                || SystemClock.elapsedRealtime() - frame.getCapturedAt() > 1000)
            return;
        detecting = true;
        lastDetectedAt = frame.getCapturedAt();
        long token = cameraEpoch, query = queryEpoch;
        final int frameWidth = frame.getWidth(), frameHeight = frame.getHeight();
        // 样本分页仍由 reader 读取。预览和点击拍照后的复检共用串行线程，不能并发送图。
        ReceiptApplication.getInstance().worker.execute(() -> {
            if (token != cameraEpoch || !camera.isCurrent(frame)
                    || SystemClock.elapsedRealtime() - frame.getCapturedAt() > 1000) {
                main.post(() -> finishPreview(frame));
                return;
            }
            List<float[]> mapped = new ArrayList<>();
            boolean failed = false;
            try (HuoyanReceiptClient sdk = sdkFactory.get()) {
                android.graphics.Rect area = MaterialRgbFrame.recognitionArea(frameWidth, frameHeight);
                List<float[]> result;
                if (sdk.usesAidl()) {
                    MaterialRgbFrame payload = MaterialRgbFrame.fromCamera(frame).crop(area);
                    result = sdk.detectRgb(payload.pixels, payload.width, payload.height);
                } else {
                    area = frame.jpegArea(area);
                    result = sdk.detect(frame.jpeg(area), area.width(), area.height());
                }
                // 将裁剪区坐标映射回整帧，异常回执同样要释放本轮检测。
                float cw = Math.max(1, area.width()), ch = Math.max(1, area.height());
                for (float[] box : result)
                    mapped.add(new float[]{
                            (area.left + box[0] * cw) / frameWidth,
                            (area.top + box[1] * ch) / frameHeight,
                            box[2] * cw / frameWidth,
                            box[3] * ch / frameHeight});
            } catch (Exception e) {
                failed = true;
            }
            boolean failure = failed;
            main.post(() -> {
                finishPreview(frame);
                if (!resumed || token != cameraEpoch || query != queryEpoch || busy
                        || isFinishing() || isDestroyed() || !camera.isCurrent(frame)) return;
                nextDetectAt = SystemClock.elapsedRealtime() + (failure ? 5000 : 0);
                android.graphics.RectF content = contentRect(preview, frameWidth, frameHeight);
                if (failure || SystemClock.elapsedRealtime() - frame.getCapturedAt() >= 1000)
                    bounds.show(Collections.emptyList(), preview, content);
                else bounds.show(mapped, preview, content);
            });
        });
    }

    private void finishPreview(CameraFrame frame) {
        detecting = false;
        if (resumed && latest != null && latest != frame) previewFrames.request();
    }

    /**
     * 画面在预览控件内的实际矩形：等比居中，消除黑边导致的框偏移。
     */
    private android.graphics.RectF contentRect(android.view.View view, int frameWidth, int frameHeight) {
        float viewWidth = view.getWidth(), viewHeight = view.getHeight();
        if (viewWidth <= 0 || viewHeight <= 0 || frameWidth <= 0 || frameHeight <= 0)
            return new android.graphics.RectF(0, 0, viewWidth, viewHeight);
        float frameAspect = frameWidth / (float) frameHeight, viewAspect = viewWidth / viewHeight;
        float width, height;
        if (frameAspect > viewAspect) {
            width = viewWidth;
            height = viewWidth / frameAspect;
        } else {
            height = viewHeight;
            width = viewHeight * frameAspect;
        }
        return new android.graphics.RectF((viewWidth - width) / 2f, (viewHeight - height) / 2f,
                (viewWidth + width) / 2f, (viewHeight + height) / 2f);
    }

    @Override
    protected void onTaskFailure(Exception e) {
        super.onTaskFailure(e);
        resumeCamera();
        if (code != null) loadImages(true);
    }

    @Override
    public void onRequestPermissionsResult(int request, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(request, permissions, grants);
        if (request == 71 && grants.length > 0 && grants[0] == PackageManager.PERMISSION_GRANTED)
            startCamera();
        else error(getString(R.string.receipt_pages_camera_permission));
    }

    @Override
    protected void onPause() {
        resumed = false;
        cameraEpoch++;
        latest = null;
        previewFrames.cancel();
        bounds.show(Collections.emptyList(), preview);
        if (binding != null) binding.close();
        binding = null;
        super.onPause();
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        state.putString("materialId", materialId);
        state.putInt("learnedCount", learnedCount);
        state.putLongArray("captured", adapter.capturedIds());
        super.onSaveInstanceState(state);
    }

    @Override
    protected void onDestroy() {
        queryEpoch++;
        main.removeCallbacksAndMessages(null);
        reader.shutdownNow();
        adapter.close();
        super.onDestroy();
    }
}
