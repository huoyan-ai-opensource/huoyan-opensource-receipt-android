package cc.huoyan.receipt.data;

import android.Manifest;
import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.EditText;
import android.widget.TextView;

import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.InputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

import cc.huoyan.receipt.R;
import cc.huoyan.receipt.ReceiptApplication;
import cc.huoyan.receipt.common.LocalePreference;
import cc.huoyan.receipt.device.camera.CameraController;
import cc.huoyan.receipt.domain.RecognitionPolicy;
import cc.huoyan.receipt.domain.Records.Master;
import cc.huoyan.receipt.domain.Records.Proof;
import cc.huoyan.receipt.domain.Records.Purchase;
import cc.huoyan.receipt.domain.Records.PurchaseLine;
import cc.huoyan.receipt.domain.Records.Receipt;
import cc.huoyan.receipt.domain.Staff;
import cc.huoyan.receipt.ui.CaptureActivity;
import cc.huoyan.receipt.ui.FaceBoundsView;
import cc.huoyan.receipt.ui.FaceCaptureActivity;
import cc.huoyan.receipt.ui.MaintenanceActivity;
import cc.huoyan.receipt.ui.RecognitionActivity;
import cc.huoyan.receipt.ui.WorkspaceActivity;

import static org.junit.Assert.*;

/**
 * 隔离档案仅验证自动识别后的确认流程；匹配事件夹具不代表真实 SDK 推理通过。
 */
@RunWith(AndroidJUnit4.class)
public final class StaffRecognitionUiTest {
    private static final String DIALOG_TAG = "staff-recognition";
    private static final String CAMERA_ID = "receipt-recognition-ui-fixture";
    private final Instrumentation instrument = InstrumentationRegistry.getInstrumentation();

