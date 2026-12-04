package cc.huoyan.receipt.ui;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ImageFormat;
import android.graphics.Rect;
import android.graphics.YuvImage;
import android.os.*;
import android.view.View;
import android.widget.TextView;

import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import cc.huoyan.receipt.R;
import cc.huoyan.receipt.ReceiptApplication;
import cc.huoyan.receipt.data.SPManager;
import cc.huoyan.receipt.device.camera.*;
import cc.huoyan.receipt.domain.Records.Master;
import cc.huoyan.receipt.sdk.ReceiptSdk;
import cc.huoyan.receipt.sdk.client.*;

import java.io.ByteArrayOutputStream;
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
    private final String listener = "learning-" + UUID.randomUUID();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService reader = Executors.newSingleThreadExecutor();
    private AutoFitTextureView preview;
    private LearningBoundsView bounds;
    private LearningPictureAdapter adapter;
    private volatile CameraFrame latest;
    private volatile long frameAt;
    private volatile long cameraEpoch;
    private long queryEpoch, nextDetectAt;
    private boolean resumed, loading, failed, detecting;
    private int page, pages, learnedCount;
    private String materialId, code, materialName;
    private final List<SdkLearningPage.Image> images = new ArrayList<>();
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (!resumed) return;
            // 不清空上一轮检测框：清空 + 异步重绘会造成肉眼可见的闪烁，
            // 结果回来时直接覆盖；只有检测失败或相机切换才清。
            detectPreview();
            main.postDelayed(this, 800);
        }
    };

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
        if (resumed && !camera.isCameraOpen()) startCamera();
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
                    if (reset) images.clear();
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
        byte[] image = RecognizeAreaCrop.cropJpeg(jpeg(frame));
        Bitmap source = BitmapFactory.decodeByteArray(image, 0, image.length);
        if (source == null)
            throw new IllegalStateException(ReceiptText.get(R.string.receipt_runtime_could_not_decode_the_learning_image_take_another_photo));
        try (HuoyanReceiptClient sdk = sdkFactory.get()) {
            // 重新检测点击时的同一帧，不能用仍在更新的预览框裁切另一张图。
            List<float[]> detected = sdk.detect(image, source.getWidth(), source.getHeight());
            if (detected.isEmpty())
                throw new IllegalStateException(getString(R.string.receipt_learning_crop_no_material));
            LearningBatch result = new LearningBatch(detected.size());
            for (float[] box : detected) {
                try {
                    result.uids.add(sdk.learn(selectedCode, MaterialSampleCrop.jpeg(source, box)));
                } catch (Exception failure) {
                    // 已成功的样本必须回传；失败后停止，尤其不能重放结果未知的写请求。
                    result.failure = failure;
                    break;
                }
            }
            return result;
        } finally {
            source.recycle();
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

    private static byte[] jpeg(CameraFrame frame) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        if (!new YuvImage(frame.getNv(), ImageFormat.NV21, frame.getWidth(), frame.getHeight(), null)
                .compressToJpeg(new Rect(0, 0, frame.getWidth(), frame.getHeight()), 95, bytes))
            throw new IllegalStateException(ReceiptText.get(R.string.receipt_runtime_could_not_encode_the_camera_image));
        return bytes.toByteArray();
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.CAMERA}, 71);
        else startCamera();
        main.post(tick);
    }

    private void startCamera() {
        if (busy || !resumed) return;
        long token = ++cameraEpoch;
        latest = null;
        SPManager sp = SPManager.getInstance();
        camera.stopCamera();
        String type = sp.getString("material_camera_type", CameraController.UVC);
        camera.selectType(type);
        String id = sp.getString("material_camera_id", "");
        if (id.isEmpty()) {
            List<CameraDeviceInfo> devices = camera.getDevices();
            if (devices.isEmpty()) {
                error(getString(R.string.receipt_pages_camera_material_missing));
                return;
            }
            id = devices.get(0).id;
        }
        camera.selectCamera(id);
        sp.putString(CameraController.CAMERA2.equals(type) ? "camera2_resolution_" + id : "fbl_" + id,
                sp.getString("material_resolution", "1280*720"));
        sp.putInt("cameraRotation", sp.getInt("material_rotation", 0));
        camera.setMirrorEnabled(sp.getBoolean("material_mirror"));
        camera.addListener(listener, frame -> {
            if (token == cameraEpoch) {
                latest = frame;
                frameAt = SystemClock.elapsedRealtime();
            }
        });
        camera.bind(preview);
    }

    private void resumeCamera() {
        // 仅补回退到后台后释放的相机，普通学习完成及失败都沿用当前预览会话。
        if (resumed && !camera.isCameraOpen()) startCamera();
    }

    private void detectPreview() {
        CameraFrame frame = latest;
        if (busy || loading || detecting || frame == null || !camera.isCurrent(frame)
                || SystemClock.elapsedRealtime() < nextDetectAt || SystemClock.elapsedRealtime() - frameAt > 1000)
            return;
        detecting = true;
        long token = cameraEpoch, capturedAt = frameAt;
        final int frameWidth = frame.getWidth(), frameHeight = frame.getHeight();
        reader.execute(() -> {
            List<float[]> result = Collections.emptyList();
            boolean failed = false;
            android.graphics.Rect area = new android.graphics.Rect(0, 0, frameWidth, frameHeight);
            try (HuoyanReceiptClient sdk = sdkFactory.get()) {
                byte[] full = jpeg(frame);
                android.graphics.Bitmap source = android.graphics.BitmapFactory.decodeByteArray(full, 0, full.length);
                android.graphics.Bitmap cropped = source == null ? null : cc.huoyan.receipt.device.camera.RecognizeAreaCrop.crop(source);
                boolean useArea = cropped != null && cropped != source;
                if (useArea)
                    area = cc.huoyan.receipt.device.camera.RecognizeAreaCrop.areaFor(frameWidth, frameHeight);
                byte[] payload = full;
                int w = frameWidth, h = frameHeight;
                if (useArea) {
                    java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                    cropped.compress(android.graphics.Bitmap.CompressFormat.JPEG, 95, out);
                    payload = out.toByteArray();
                    w = cropped.getWidth();
                    h = cropped.getHeight();
                }
                if (cropped != null && cropped != source) cropped.recycle();
                if (source != null) source.recycle();
                result = sdk.detect(payload, w, h);
            } catch (Exception e) {
                failed = true;
            }
            // 裁剪坐标系 → 整帧归一化
            List<float[]> mapped = new java.util.ArrayList<>();
            float cw = Math.max(1, area.width()), ch = Math.max(1, area.height());
            for (float[] box : result)
                mapped.add(new float[]{
                        (area.left + box[0] * cw) / frameWidth,
                        (area.top + box[1] * ch) / frameHeight,
                        box[2] * cw / frameWidth,
                        box[3] * ch / frameHeight});
            List<float[]> boxes = mapped;
            boolean failure = failed;
            main.post(() -> {
                detecting = false;
                nextDetectAt = SystemClock.elapsedRealtime() + (failure ? 5000 : 0);
                if (!resumed || token != cameraEpoch || busy) return;
                android.graphics.RectF content = contentRect(preview, frameWidth, frameHeight);
                if (failure || SystemClock.elapsedRealtime() - capturedAt >= 1000)
                    bounds.show(Collections.emptyList(), preview, content);
                else if (camera.isCurrent(frame))
                    bounds.show(boxes, preview, content);
            });
        });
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
        main.removeCallbacks(tick);
        bounds.show(Collections.emptyList(), preview);
        camera.removeListener(listener);
        camera.unbind(preview);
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
