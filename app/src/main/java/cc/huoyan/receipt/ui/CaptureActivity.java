package cc.huoyan.receipt.ui;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.*;
import android.os.*;
import android.view.Gravity;
import android.view.View;
import android.widget.*;

import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.google.gson.Gson;

import cc.huoyan.receipt.R;
import cc.huoyan.receipt.ReceiptApplication;
import cc.huoyan.receipt.data.*;
import cc.huoyan.receipt.device.camera.*;
import cc.huoyan.receipt.domain.FaceEngine;
import cc.huoyan.receipt.domain.ConsecutiveFaceMatch;
import cc.huoyan.receipt.domain.Records.Proof;
import cc.huoyan.receipt.domain.Staff;
import cc.huoyan.receipt.domain.StaffFaceService;
import cc.huoyan.receipt.sdk.ReceiptSdk;
import cc.huoyan.receipt.sdk.client.HuoyanReceiptClient;
import cc.huoyan.receipt.sdk.client.SdkFaceIdentity;
import cc.huoyan.receipt.sdk.client.SdkLearningPage;
import cc.huoyan.receipt.sdk.client.SdkException;

/**
 * 只接收当前相机会话的新帧。保存 JPEG 后解码同一文件像素进行人脸检测、员工识别或底库注册，
 * 杜绝预览与凭证错帧。
 *
 * <p>角色：{@code face} 单据人脸凭证；{@code identify} 员工登录识别；{@code enroll} 员工底库录入；
 * 其它值按物料凭证处理。
 */
public class CaptureActivity extends ScreenActivity {
    private static final long SAMPLE_REFRESH_INTERVAL = 5000L;
    /**
     * 识别命中的员工主键。
     */
    public static final String EXTRA_STAFF_ID = "staffId";
    /**
     * 人脸学习或识别使用的员工姓名。
     */
    public static final String EXTRA_STAFF_NAME = "staffName";
    private AutoFitTextureView preview;
    private volatile CameraFrame latest;
    private String role, owner;
    private volatile long session;
    private final String listenerId = "capture-" + UUID.randomUUID();
    private final CameraController camera = CameraController.getInstance();
    private final Handler faceMain = new Handler(Looper.getMainLooper());
    private CameraFrame detectedFrame;
    private long detectedAt;
    private boolean detecting;
    private String selectedFaceCamera;
    private String selectedFaceType;
    private FaceBoundsView faceBounds;
    private LearningPictureAdapter faceSamplesAdapter;
    private long enrollmentStaffId;
    private boolean samplesRequested;
    private boolean samplesVerified;
    private volatile boolean samplesActive;
    private boolean samplesRefreshing;
    private boolean samplesRefreshPending;
    private volatile int samplesGeneration;
    private boolean restartCameraAfterWork;
    private final Runnable samplesTick = this::refreshFaceSamples;
    private long recognizedStaffId;
    private String recognizedStaffName;
    private boolean confirmingRecognition;
    private ConsecutiveFaceMatch recognitionMatches;
    private CameraFrame lastDetectionFrame;
    private String faceDiagnostic;
    private long recognitionInterruptedAt;
    private final Runnable faceTick = new Runnable() {
        @Override
        public void run() {
            if (faceBounds == null) return;
            CameraFrame live = latest;
            if ("identify".equals(role) && recognizedStaffId == 0 && live != null
                    && (!camera.isCurrent(live) || SystemClock.elapsedRealtime() - live.getCapturedAt() > 1000)) {
                recognitionInterruptedAt = SystemClock.elapsedRealtime();
                clearFace();
                recognitionPrompt(R.string.receipt_recognition_camera_stalled);
            } else if (!"identify".equals(role) && detectedAt > 0
                    && SystemClock.elapsedRealtime() - detectedAt > FACE_BOX_HOLD_MS) {
                clearFace();
            }
            detectPreviewFace();
            faceMain.postDelayed(this, 250);
        }
    };