    @Test
    public void recognitionOffersCloseAndRetrySurvivesRecreationWithoutSigningIn() throws Exception {
        try (Fixture fixture = new Fixture()) {
            RecognitionActivity first = openRecognition(fixture.app);
            instrument.runOnMainSync(() -> {
                assertTrue(first.findViewById(R.id.faceActions).isShown());
                assertPrompt(first, R.string.receipt_recognition_camera_unavailable, true);
                View close = first.findViewById(R.id.faceClose);
                assertTrue(close.isShown());
                assertFalse(first.findViewById(R.id.faceShutter).isShown());
                View frame = (View) first.findViewById(R.id.captureSurface).getParent();
                ViewGroup content = (ViewGroup) frame.getParent();
                ViewGroup actions = first.findViewById(R.id.faceActions);
                assertEquals(first.getResources().getDimensionPixelSize(R.dimen.dp_56), close.getWidth());
                assertEquals(actions.getWidth() - actions.getPaddingRight(), close.getRight());
                assertEquals(content.getHeight() - content.getPaddingBottom(), actions.getBottom());
                showMatchedStaff(first, fixture.staff());
            });
            await(RecognitionActivity.class, StaffRecognitionUiTest::identityDialogReady);
            assertNull(fixture.app.recognition.session(System.currentTimeMillis()));
            // 无效相机夹具会弹出错误提示，等提示自行关闭后再做弹窗视觉验收。
            SystemClock.sleep(3600);
            screenshot("recognition-confirmation");
            instrument.runOnMainSync(() -> {
                assertIdentityDialog(first, fixture.name);
                first.recreate();
            });

            RecognitionActivity recreated = await(RecognitionActivity.class,
                    page -> page != first && identityDialogReady(page));
            instrument.runOnMainSync(() -> {
                assertIdentityDialog(recreated, fixture.name);
                resultDialog(recreated).findViewById(R.id.recognitionRetry).performClick();
            });
            await(RecognitionActivity.class, page -> page == recreated
                    && resultDialog(page) == null && pendingStaffId(page) == 0);
            assertFalse(recreated.isFinishing());
            assertNull(fixture.app.recognition.session(System.currentTimeMillis()));
            screenshot("recognition-automatic");
            instrument.runOnMainSync(() -> recreated.findViewById(R.id.faceClose).performClick());
            instrument.waitForIdleSync();
            assertTrue(recreated.isFinishing());
            assertNull("关闭识别窗口不能写入人员会话", fixture.app.recognition.session(System.currentTimeMillis()));
            instrument.startActivitySync(new Intent(fixture.app, WorkspaceActivity.class)
                    .putExtra("target", "staff").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            WorkspaceActivity personnel = await(WorkspaceActivity.class, page -> {
                View avatar = page.findViewById(R.id.staffAvatar);
                return avatar != null && avatar.getHeight() > 0;
            });
            instrument.runOnMainSync(() -> {
                ImageView avatar = personnel.findViewById(R.id.staffAvatar);
                assertTrue(avatar.isShown());
                assertEquals(avatar.getWidth(), avatar.getHeight());
                assertTrue("列表头像不能高于同排操作按钮",
                        avatar.getHeight() <= personnel.findViewById(R.id.staffLearn).getHeight());
                assertEquals(personnel.getString(R.string.receipt_staff_avatar_default),
                        avatar.getContentDescription().toString());
            });
            screenshot("staff-default-avatar");
        }
    }

    @Test
    public void faceProofBindsTheReceiverOnlyAfterEnteringReceiving() throws Exception {
        try (Fixture fixture = new Fixture()) {
            WorkspaceActivity receipt = openWorkspace(fixture, "newReceipt", "直接收菜");
            instrument.runOnMainSync(() -> assertReceiptStaff(receipt, 0, ""));
            assertTrue("打开空白单不应建档", fixture.isolated.receipts().isEmpty());
            FaceCaptureActivity capture = openProof(receipt);
            WorkspaceActivity receiving = returnFaceProof(capture, fixture);
            instrument.runOnMainSync(() -> assertReceiptStaff(receiving, fixture.staffId, fixture.name));
            assertNull("收菜确认结果只能绑定本单，不能成为其他新单的登录会话",
                    fixture.app.recognition.session(System.currentTimeMillis()));
            Receipt saved = fixture.isolated.receipt(editingReceipt(receiving).id);
            assertEquals("draft", saved.status);
            assertEquals(fixture.staffId, saved.face.recognizedStaffId);
            assertEquals(saved.staffId, saved.face.recognizedStaffId);
            fixture.isolated.evidence.validate(saved.id, saved.face);
        }
    }

    @Test
    public void newReceiptsStartUnboundAndCancellingFaceCaptureLeavesNoBlankDraft() throws Exception {
        try (Fixture fixture = new Fixture()) {
            fixture.app.recognition.identify(fixture.staffId, fixture.name, System.currentTimeMillis());
            WorkspaceActivity records = openWorkspace(fixture, "receipts", "收菜记录");
            clickText(records, "直接收菜");
            WorkspaceActivity first = awaitWorkspace("直接收菜");
            instrument.runOnMainSync(() -> assertReceiptStaff(first, 0, ""));
            String firstId = editingReceipt(first).id;
            instrument.runOnMainSync(first::onBackPressed);
            records = awaitWorkspace("收菜记录");
            assertTrue("空白单退出不能留下新单", fixture.isolated.receipts().isEmpty());

            clickText(records, "直接收菜");
            FaceCaptureActivity cancelled = openProof(awaitWorkspace("直接收菜"));
            instrument.runOnMainSync(() -> cancelled.findViewById(R.id.faceClose).performClick());
            WorkspaceActivity returned = awaitWorkspace("直接收菜");
            instrument.runOnMainSync(() -> {
                assertReceiptStaff(returned, 0, "");
                returned.onBackPressed();
            });
            records = awaitWorkspace("收菜记录");
            assertTrue("取消本次识别不能创建收菜单", fixture.isolated.receipts().isEmpty());

            clickText(records, "直接收菜");
            WorkspaceActivity next = awaitWorkspace("直接收菜");
            assertNotEquals("确认结果不能重放成上一张单", firstId, editingReceipt(next).id);
            instrument.runOnMainSync(() -> assertReceiptStaff(next, 0, ""));
        }
    }

    @Test
    public void identifiedDraftKeepsItsStaffAcrossClearedSessionRecreationAndCompletion() throws Exception {
        try (Fixture fixture = new Fixture()) {
            Receipt draft = new Receipt();
            draft.number = "SC-PER-ORDER-BOUND";
            draft.staffId = fixture.staffId;
            draft.operator = fixture.name;
            draft.face = fixture.faceProof(draft.id);
            draft.note = "已经识别的本单";
            fixture.isolated.saveDraft(draft);
            fixture.app.recognition.clear();
            WorkspaceActivity records = openWorkspace(fixture, "receipts", "收菜记录");
            clickText(records, draft.number + "  ·  草稿  ·  " + fixture.name);
            WorkspaceActivity receiving = awaitWorkspace("直接收菜");
            instrument.runOnMainSync(() -> {
                assertReceiptStaff(receiving, fixture.staffId, fixture.name);
                receiving.recreate();
            });
            WorkspaceActivity recreated = await(WorkspaceActivity.class,
                    page -> page != receiving && hasTitle(page, "直接收菜"));
            fixture.app.recognition.identify(fixture.isolated.addStaff("另一单人员"), "另一单人员", System.currentTimeMillis());
            instrument.runOnMainSync(() -> {
                assertReceiptStaff(recreated, fixture.staffId, fixture.name);
                recreated.findViewById(R.id.documentComplete).performClick();
            });
            await(WorkspaceActivity.class, page -> page == recreated
                    && page.getSupportFragmentManager().findFragmentByTag("confirm") != null);
            assertEquals("进入完成确认也应保留本单人员", fixture.staffId, editingReceipt(recreated).staffId);
            assertEquals("完成动作不应根据另一单的身份改签", fixture.name, fixture.isolated.receipt(draft.id).operator);
        }
    }

    @Test
    public void legacyDraftBindsOnceAfterParentRecreationAndPersistsTheIdentifiedStaff() throws Exception {
        try (Fixture fixture = new Fixture()) {
            Receipt legacy = new Receipt();
            legacy.number = "SC-PER-ORDER-LEGACY";
            legacy.note = "历史草稿";
            fixture.isolated.saveDraft(legacy);
            WorkspaceActivity records = openWorkspace(fixture, "receipts", "收菜记录");
            clickText(records, legacy.number + "  ·  草稿");
            FaceCaptureActivity capture = openProof(awaitWorkspace("直接收菜"));
            // 拍照页仍在前台时重建父页，回执应恢复到同一个历史草稿。
            instrument.runOnMainSync(records::recreate);
            WorkspaceActivity receiving = returnFaceProof(capture, fixture);
            assertNotSame(records, receiving);
            assertEquals(legacy.id, editingReceipt(receiving).id);
            fixture.app.worker.submit(() -> {
            }).get(15, TimeUnit.SECONDS);
            Receipt saved = fixture.isolated.receipt(legacy.id);
            assertEquals("补充身份后立即保存，不依赖再次改资料或返回", fixture.staffId, saved.staffId);
            assertEquals(fixture.name, saved.operator);
            fixture.app.recognition.clear();
            instrument.runOnMainSync(receiving::onBackPressed);
            WorkspaceActivity reopenedRecords = awaitWorkspace("收菜记录");
            clickText(reopenedRecords, legacy.number + "  ·  草稿  ·  " + fixture.name);
            WorkspaceActivity reopened = awaitWorkspace("直接收菜");
            instrument.runOnMainSync(() -> assertReceiptStaff(reopened, fixture.staffId, fixture.name));
            assertEquals("补充历史身份不能复制成新单", 1, fixture.isolated.receipts().size());
        }
    }

    @Test
    public void purchaseListAndDetailOpenUnboundReceiptsWithoutRecognition() throws Exception {
        try (Fixture fixture = new Fixture()) {
            Purchase purchase = fixture.purchase();
            WorkspaceActivity purchases = openWorkspace(fixture, "purchases", "采购单");
            instrument.runOnMainSync(() -> purchases.findViewById(R.id.purchaseReceive).performClick());
            WorkspaceActivity first = awaitWorkspace("采购收菜");
            String firstId = editingReceipt(first).id;
            assertEquals(purchase.id, editingReceipt(first).purchaseId);
            instrument.runOnMainSync(() -> assertReceiptStaff(first, 0, ""));

            fixture.app.recognition.identify(fixture.staffId, fixture.name, System.currentTimeMillis());
            WorkspaceActivity nextPurchases = openWorkspace(fixture, "purchases", "采购单");
            clickText(nextPurchases, purchase.number + "  ·  未收菜");
            WorkspaceActivity detail = await(WorkspaceActivity.class,
                    page -> hasTitle(page, "采购单") && page.findViewById(R.id.documentComplete) != null);
            instrument.runOnMainSync(() -> detail.findViewById(R.id.documentComplete).performClick());
            WorkspaceActivity second = awaitWorkspace("采购收菜");
            assertNotEquals(firstId, editingReceipt(second).id);
            assertEquals(purchase.id, editingReceipt(second).purchaseId);
            instrument.runOnMainSync(() -> assertReceiptStaff(second, 0, ""));
        }
    }

    private FaceCaptureActivity openProof(WorkspaceActivity receipt) {
        instrument.runOnMainSync(() -> receipt.findViewById(R.id.documentFace).performClick());
        return await(FaceCaptureActivity.class, page -> "face".equals(page.getIntent().getStringExtra("role")));
    }

    private WorkspaceActivity returnFaceProof(FaceCaptureActivity capture, Fixture fixture) throws Exception {
        String owner = capture.getIntent().getStringExtra("owner");
        Proof proof = fixture.faceProof(owner);
        instrument.runOnMainSync(() -> {
            capture.setResult(Activity.RESULT_OK, new Intent().putExtra("role", "face")
                    .putExtra("owner", owner).putExtra("proof", new com.google.gson.Gson().toJson(proof)));
            capture.finish();
        });
        return await(WorkspaceActivity.class, page -> hasTitle(page, "直接收菜")
                && editingReceipt(page).face != null && proof.requestId.equals(editingReceipt(page).face.requestId));
    }

    private WorkspaceActivity openWorkspace(Fixture fixture, String target, String title) {
        instrument.startActivitySync(new Intent(fixture.app, WorkspaceActivity.class)
                .putExtra("target", target)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
        return awaitWorkspace(title);
    }

    private WorkspaceActivity awaitWorkspace(String title) {
        return await(WorkspaceActivity.class, page -> hasTitle(page, title));
    }

    private static boolean hasTitle(WorkspaceActivity page, String title) {
        TextView view = page.findViewById(R.id.navTitle);
        return view != null && title.contentEquals(view.getText());
    }

    private void clickText(WorkspaceActivity page, String text) {
        await(WorkspaceActivity.class, active -> active == page && textView(page.getWindow().getDecorView(), text) != null);
        instrument.runOnMainSync(() -> {
            View target = textView(page.getWindow().getDecorView(), text);
            assertNotNull(target);
            while (!target.isClickable() && target.getParent() instanceof View)
                target = (View) target.getParent();
            assertTrue(target.isClickable());
            target.performClick();
        });
    }

    private static View textView(View root, String text) {
        if (!root.isShown()) return null;
        if (root instanceof TextView && text.contentEquals(((TextView) root).getText()))
            return root;
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int index = 0; index < group.getChildCount(); index++) {
                View found = textView(group.getChildAt(index), text);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static Receipt editingReceipt(WorkspaceActivity page) {
        try {
            Field field = WorkspaceActivity.class.getDeclaredField("editingReceipt");
            field.setAccessible(true);
            return (Receipt) field.get(page);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError("无法核对当前单据人员", error);
        }
    }

    private static void assertReceiptStaff(WorkspaceActivity page, long staffId, String name) {
        Receipt receipt = editingReceipt(page);
        assertNotNull(receipt);
        assertEquals(staffId, receipt.staffId);
        assertEquals(name, receipt.operator);
        String expected = staffId == 0 ? page.getString(R.string.receipt_ws_not_identified_identify_the_staff_member_again) : name;
        View field = textView(page.findViewById(R.id.documentOperator), expected);
        assertTrue(field instanceof EditText);
        EditText operator = (EditText) field;
        assertFalse("收菜人员只允许通过本单人脸凭证写入", operator.isEnabled());
        assertEquals(expected, operator.getText().toString());
    }

    @Test
    public void staffDeactivatedWhileConfirmationIsOpenCannotEnterReceiving() throws Exception {
        try (Fixture fixture = new Fixture()) {
            RecognitionActivity recognition = openRecognition(fixture.app);
            instrument.runOnMainSync(() -> showMatchedStaff(recognition, fixture.staff()));
            await(RecognitionActivity.class, StaffRecognitionUiTest::identityDialogReady);
            fixture.isolated.deactivateStaff(fixture.staffId);
            instrument.runOnMainSync(() ->
                    resultDialog(recognition).findViewById(R.id.recognitionConfirm).performClick());
            await(RecognitionActivity.class, page -> page == recognition
                    && resultDialog(page) == null && pendingStaffId(page) == 0);
            assertFalse(recognition.isFinishing());
            assertNull(fixture.app.recognition.session(System.currentTimeMillis()));
            assertFalse(fixture.isolated.staff(fixture.staffId).active);
        }
    }

    @Test
    public void recognitionSettingsPersistIndependentlyAndChangeTheFaceConfirmationThreshold() throws Exception {
        try (Fixture fixture = new Fixture()) {
            assertTrue(fixture.preferences.edit().remove(RecognitionSettings.FACE_CONFIRMATIONS)
                    .putString(RecognitionSettings.MATERIAL_CONFIRMATIONS, "无效配置").commit());
            MaintenanceActivity maintenance = (MaintenanceActivity) instrument.startActivitySync(
                    new Intent(fixture.app, MaintenanceActivity.class)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
            instrument.runOnMainSync(() -> maintenance.findViewById(R.id.maintenanceRecognitionSettings).performClick());
            WorkspaceActivity settings = await(WorkspaceActivity.class,
                    page -> page.findViewById(R.id.recognitionSettingsFace) != null);
            instrument.runOnMainSync(() -> {
                assertSettingCount(settings, R.id.recognitionSettingsFace, RecognitionSettings.DEFAULT_CONFIRMATIONS);
                assertSettingCount(settings, R.id.recognitionSettingsMaterial, RecognitionSettings.DEFAULT_CONFIRMATIONS);
            });
            selectConfirmationCount(settings, R.id.recognitionSettingsFace, 4);
            selectConfirmationCount(settings, R.id.recognitionSettingsMaterial, 10);
            instrument.runOnMainSync(settings::recreate);
            WorkspaceActivity reopened = await(WorkspaceActivity.class,
                    page -> page != settings && page.findViewById(R.id.recognitionSettingsFace) != null);
            instrument.runOnMainSync(() -> {
                assertSettingCount(reopened, R.id.recognitionSettingsFace, 4);
                assertSettingCount(reopened, R.id.recognitionSettingsMaterial, 10);
            });

            RecognitionActivity recognition = openRecognition(fixture.app);
            Staff staff = fixture.staff();
            instrument.runOnMainSync(() -> {
                long frameAt = SystemClock.elapsedRealtime();
                for (int count = 1; count < 4; count++) {
                    applyMatchedFrame(recognition, staff, frameAt + count);
                    assertProgress(recognition, count, 4);
                    assertNull(resultDialog(recognition));
                }
                applyMatchedFrame(recognition, staff, frameAt + 4);
            });
            await(RecognitionActivity.class, StaffRecognitionUiTest::identityDialogReady);
            assertNull(fixture.app.recognition.session(System.currentTimeMillis()));
        }
    }

    private void selectConfirmationCount(WorkspaceActivity page, int rowId, int count) {
        int position = count - RecognitionSettings.MIN_CONFIRMATIONS;
        instrument.runOnMainSync(() -> {
            page.findViewById(rowId).performClick();
            confirmationOptions(page).scrollToPosition(position);
        });
        await(WorkspaceActivity.class, active -> active == page
                && confirmationOptions(active).findViewHolderForAdapterPosition(position) != null);
        instrument.runOnMainSync(() -> {
            confirmationOptions(page).findViewHolderForAdapterPosition(position).itemView.performClick();
            assertSettingCount(page, rowId, count);
        });
    }

    private static RecyclerView confirmationOptions(WorkspaceActivity page) {
        Fragment dialog = page.getSupportFragmentManager().findFragmentByTag("selectOption");
        assertNotNull(dialog);
        return dialog.requireView().findViewById(R.id.selectOptions);
    }

    private static void assertSettingCount(WorkspaceActivity page, int rowId, int count) {
        TextView value = page.findViewById(rowId).findViewById(R.id.settingValue);
        assertEquals(page.getString(R.string.receipt_recognition_settings_count, count), value.getText().toString());
    }

    @Test
    public void threeFreshMatchesDrawNameAndProgressWhileInterruptionsRestartConfirmation() throws Exception {
        try (Fixture fixture = new Fixture()) {
            RecognitionActivity page = openRecognition(fixture.app);
            SystemClock.sleep(3600);
            Staff first = fixture.staff();
            Staff second = fixture.isolated.staff(fixture.isolated.addStaff("另一位识别人员"));
            long capturedAt = SystemClock.elapsedRealtime();
            instrument.runOnMainSync(() -> {
                assertPrompt(page, R.string.receipt_recognition_camera_unavailable, true);
                applyMatchedFrame(page, first, capturedAt);
                assertProgress(page, 1);
                assertOverlay(page, first.name, true);
                assertNull(resultDialog(page));
                applyMatchedFrame(page, first, capturedAt + 1);
                assertProgress(page, 2);
                assertNull(resultDialog(page));
                applyMatchedFrame(page, second, capturedAt + 2);
                assertProgress(page, 1);
                assertOverlay(page, second.name, true);
                assertNull(resultDialog(page));
                applyMatchedFrame(page, second, capturedAt + 3);
                assertProgress(page, 2);
                // 同一生产结果入口收到失败、无脸或多人时，必须撤销上一人的框、名字与次数。
                for (int prompt : new int[]{R.string.receipt_recognition_sdk_unavailable,
                        R.string.receipt_recognition_position, R.string.receipt_recognition_multiple}) {
                    applyResult(page, null, null, capturedAt + 4, prompt);
                    assertPrompt(page, prompt, true);
                    assertOverlay(page, null, false);
                    applyMatchedFrame(page, first, capturedAt + 5);
                    assertProgress(page, 1);
                    applyMatchedFrame(page, first, capturedAt + 6);
                    assertProgress(page, 2);
                    assertNull(resultDialog(page));
                }
                applyResult(page, matchBounds(), null, capturedAt + 7, R.string.receipt_recognition_unknown);
                assertPrompt(page, R.string.receipt_recognition_unknown, true);
                assertOverlay(page, null, true);
                Staff inactive = new Staff(first.id, first.name, first.faceUid, false, first.created);
                applyResult(page, matchBounds(), inactive, capturedAt + 8, R.string.receipt_recognition_inactive);
                assertPrompt(page, R.string.receipt_recognition_inactive, true);
                assertOverlay(page, null, true);
                applyMatchedFrame(page, second, capturedAt + 8);
                assertProgress(page, 1);
                applyMatchedFrame(page, second, capturedAt + 9);
                assertProgress(page, 2);
                assertNull(resultDialog(page));
                assertRenderedOverlay(page);
            });
            instrument.waitForIdleSync();
            instrument.runOnMainSync(() -> {
                long screenshotAt = SystemClock.elapsedRealtime();
                applyResult(page, null, null, screenshotAt, R.string.receipt_recognition_position);
                applyMatchedFrame(page, second, screenshotAt + 1);
                applyMatchedFrame(page, second, screenshotAt + 2);
                assertProgressPosition(page);
            });
            SystemClock.sleep(120);
            screenshot("recognition-two-matches-name-progress");
            assertNull("前三次确认完成前不能写入登录会话", fixture.app.recognition.session(System.currentTimeMillis()));

            instrument.runOnMainSync(() -> {
                applyResult(page, null, null, SystemClock.elapsedRealtime(), R.string.receipt_recognition_sdk_unavailable);
                assertPrompt(page, R.string.receipt_recognition_sdk_unavailable, true);
            });
            instrument.waitForIdleSync();
            SystemClock.sleep(120);
            screenshot("recognition-error-bottom-left");

            instrument.runOnMainSync(() -> {
                // 截图期间可能超过帧时效，重新建立一组同人连续三帧验证确认边界。
                long nextAt = SystemClock.elapsedRealtime();
                applyResult(page, null, null, nextAt, R.string.receipt_recognition_position);
                applyMatchedFrame(page, second, nextAt + 1);
                assertNull(resultDialog(page));
                applyMatchedFrame(page, second, nextAt + 2);
                assertNull(resultDialog(page));
                applyMatchedFrame(page, second, nextAt + 3);
            });
            await(RecognitionActivity.class, StaffRecognitionUiTest::identityDialogReady);
            instrument.runOnMainSync(() -> {
                assertIdentityDialog(page, second.name);
                resultDialog(page).findViewById(R.id.recognitionRetry).performClick();
            });
            await(RecognitionActivity.class, candidate -> candidate == page && resultDialog(candidate) == null
                    && pendingStaffId(candidate) == 0 && cameraFailureShown(candidate));
            instrument.runOnMainSync(() -> {
                assertPrompt(page, R.string.receipt_recognition_camera_unavailable, true);
                assertOverlay(page, null, false);
                long retryAt = SystemClock.elapsedRealtime();
                applyMatchedFrame(page, first, retryAt);
                assertProgress(page, 1);
                applyMatchedFrame(page, first, retryAt + 1);
                assertProgress(page, 2);
                assertNull(resultDialog(page));
            });

            // 用实际 Activity 切换产生暂停/恢复，避免直接调用生命周期方法伪造状态。
            Activity personnel = instrument.startActivitySync(new Intent(fixture.app, WorkspaceActivity.class)
                    .putExtra("target", "staff").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            await(WorkspaceActivity.class, candidate -> candidate.findViewById(R.id.staffEdit) != null);
            instrument.runOnMainSync(personnel::finish);
            await(RecognitionActivity.class, candidate -> candidate == page && recognitionReady(candidate));
            instrument.runOnMainSync(() -> {
                assertOverlay(page, null, false);
                long resumedAt = SystemClock.elapsedRealtime();
                applyMatchedFrame(page, first, resumedAt);
                assertProgress(page, 1);
                applyMatchedFrame(page, first, resumedAt + 1);
                assertProgress(page, 2);
                assertNull(resultDialog(page));
                applyMatchedFrame(page, first, resumedAt + 2);
            });
            await(RecognitionActivity.class, StaffRecognitionUiTest::identityDialogReady);
            assertNull("三次通过也须等待用户确认", fixture.app.recognition.session(System.currentTimeMillis()));
        }
    }

    private void screenshot(String name) throws Exception {
        Bitmap image = instrument.getUiAutomation().takeScreenshot();
        assertNotNull(image);
        File directory = new File(instrument.getTargetContext().getCacheDir(), "receipt-auto-face-qa");
        assertTrue(directory.isDirectory() || directory.mkdirs());
        try (FileOutputStream output = new FileOutputStream(new File(directory, name + ".png"))) {
            assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, output));
        } finally {
            image.recycle();
        }
    }

    private RecognitionActivity openRecognition(ReceiptApplication app) {
        instrument.startActivitySync(new Intent(app, RecognitionActivity.class)
                .putExtra("role", "identify")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
        return await(RecognitionActivity.class, page -> recognitionReady(page) && cameraFailureShown(page));
    }

    private static boolean cameraFailureShown(RecognitionActivity page) {
        TextView progress = page.findViewById(R.id.faceRecognitionProgress);
        return progress != null && page.getString(R.string.receipt_recognition_camera_unavailable)
                .contentEquals(progress.getText());
    }

    private static boolean recognitionReady(RecognitionActivity page) {
        View preview = page.findViewById(R.id.captureSurface);
        return preview != null && preview.getWidth() > 0 && preview.getHeight() > 0;
    }

    private static View resultDialog(RecognitionActivity page) {
        Fragment fragment = page.getSupportFragmentManager().findFragmentByTag(DIALOG_TAG);
        return fragment == null ? null : fragment.getView();
    }

    private static boolean identityDialogReady(RecognitionActivity page) {
        View dialog = resultDialog(page);
        View avatar = dialog == null ? null : dialog.findViewById(R.id.recognitionAvatar);
        return avatar != null && avatar.isShown() && avatar.getWidth() > 0 && avatar.getHeight() > 0;
    }

    private static void assertIdentityDialog(RecognitionActivity page, String name) {
        View dialog = resultDialog(page);
        assertNotNull(dialog);
        assertEquals(name, ((TextView) dialog.findViewById(R.id.recognitionName)).getText().toString());
        ImageView avatar = dialog.findViewById(R.id.recognitionAvatar);
        assertTrue("无学习图片时仍应显示默认头像", avatar.isShown());
        assertNotNull(avatar.getDrawable());
        assertTrue("头像必须裁剪为圆形", avatar.getClipToOutline());
        assertTrue(avatar.getWidth() > 0);
        assertEquals(avatar.getWidth(), avatar.getHeight());
        assertTrue(dialog.findViewById(R.id.recognitionRetry).isShown());
        assertTrue(dialog.findViewById(R.id.recognitionConfirm).isShown());
        int actionHeight = page.getResources().getDimensionPixelSize(R.dimen.dp_24);
        assertEquals(actionHeight, dialog.findViewById(R.id.recognitionRetry).getHeight());
        assertEquals(actionHeight, dialog.findViewById(R.id.recognitionConfirm).getHeight());
    }

    private static void showMatchedStaff(RecognitionActivity page, Staff staff) {
        long capturedAt = SystemClock.elapsedRealtime();
        for (int index = 0; index < 3; index++) applyMatchedFrame(page, staff, capturedAt + index);
    }

    private static float[] matchBounds() {
        return new float[]{0.25f, 0.2f, 0.3f, 0.4f};
    }

    private static void applyMatchedFrame(RecognitionActivity page, Staff staff, long capturedAt) {
        applyResult(page, matchBounds(), staff, capturedAt, R.string.receipt_recognition_unknown);
    }

    private static void applyResult(RecognitionActivity page, float[] bounds, Staff staff, long capturedAt, int prompt) {
        try {
            // 协议结果夹具驱动生产分发入口；不伪造登录会话、相机或真实 SDK 推理。
            Method method = CaptureActivity.class.getDeclaredMethod("applyRecognitionResult",
                    float[].class, Staff.class, long.class, int.class);
            method.setAccessible(true);
            method.invoke(page, bounds, staff, capturedAt, prompt);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError("无法提交隔离的人脸识别结果", error);
        }
    }

    private static void assertPrompt(RecognitionActivity page, int prompt, boolean error) {
        TextView status = page.findViewById(R.id.faceRecognitionProgress);
        assertTrue(status.isShown());
        assertEquals(page.getString(prompt), status.getText().toString());
        assertEquals(page.getColor(error ? R.color.receipt_recognition_error : R.color.white),
                status.getCurrentTextColor());
        assertFalse(page.findViewById(R.id.faceStatus).isShown());
    }

    private static void assertProgress(RecognitionActivity page, int count) {
        assertProgress(page, count, RecognitionSettings.DEFAULT_CONFIRMATIONS);
    }

    private static void assertProgress(RecognitionActivity page, int count, int required) {
        TextView progress = page.findViewById(R.id.faceRecognitionProgress);
        assertTrue(progress.isShown());
        assertEquals(page.getString(R.string.receipt_recognition_progress, count, required), progress.getText().toString());
        assertEquals(page.getColor(R.color.receipt_recognition_confirming), progress.getCurrentTextColor());
        assertFalse(page.findViewById(R.id.faceStatus).isShown());
    }

    private static void assertProgressPosition(RecognitionActivity page) {
        TextView progress = page.findViewById(R.id.faceRecognitionProgress);
        Rect previewBounds = new Rect();
        Rect progressBounds = new Rect();
        assertTrue(((View) page.findViewById(R.id.captureSurface).getParent()).getGlobalVisibleRect(previewBounds));
        assertTrue(progress.getGlobalVisibleRect(progressBounds));
        assertTrue("确认进度应位于预览左下角", progressBounds.left < previewBounds.centerX()
                && progressBounds.bottom > previewBounds.centerY()
                && previewBounds.contains(progressBounds));
    }

    private static void assertOverlay(RecognitionActivity page, String name, boolean present) {
        try {
            FaceBoundsView overlay = page.findViewById(R.id.faceBounds);
            Field bounds = FaceBoundsView.class.getDeclaredField("bounds");
            Field label = FaceBoundsView.class.getDeclaredField("name");
            bounds.setAccessible(true);
            label.setAccessible(true);
            assertEquals(name, label.get(overlay));
            if (present) assertArrayEquals(matchBounds(), (float[]) bounds.get(overlay), 0.0001f);
            else assertNull(bounds.get(overlay));
        } catch (ReflectiveOperationException error) {
            throw new AssertionError("无法核对真实人脸覆盖层", error);
        }
    }

    private static void assertRenderedOverlay(RecognitionActivity page) {
        FaceBoundsView overlay = page.findViewById(R.id.faceBounds);
        Bitmap bitmap = Bitmap.createBitmap(overlay.getWidth(), overlay.getHeight(), Bitmap.Config.ARGB_8888);
        try {
            overlay.draw(new Canvas(bitmap));
            int[] pixels = new int[bitmap.getWidth() * bitmap.getHeight()];
            bitmap.getPixels(pixels, 0, bitmap.getWidth(), 0, 0, bitmap.getWidth(), bitmap.getHeight());
            boolean drawn = false;
            for (int pixel : pixels)
                if ((pixel >>> 24) != 0) {
                    drawn = true;
                    break;
                }
            assertTrue("生产覆盖层应实际绘制框和姓名", drawn);
        } finally {
            bitmap.recycle();
        }
    }

    private static long pendingStaffId(RecognitionActivity page) {
        try {
            Field field = CaptureActivity.class.getDeclaredField("recognizedStaffId");
            field.setAccessible(true);
            return field.getLong(page);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError("无法读取待确认员工状态", error);
        }
    }

    private <T extends Activity> T await(Class<T> type, Predicate<T> condition) {
        long deadline = SystemClock.uptimeMillis() + 15000;
        Activity[] found = {null};
        while (SystemClock.uptimeMillis() < deadline) {
            instrument.runOnMainSync(() -> {
                for (Activity activity : ActivityLifecycleMonitorRegistry.getInstance()
                        .getActivitiesInStage(Stage.RESUMED)) {
                    if (type.isInstance(activity) && condition.test(type.cast(activity))) {
                        found[0] = activity;
                        break;
                    }
                }
            });
            if (found[0] != null) return type.cast(found[0]);
            SystemClock.sleep(80);
        }
        throw new AssertionError("界面未就绪 " + type.getSimpleName());
    }

    private final class Fixture implements AutoCloseable {
        final ReceiptApplication app = (ReceiptApplication) instrument.getTargetContext().getApplicationContext();
        final ReceiptStore originalStore = app.store;
        final RecognitionPolicy.Session originalSession = app.recognition.session(System.currentTimeMillis());
        final SharedPreferences preferences = app.getSharedPreferences("receipt_device", 0);
        final Map<String, ?> originalPreferences = new HashMap<>(preferences.getAll());
        final String originalLanguage = LocalePreference.get(app);
        final String database = "staff-recognition-ui-" + UUID.randomUUID() + ".db";
        final ReceiptStore isolated = new ReceiptStore(app, database);
        final String name = "识别测试员工";
        final long staffId = isolated.addStaff(name);
        final Set<String> proofOwners = new HashSet<>();

        Fixture() throws Exception {
            app.store = isolated;
            app.recognition.clear();
            LocalePreference.set(app, "zh");
            // 禁用真实相机帧和真实 SDK 通道，确认流程仅操作随机隔离数据库。
            assertTrue(preferences.edit()
                    .putInt(RecognitionSettings.FACE_CONFIRMATIONS, RecognitionSettings.DEFAULT_CONFIRMATIONS)
                    .putString("face_camera_type", CameraController.CAMERA2)
                    .putString("face_camera_id", CAMERA_ID)
                    .putString("material_camera_type", CameraController.CAMERA2)
                    .putString("material_camera_id", CAMERA_ID)
                    .putString("scale_device", "receipt-recognition-ui-no-scale")
                    .putString("sdk_mode", "LAN_WS")
                    .putString("sdk_url", "ws://127.0.0.1:1/ws")
                    .putString("sdk_lan_ip", "127.0.0.1").commit());
            if (app.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                try (InputStream shell = new ParcelFileDescriptor.AutoCloseInputStream(
                        instrument.getUiAutomation().executeShellCommand("pm grant " + app.getPackageName()
                                + " " + Manifest.permission.CAMERA))) {
                    while (shell.read() != -1) {
                    }
                }
            }
        }

        Staff staff() {
            return isolated.staff(staffId);
        }

        // 只构造本次隔离单据的拍照回执，验证父页绑定及落库，不调用真实相机或模型。
        Proof faceProof(String owner) throws Exception {
            proofOwners.add(owner);
            Bitmap image = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888);
            java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
            try {
                assertTrue(image.compress(Bitmap.CompressFormat.JPEG, 95, bytes));
            } finally {
                image.recycle();
            }
            Proof proof = isolated.evidence.write(owner, bytes.toByteArray());
            proof.singleFace = true;
            proof.detectionSession = proof.requestId;
            proof.recognizedStaffId = staffId;
            return proof;
        }

        Purchase purchase() {
            Master material = new Master();
            material.code = "PERORDERMATERIAL";
            material.name = "按单识别物料";
            isolated.saveMaster(material);
            Master supplier = new Master();
            supplier.kind = "supplier";
            supplier.code = "PERORDERSUPPLIER";
            supplier.name = "按单识别供应商";
            isolated.saveMaster(supplier);
            Purchase purchase = new Purchase();
            purchase.number = "CG-PER-ORDER";
            purchase.supplier = supplier;
            PurchaseLine line = new PurchaseLine();
            line.material = material;
            line.quantity = "10";
            purchase.lines.add(line);
            isolated.savePurchase(purchase);
            return purchase;
        }

        @Override
        public void close() throws Exception {
            instrument.runOnMainSync(() -> {
                for (Stage stage : new Stage[]{Stage.RESUMED, Stage.PAUSED, Stage.STOPPED}) {
                    for (Activity activity : new ArrayList<>(ActivityLifecycleMonitorRegistry.getInstance()
                            .getActivitiesInStage(stage))) {
                        if (activity instanceof CaptureActivity || activity instanceof WorkspaceActivity
                                || activity instanceof MaintenanceActivity)
                            activity.finish();
                    }
                }
            });
            instrument.waitForIdleSync();
            try {
                app.worker.submit(() -> {
                }).get(15, TimeUnit.SECONDS);
            } finally {
                app.store = originalStore;
                app.recognition.clear();
                if (originalSession != null)
                    app.recognition.identify(originalSession.staffId, originalSession.staffName,
                            originalSession.identifiedAt);
                SharedPreferences.Editor editor = preferences.edit().clear();
                for (Map.Entry<String, ?> entry : originalPreferences.entrySet()) {
                    String key = entry.getKey();
                    Object value = entry.getValue();
                    if (value instanceof String) editor.putString(key, (String) value);
                    else if (value instanceof Boolean) editor.putBoolean(key, (Boolean) value);
                    else if (value instanceof Integer) editor.putInt(key, (Integer) value);
                    else if (value instanceof Long) editor.putLong(key, (Long) value);
                    else if (value instanceof Float) editor.putFloat(key, (Float) value);
                    else if (value instanceof Set) {
                        Set<String> strings = new HashSet<>();
                        for (Object item : (Set<?>) value) strings.add((String) item);
                        editor.putStringSet(key, strings);
                    }
                }
                assertTrue(editor.commit());
                LocalePreference.set(app, originalLanguage);
                for (String owner : proofOwners) isolated.evidence.deleteDraft(owner);
                isolated.close();
                app.deleteDatabase(database);
            }
        }
    }
}