    @Override
    protected void onCreate(Bundle state) {
        if (isFaceRole(getIntent().getStringExtra("role"))) setTheme(R.style.ReceiptFaceDialog);
        super.onCreate(state);
        recognitionMatches = new ConsecutiveFaceMatch(RecognitionSettings.faceConfirmations());
        role = getIntent().getStringExtra("role");
        owner = getIntent().getStringExtra("owner");
        if (role == null || (owner == null && !"identify".equals(role))) {
            finish();
            return;
        }
        if (isFaceRole(role)) {
            if (state != null) {
                selectedFaceType = state.getString("selectedFaceType");
                selectedFaceCamera = state.getString("selectedFaceCamera");
            }
            cc.huoyan.receipt.common.ui.SelectOptionDialog.listen(getSupportFragmentManager(), this, "faceCamera", (position, value) -> {
                if (busy) return;
                int separator = value.indexOf('\n');
                if (separator < 0) return;
                selectedFaceType = value.substring(0, separator);
                selectedFaceCamera = value.substring(separator + 1);
                clearFace();
                startCamera();
            });
            setContentView("enroll".equals(role) ? R.layout.receipt_face_enrollment : R.layout.receipt_face_capture);
            ((TextView) findViewById(R.id.faceTitle)).setText(faceTitle());
            preview = findViewById(R.id.captureSurface);
            preview.setFitInside(true);
            faceBounds = findViewById(R.id.faceBounds);
            if ("enroll".equals(role) && !setupEnrollment()) {
                finish();
                return;
            }
            findViewById(R.id.faceShutter).setOnClickListener(v -> capture());
            findViewById(R.id.faceClose).setOnClickListener(v -> onBackPressed());
            findViewById(R.id.faceSwitch).setOnClickListener(v -> switchFaceCamera());
            if ("identify".equals(role)) {
                findViewById(R.id.faceCameraName).setVisibility(View.GONE);
                recognitionPrompt(R.string.receipt_recognition_position, false);
                findViewById(R.id.faceShutter).setVisibility(View.GONE);
                ((LinearLayout) findViewById(R.id.faceActions)).setGravity(Gravity.END);
                View close = findViewById(R.id.faceClose);
                LinearLayout.LayoutParams closeParams = (LinearLayout.LayoutParams) close.getLayoutParams();
                closeParams.width = getResources().getDimensionPixelSize(R.dimen.dp_56);
                closeParams.weight = 0;
                close.setLayoutParams(closeParams);
                if (state != null) {
                    recognizedStaffId = state.getLong("recognizedStaffId");
                    recognizedStaffName = state.getString("recognizedStaffName");
                }
                getSupportFragmentManager().setFragmentResultListener(StaffRecognitionDialog.RESULT, this,
                        (key, result) -> {
                            if (result.getLong(EXTRA_STAFF_ID) != recognizedStaffId || recognizedStaffId <= 0)
                                return;
                            if ("confirm".equals(result.getString("action")))
                                confirmRecognizedStaff();
                            else retryRecognition();
                        });
            }
            return;
        }
        setContentView(R.layout.receipt_capture);
        preview = findViewById(R.id.captureSurface);
        String title = role.contains("face") ? getString(R.string.receipt_pages_capture_face) : getString(R.string.receipt_pages_capture_material);
        ((TextView) findViewById(R.id.navTitle)).setText(title);
        ((TextView) findViewById(R.id.navBack)).setText(getString(R.string.receipt_pages_back));
        findViewById(R.id.navBack).setOnClickListener(v -> onBackPressed());
        LinearLayout controls = findViewById(R.id.captureControls);
        UiKit.note(controls, role.contains("face") ? getString(R.string.receipt_pages_capture_face_hint)
                : getString(R.string.receipt_pages_capture_material_hint));
        if (!role.startsWith("preview"))
            UiKit.action(controls, getString("face".equals(role) ? R.string.receipt_pages_capture_and_detect_face : R.string.receipt_pages_capture_and_recognize), true, this::capture);
        UiKit.action(controls, getString(R.string.receipt_pages_camera_reopen), false, () -> {
            camera.unbind(preview);
            latest = null;
            camera.bind(preview);
        });
        UiKit.action(controls, getString(R.string.receipt_pages_back), false, this::onBackPressed);
    }

    /**
     * 人脸类角色共用浮层取景与单人脸预检。
     */
    private static boolean isFaceRole(String role) {
        return "face".equals(role) || "identify".equals(role) || "enroll".equals(role);
    }

    private String faceTitle() {
        if ("identify".equals(role)) return getString(R.string.receipt_pages_staff_recognition);
        if ("enroll".equals(role)) {
            String name = getIntent().getStringExtra(EXTRA_STAFF_NAME);
            return name == null || name.isEmpty() ? getString(R.string.receipt_face_learning)
                    : getString(R.string.receipt_face_learning_for, name);
        }
        return getString(R.string.receipt_pages_capture_face);
    }

    private boolean setupEnrollment() {
        try {
            enrollmentStaffId = Long.parseLong(owner);
        } catch (NumberFormatException e) {
            error(getString(R.string.receipt_pages_staff_invalid));
            return false;
        }
        if (enrollmentStaffId <= 0) {
            error(getString(R.string.receipt_pages_staff_invalid));
            return false;
        }
        RecyclerView samples = findViewById(R.id.faceSamples);
        GridLayoutManager grid = new GridLayoutManager(this, 2);
        samples.setLayoutManager(grid);
        samples.addOnLayoutChangeListener((view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            int minimum = getResources().getDimensionPixelSize(R.dimen.dp_72);
            int columns = Math.max(1, Math.min(3, (right - left) / minimum));
            if (columns != grid.getSpanCount()) grid.setSpanCount(columns);
        });
        faceSamplesAdapter = new LearningPictureAdapter(this::confirmFaceSampleRemoval, R.layout.item_face_sample);
        samples.setAdapter(faceSamplesAdapter);
        ((TextView) findViewById(R.id.faceShutter)).setText(R.string.receipt_face_learn_photo);
        return true;
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (preview == null || isFinishing()) return;
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.CAMERA}, 71);
        else if (busy) restartCameraAfterWork = true;
        else if (recognizedStaffId == 0) startCamera();
        if (faceBounds != null) {
            android.util.DisplayMetrics metrics = getResources().getDisplayMetrics();
            boolean stackedEnrollment = faceSamplesAdapter != null
                    && getResources().getConfiguration().orientation == Configuration.ORIENTATION_PORTRAIT;
            int height = faceSamplesAdapter == null ? R.dimen.dp_320
                    : stackedEnrollment ? R.dimen.dp_480 : R.dimen.dp_260;
            getWindow().setLayout(Math.min(getResources().getDimensionPixelSize(R.dimen.dp_480),
                            metrics.widthPixels - getResources().getDimensionPixelSize(R.dimen.dp_16)),
                    Math.min(getResources().getDimensionPixelSize(height),
                            metrics.heightPixels - getResources().getDimensionPixelSize(R.dimen.dp_16)));
            faceMain.removeCallbacks(faceTick);
            faceMain.post(faceTick);
        }
    }

    @Override
    protected void onPostResume() {
        super.onPostResume();
        if (!isFinishing() && faceSamplesAdapter != null) {
            samplesActive = true;
            refreshFaceSamples();
        }
        if (!isFinishing() && recognizedStaffId > 0 && !confirmingRecognition
                && getSupportFragmentManager().findFragmentByTag("staff-recognition") == null) {
            StaffRecognitionDialog.create(recognizedStaffId, recognizedStaffName)
                    .show(getSupportFragmentManager(), "staff-recognition");
        }
    }

    private void startCamera() {
        if (busy || recognizedStaffId > 0) return;
        session++;
        lastDetectionFrame = null;
        recognitionInterruptedAt = 0;
        clearFace();
        if ("identify".equals(role))
            recognitionPrompt(R.string.receipt_recognition_position, false);
        latest = null;
        SPManager sp = SPManager.getInstance();
        String r = isFaceRole(role) ? "face" : "material";
        camera.stopCamera();
        String type = sp.getString(r + "_camera_type", CameraController.UVC), id = sp.getString(r + "_camera_id", "");
        if (faceBounds != null && selectedFaceType != null) type = selectedFaceType;
        if (faceBounds != null && selectedFaceCamera != null) id = selectedFaceCamera;
        camera.selectType(type);
        java.util.List<CameraDeviceInfo> devices = camera.getDevices();
        if (faceBounds != null) {
            selectedFaceType = type;
            ((TextView) findViewById(R.id.faceCameraName)).setText(getString(R.string.receipt_pages_camera_disconnected));
        }
        // 自动选择也按当前角色重新解析，不能沿用上一角色的全局设备或写入空 ID 的分辨率。
        if (id.isEmpty()) {
            if (devices.isEmpty()) {
                if ("identify".equals(role))
                    recognitionPrompt(R.string.receipt_recognition_camera_unavailable);
                else if (faceBounds != null)
                    ((TextView) findViewById(R.id.faceStatus)).setText(getString(R.string.receipt_pages_camera_switch_missing));
                else error(getString(R.string.receipt_pages_camera_role_missing));
                return;
            }
            id = devices.get(0).id;
        }
        camera.selectCamera(id);
        if (faceBounds != null) {
            selectedFaceCamera = id;
            String name = id;
            for (CameraDeviceInfo device : devices)
                if (device.id.equals(id)) name = device.label;
            ((TextView) findViewById(R.id.faceCameraName)).setText(getString(R.string.receipt_pages_camera_current_prefix)
                    + (CameraController.UVC.equals(type) ? getString(R.string.receipt_pages_camera_usb_prefix) : getString(R.string.receipt_pages_camera_builtin_prefix)) + ReceiptText.message(this, name));
        }
        sp.putString(CameraController.CAMERA2.equals(type) ? "camera2_resolution_" + id : "fbl_" + id, sp.getString(r + "_resolution", "1280*720"));
        sp.putInt("cameraRotation", sp.getInt(r + "_rotation", 0));
        camera.setMirrorEnabled(sp.getBoolean(r + "_mirror"));
        long active = session;
        camera.addListener(listenerId, frame -> {
            if (active == session) {
                latest = frame;
            }
        });
        if ("identify".equals(role)) {
            camera.bind(preview, message -> {
                if (active != session || isFinishing() || recognizedStaffId > 0) return;
                clearFace();
                latest = null;
                android.util.Log.w("ReceiptFace", "人脸相机不可用：" + message);
                recognitionPrompt(R.string.receipt_recognition_camera_unavailable);
            });
        } else camera.bind(preview);
        if (faceBounds != null) {
            faceMain.removeCallbacks(faceTick);
            faceMain.post(faceTick);
        }
    }

    private void capture() {
        if ("identify".equals(role) || busy || (faceSamplesAdapter != null && !samplesVerified))
            return;
        boolean face = isFaceRole(role);
        CameraFrame frame = face ? detectedFrame : latest;
        if (face && (frame == null || SystemClock.elapsedRealtime() - detectedAt > 1000)) {
            clearFace();
            return;
        }
        if (frame == null || !camera.isCurrent(frame) || SystemClock.elapsedRealtime() - frame.getCapturedAt() > 1000) {
            error(getString(R.string.receipt_pages_camera_frame_missing));
            return;
        }
        long token = session;
        // 学习已持有独立只读帧，预览继续出帧不会改变本次登记图片。
        if (!"enroll".equals(role)) camera.pausePreview();
        if (faceBounds != null) clearFace();
        latest = null;
        if ("enroll".equals(role)) {
            enroll(frame, token);
            return;
        }
        task("face".equals(role) ? getString(R.string.receipt_pages_capture_face_saving) : getString(R.string.receipt_pages_capture_material_saving), () -> {
            byte[] jpeg = jpeg(frame);
            EvidenceFiles files = ReceiptApplication.getInstance().store.evidence;
            Proof p = files.write(owner, jpeg);
            if ("face".equals(role)) {
                try (HuoyanReceiptClient sdk = ReceiptSdk.open()) {
                    Bitmap bitmap = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length);
                    if (bitmap == null)
                        throw new IllegalStateException(ReceiptText.get(R.string.receipt_runtime_could_not_decode_the_face_evidence_photo));
                    try {
                        int w = bitmap.getWidth(), h = bitmap.getHeight();
                        sdk.detectSingleFace(rgb(bitmap), w, h);
                    } finally {
                        bitmap.recycle();
                    }
                }
                p.singleFace = true;
                p.detectionSession = p.requestId;
            } else {
                p.recognitionAttempted = true;
                try (HuoyanReceiptClient sdk = ReceiptSdk.open()) {
                    p.recognizedCode = sdk.recognize(cc.huoyan.receipt.device.camera.RecognizeAreaCrop.cropJpeg(jpeg));
                    p.recognitionNote = "SDK 识别编码：" + p.recognizedCode;
                } catch (Exception e) {
                    p.recognitionNote = "识别未确认：" + e.getMessage() + "；请人工选择并确认物料";
                }
            }
            files.validate(owner, p);
            return p;
        }, proof -> {
            if (token != session) {
                error(getString(R.string.receipt_pages_capture_session_changed));
                startCamera();
                return;
            }
            setResult(RESULT_OK, new Intent().putExtra("proof", new Gson().toJson(proof)).putExtra("role", role).putExtra("owner", owner));
            finish();
        });
    }

    /**
     * 连续匹配同一在职员工达到设置次数后暂停扫描，只有确认才向收菜入口回传身份。
     */
    private void showRecognition(Staff staff) {
        if (staff == null || !staff.active || recognizedStaffId != 0 || isFinishing()
                || getSupportFragmentManager().isStateSaved()) return;
        recognizedStaffId = staff.id;
        recognizedStaffName = staff.name;
        faceMain.removeCallbacks(faceTick);
        camera.pausePreview();
        latest = null;
        detectedFrame = null;
        StaffRecognitionDialog.create(staff.id, staff.name)
                .show(getSupportFragmentManager(), "staff-recognition");
    }

    private void retryRecognition() {
        recognizedStaffId = 0;
        recognizedStaffName = null;
        confirmingRecognition = false;
        clearFace();
        recognitionPrompt(R.string.receipt_recognition_position, false);
        if (!isFinishing() && getLifecycle().getCurrentState().isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED))
            startCamera();
    }

    private void confirmRecognizedStaff() {
        if (confirmingRecognition || recognizedStaffId <= 0) return;
        confirmingRecognition = true;
        long staffId = recognizedStaffId, token = session;
        ReceiptApplication.getInstance().worker.execute(() -> {
            Staff staff = null;
            try {
                staff = ReceiptApplication.getInstance().store.staff(staffId);
            } catch (RuntimeException ignored) {
                // 档案读取失败同样不能放行，回到实时识别。
            }
            Staff result = staff;
            faceMain.post(() -> {
                if (token != session || isFinishing() || isDestroyed()) return;
                confirmingRecognition = false;
                if (result == null || !result.active) {
                    retryRecognition();
                    recognitionPrompt(R.string.receipt_recognition_inactive);
                    return;
                }
                setResult(RESULT_OK, new Intent().putExtra(EXTRA_STAFF_ID, result.id)
                        .putExtra(EXTRA_STAFF_NAME, result.name).putExtra("role", role));
                finish();
            });
        });
    }

    private void enroll(CameraFrame frame, long token) {
        ++samplesGeneration;
        samplesVerified = false;
        task(getString(R.string.receipt_face_learning), () -> {
            byte[] jpeg = jpeg(frame);
            Bitmap bitmap = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length);
            if (bitmap == null)
                throw new IllegalStateException(ReceiptText.get(R.string.receipt_runtime_could_not_decode_the_face_image));
            try {
                byte[] pixels = rgb(bitmap);
                int width = bitmap.getWidth(), height = bitmap.getHeight();
                requireEnrollmentSession(token);
                // 复检和登记使用同一帧，切相机或退到后台后不得再提交。
                try (HuoyanReceiptClient sdk = ReceiptSdk.open()) {
                    sdk.detectSingleFace(pixels, width, height);
                }
                requireEnrollmentSession(token);
                return ReceiptApplication.getInstance().staffFaces.enroll(enrollmentStaffId, pixels, width, height);
            } finally {
                bitmap.recycle();
            }
        }, staff -> {
            setResult(RESULT_OK, new Intent().putExtra(EXTRA_STAFF_ID, staff.id)
                    .putExtra(EXTRA_STAFF_NAME, staff.name).putExtra("role", role));
            faceSamplesAdapter.markCaptured(staff.faceUid);
            success(getString(R.string.receipt_face_learned));
            resumeEnrollmentCamera();
            refreshFaceSamples();
        });
    }

    private void requireEnrollmentSession(long token) {
        if (token != session)
            throw new IllegalStateException(getString(R.string.receipt_face_learning_expired));
    }

    private void refreshFaceSamples() {
        faceMain.removeCallbacks(samplesTick);
        if (!samplesActive || isFinishing() || isDestroyed()) return;
        if (samplesRefreshing) {
            samplesRefreshPending = true;
            return;
        }
        if (busy || getSupportFragmentManager().findFragmentByTag("confirm") != null) {
            scheduleFaceSampleRefresh(SAMPLE_REFRESH_INTERVAL);
            return;
        }
        if (!samplesRequested) showFaceSamplesPending(R.string.receipt_face_samples_loading);
        samplesRequested = true;
        samplesRefreshing = true;
        samplesRefreshPending = false;
        int generation = samplesGeneration;
        StaffFaceService service = ReceiptApplication.getInstance().staffFaces;
        // 样本查询会同步本地录入状态，与学习、删除共用串行线程，旧回执不得覆盖新操作。
        ReceiptApplication.getInstance().worker.execute(() -> {
            List<FaceEngine.Sample> samples = null;
            Exception failure = null;
            try {
                if (samplesActive && generation == samplesGeneration)
                    samples = service.samples(enrollmentStaffId);
            } catch (Exception error) {
                failure = error;
            }
            List<FaceEngine.Sample> result = samples;
            Exception error = failure;
            faceMain.post(() -> {
                samplesRefreshing = false;
                if (!samplesActive || isFinishing() || isDestroyed()) return;
                if (generation == samplesGeneration && !busy) {
                    if (error == null) showFaceSamples(result);
                    else {
                        samplesVerified = false;
                        clearFace();
                        if (faceSamplesAdapter.getItemCount() == 0)
                            showFaceSamplesPending(R.string.receipt_face_samples_check);
                        else ((TextView) findViewById(R.id.faceSamplesStatus))
                                .setText(R.string.receipt_face_samples_unavailable);
                    }
                }
                scheduleFaceSampleRefresh(samplesRefreshPending || generation != samplesGeneration
                        ? 0 : SAMPLE_REFRESH_INTERVAL);
            });
        });
    }

    private void scheduleFaceSampleRefresh(long delay) {
        faceMain.removeCallbacks(samplesTick);
        if (samplesActive && !isFinishing() && !isDestroyed())
            faceMain.postDelayed(samplesTick, delay);
    }

    private void confirmFaceSampleRemoval(long uid) {
        if (busy || !samplesVerified) return;
        confirm(getString(R.string.receipt_face_sample_delete), getString(R.string.receipt_face_sample_delete_confirm), () -> {
            if (busy) return;
            ++samplesGeneration;
            showFaceSamplesPending(R.string.receipt_face_samples_loading);
            task(getString(R.string.receipt_face_sample_delete), () -> {
                StaffFaceService service = ReceiptApplication.getInstance().staffFaces;
                // 确认后重新读取该人员的实际样本，返回前台也可安全完成原单张删除。
                return service.removeSample(enrollmentStaffId, uid);
            }, samples -> {
                showFaceSamples(samples);
                refreshFaceSamples();
            });
        });
    }

    private void showFaceSamplesPending(int label) {
        samplesVerified = false;
        clearFace();
        findViewById(R.id.faceSamples).setVisibility(View.GONE);
        findViewById(R.id.faceSamplesEmpty).setVisibility(View.VISIBLE);
        boolean loading = label == R.string.receipt_face_samples_loading;
        findViewById(R.id.faceSamplesEmptyIcon).setVisibility(loading ? View.GONE : View.VISIBLE);
        ((TextView) findViewById(R.id.faceSamplesStatus)).setText(R.string.receipt_face_samples_title);
        ((TextView) findViewById(R.id.faceSamplesEmptyText)).setText(loading
                ? R.string.receipt_face_samples_loading : R.string.receipt_face_samples_unavailable);
        TextView hint = findViewById(R.id.faceSamplesEmptyHint);
        hint.setVisibility(loading ? View.GONE : View.VISIBLE);
        hint.setText(R.string.receipt_face_samples_retry_hint);
    }

    private void showFaceSamples(List<FaceEngine.Sample> samples) {
        List<SdkLearningPage.Image> images = new ArrayList<>();
        for (FaceEngine.Sample sample : samples) {
            images.add(new SdkLearningPage.Image(sample.uid, sample.imageAvailable, sample.imageUrl));
        }
        samplesVerified = true;
        faceSamplesAdapter.replace(images);
        int count = images.size();
        findViewById(R.id.faceSamples).setVisibility(count == 0 ? View.GONE : View.VISIBLE);
        findViewById(R.id.faceSamplesEmpty).setVisibility(count == 0 ? View.VISIBLE : View.GONE);
        findViewById(R.id.faceSamplesEmptyIcon).setVisibility(View.VISIBLE);
        findViewById(R.id.faceSamplesEmptyHint).setVisibility(View.VISIBLE);
        ((TextView) findViewById(R.id.faceSamplesEmptyText)).setText(R.string.receipt_face_samples_empty);
        ((TextView) findViewById(R.id.faceSamplesEmptyHint)).setText(R.string.receipt_face_samples_empty_hint);
        ((TextView) findViewById(R.id.faceSamplesStatus)).setText(count == 0
                ? getString(R.string.receipt_face_samples_title)
                : getResources().getQuantityString(R.plurals.receipt_face_sample_count, count, count));
        if (restartCameraAfterWork) resumeEnrollmentCamera();
    }

    private void resumeEnrollmentCamera() {
        latest = null;
        if (restartCameraAfterWork) {
            restartCameraAfterWork = false;
            startCamera();
        }
    }

    private byte[] jpeg(CameraFrame frame) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        if (!new YuvImage(frame.getNv(), ImageFormat.NV21, frame.getWidth(), frame.getHeight(), null)
                .compressToJpeg(new Rect(0, 0, frame.getWidth(), frame.getHeight()), 95, out))
            throw new IllegalStateException(ReceiptText.get(R.string.receipt_runtime_could_not_encode_the_camera_image));
        return out.toByteArray();
    }

    /**
     * 人脸预览检测的最长边：与 640 输入模型匹配，减少低算力设备的送检耗时。
     */
    private static final int FACE_DETECT_MAX_SIDE = 640;
    /**
     * 预览框保留窗口，避免低算力设备在下一次检测返回前清框。
     */
    private static final long FACE_BOX_HOLD_MS = 2500;

    /**
     * 缩到最长边不超过 maxSide；已足够小则原样返回，调用方按引用判断是否回收。
     */
    private static Bitmap scaleForDetect(Bitmap source, int maxSide) {
        int w = source.getWidth(), h = source.getHeight();
        int longest = Math.max(w, h);
        if (longest <= maxSide) return source;
        float scale = maxSide / (float) longest;
        return Bitmap.createScaledBitmap(source, Math.round(w * scale), Math.round(h * scale), true);
    }

    private static byte[] rgb(Bitmap bitmap) {
        int w = bitmap.getWidth(), h = bitmap.getHeight();
        int[] pixels = new int[w * h];
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h);
        byte[] rgb = new byte[w * h * 3];
        for (int i = 0, j = 0; i < pixels.length; i++) {
            int color = pixels[i];
            rgb[j++] = (byte) (color >> 16);
            rgb[j++] = (byte) (color >> 8);
            rgb[j++] = (byte) color;
        }
        return rgb;
    }

    @Override
    protected void onTaskFailure(Exception e) {
        super.onTaskFailure(e);
        if (faceSamplesAdapter != null) {
            showFaceSamplesPending(R.string.receipt_face_samples_check);
            resumeEnrollmentCamera();
            refreshFaceSamples();
            return;
        }
        if (preview != null) {
            latest = null;
            camera.resumePreview();
        }
    }

    @Override
    public void onRequestPermissionsResult(int request, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(request, permissions, grants);
        if (request == 71 && grants.length > 0 && grants[0] == PackageManager.PERMISSION_GRANTED) {
            if (busy && faceSamplesAdapter != null) restartCameraAfterWork = true;
            else startCamera();
        } else if ("identify".equals(role))
            recognitionPrompt(R.string.receipt_recognition_camera_permission);
        else error(getString(R.string.receipt_pages_camera_permission));
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        state.putString("selectedFaceType", selectedFaceType);
        state.putString("selectedFaceCamera", selectedFaceCamera);
        state.putLong("recognizedStaffId", recognizedStaffId);
        state.putString("recognizedStaffName", recognizedStaffName);
        super.onSaveInstanceState(state);
    }

    @Override
    protected void onPause() {
        samplesActive = false;
        samplesVerified = false;
        ++samplesGeneration;
        faceMain.removeCallbacks(samplesTick);
        faceMain.removeCallbacks(faceTick);
        if (faceBounds != null) clearFace();
        session++;
        confirmingRecognition = false;
        latest = null;
        camera.removeListener(listenerId);
        if (preview != null) camera.unbind(preview);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        faceMain.removeCallbacks(samplesTick);
        faceMain.removeCallbacksAndMessages(null);
        if (faceSamplesAdapter != null) faceSamplesAdapter.close();
        super.onDestroy();
    }

    private void clearFace() {
        detectedFrame = null;
        detectedAt = 0;
        recognitionMatches.reset();
        if (faceBounds == null) return;
        faceBounds.show(null, preview);
        View progress = findViewById(R.id.faceRecognitionProgress);
        if (progress != null) progress.setVisibility(View.GONE);
        findViewById(R.id.faceShutter).setEnabled(false);
        findViewById(R.id.faceShutter).setAlpha(0.4f);
    }

    private void switchFaceCamera() {
        if (busy || recognizedStaffId > 0) return;
        String currentType = camera.type();
        session++;
        clearFace();
        latest = null;
        camera.unbind(preview);
        java.util.List<String> labels = new java.util.ArrayList<>(), values = new java.util.ArrayList<>();
        for (String type : new String[]{CameraController.UVC, CameraController.CAMERA2}) {
            camera.selectType(type);
            for (CameraDeviceInfo device : camera.getDevices()) {
                labels.add((CameraController.UVC.equals(type) ? getString(R.string.receipt_pages_camera_usb_label_prefix) : getString(R.string.receipt_pages_camera_builtin_label_prefix)) + ReceiptText.message(this, device.label) + " (" + device.id + ")");
                values.add(type + "\n" + device.id);
            }
        }
        selectedFaceType = currentType;
        startCamera();
        if (values.isEmpty()) {
            camera.selectType(currentType);
            ((TextView) findViewById(R.id.faceStatus)).setText(getString(R.string.receipt_pages_camera_missing));
            return;
        }
        cc.huoyan.receipt.common.ui.SelectOptionDialog.show(getSupportFragmentManager(), "faceCamera", getString(R.string.receipt_pages_camera_select_face),
                labels, values, currentType + "\n" + selectedFaceCamera);
    }

    /**
     * 单飞检测；切换、离开页面及过期回执都不能启用拍照。
     */
    private void detectPreviewFace() {
        CameraFrame frame = latest;
        if (busy || detecting || recognizedStaffId > 0
                || getSupportFragmentManager().findFragmentByTag("selectOption") != null
                || frame == null || frame == lastDetectionFrame || !camera.isCurrent(frame)
                || SystemClock.elapsedRealtime() - frame.getCapturedAt() > 1000) return;
        detecting = true;
        lastDetectionFrame = frame;
        long token = session, capturedAt = frame.getCapturedAt();
        ReceiptApplication.getInstance().worker.execute(() -> {
            float[] bounds = null;
            String status = getString(R.string.receipt_pages_face_one_clear);
            Staff recognized = null;
            int prompt = R.string.receipt_recognition_unknown;
            try {
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                new YuvImage(frame.getNv(), ImageFormat.NV21, frame.getWidth(), frame.getHeight(), null)
                        .compressToJpeg(new Rect(0, 0, frame.getWidth(), frame.getHeight()), 95, bytes);
                byte[] jpeg = bytes.toByteArray();
                Bitmap bitmap = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length);
                if (bitmap == null)
                    throw new IllegalStateException(ReceiptText.get(R.string.receipt_runtime_could_not_decode_the_face_image));
                // 低算力设备整帧送检可能超过预览刷新窗口；只缩放预览，拍照学习仍使用原图。
                Bitmap detectBitmap = scaleForDetect(bitmap, FACE_DETECT_MAX_SIDE);
                int detectWidth = detectBitmap.getWidth(), detectHeight = detectBitmap.getHeight();
                try (HuoyanReceiptClient sdk = ReceiptSdk.open()) {
                    byte[] pixels = rgb(detectBitmap);
                    bounds = sdk.detectSingleFaceBounds(pixels, detectWidth, detectHeight);
                    status = getString(R.string.receipt_pages_face_ready);
                    if ("identify".equals(role)) {
                        // 检测和匹配使用同一帧；后台单飞处理，不用阻挡预览的拍照等待窗。
                        SdkFaceIdentity identity = sdk.faceIdentify(pixels, detectWidth, detectHeight);
                        if (identity != null && identity.isMatched() && identity.getPersonId() > 0) {
                            Staff staff = ReceiptApplication.getInstance().store.staff(identity.getPersonId());
                            if (staff != null && staff.active) recognized = staff;
                            else {
                                prompt = R.string.receipt_recognition_inactive;
                                status = getString(R.string.receipt_pages_staff_register_needed);
                            }
                        }
                    }
                    faceDiagnostic = null;
                } finally {
                    if (detectBitmap != bitmap) detectBitmap.recycle();
                    bitmap.recycle();
                }
            } catch (Exception e) {
                bounds = null;
                recognized = null;
                status = e.getMessage() == null ? getString(R.string.receipt_pages_face_detection_unavailable) : e.getMessage();
                prompt = recognitionFailurePrompt(e);
                if (prompt != R.string.receipt_recognition_position && prompt != R.string.receipt_recognition_multiple
                        && !status.equals(faceDiagnostic))
                    android.util.Log.w("ReceiptFace", "人脸预览检测未完成：" + status);
                faceDiagnostic = status;
            }
            float[] result = bounds;
            String message = bounds == null ? getString(prompt) : status;
            Staff employee = recognized;
            int resultPrompt = prompt;
            faceMain.post(() -> {
                detecting = false;
                if (token != session || isFinishing() || isDestroyed() || busy || recognizedStaffId > 0)
                    return;
                if ("identify".equals(role)) {
                    // 停帧后即使同一相机恢复供帧，停帧前的在途结果也不能混入新的一组。
                    if (capturedAt <= recognitionInterruptedAt) return;
                    // 连续识别等待真实 SDK 回执；只要同一相机仍在供新帧，就不能按推理耗时清零。
                    CameraFrame live = latest;
                    if (!camera.isCurrent(frame) || live == null || !camera.isCurrent(live)
                            || SystemClock.elapsedRealtime() - live.getCapturedAt() > 1000) {
                        clearFace();
                        recognitionPrompt(R.string.receipt_recognition_camera_stalled);
                        return;
                    }
                    applyRecognitionResult(result, employee, capturedAt, resultPrompt);
                    return;
                }
                clearFace();
                if (result != null && camera.isCurrent(frame) && SystemClock.elapsedRealtime() - capturedAt <= 1000) {
                    detectedFrame = frame;
                    detectedAt = capturedAt;
                    faceBounds.show(result, preview);
                    if (faceSamplesAdapter == null || samplesVerified) {
                        findViewById(R.id.faceShutter).setEnabled(true);
                        findViewById(R.id.faceShutter).setAlpha(1f);
                    }
                }
                ((TextView) findViewById(R.id.faceStatus)).setText(result != null
                        && faceSamplesAdapter != null && !samplesVerified
                        ? getString(R.string.receipt_face_samples_check) : message);
            });
        });
    }

    /**
     * 同一采集帧的检测框和档案结果一起交付，换人或失败立即打断连续确认。
     */
    private void applyRecognitionResult(float[] bounds, Staff staff, long capturedAt, int prompt) {
        if (bounds == null) {
            clearFace();
            recognitionPrompt(prompt);
            return;
        }
        detectedAt = capturedAt;
        boolean matched = staff != null && staff.active;
        faceBounds.show(bounds, preview, matched ? staff.name : null);
        if (!matched) {
            recognitionMatches.reset();
            recognitionPrompt(prompt);
            return;
        }
        boolean ready = recognitionMatches.accept(staff.id, capturedAt);
        TextView status = findViewById(R.id.faceRecognitionProgress);
        status.setText(getString(R.string.receipt_recognition_progress, recognitionMatches.count(),
                recognitionMatches.requiredMatches()));
        status.setTextColor(getColor(R.color.receipt_recognition_confirming));
        status.setVisibility(View.VISIBLE);
        findViewById(R.id.faceStatus).setVisibility(View.GONE);
        if (ready) showRecognition(staff);
    }

    private void recognitionPrompt(int prompt) {
        recognitionPrompt(prompt, true);
    }

    private void recognitionPrompt(int prompt, boolean warning) {
        if ("identify".equals(role)) {
            TextView progress = findViewById(R.id.faceRecognitionProgress);
            progress.setText(prompt);
            progress.setTextColor(getColor(warning ? R.color.receipt_recognition_error : R.color.white));
            progress.setVisibility(View.VISIBLE);
            findViewById(R.id.faceStatus).setVisibility(View.GONE);
            return;
        }
        TextView status = findViewById(R.id.faceStatus);
        if (status == null) return;
        status.setText(prompt);
        status.setVisibility(View.VISIBLE);
    }

    private int recognitionFailurePrompt(Exception error) {
        String message = error.getMessage() == null ? "" : error.getMessage();
        if (message.contains("未检测到人脸")) return R.string.receipt_recognition_position;
        if (message.contains("检测到多张人脸")) return R.string.receipt_recognition_multiple;
        if (message.contains("人脸坐标") || message.contains("人脸框") || message.contains("人脸结果"))
            return R.string.receipt_recognition_reposition;
        return error instanceof SdkException || message.contains("SDK") ? R.string.receipt_recognition_sdk_unavailable
                : R.string.receipt_recognition_retry_hint;
    }
}
