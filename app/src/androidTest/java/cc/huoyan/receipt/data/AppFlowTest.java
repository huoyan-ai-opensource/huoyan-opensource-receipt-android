package cc.huoyan.receipt.data;

import android.app.Activity;
import android.content.*;
import android.content.pm.ActivityInfo;
import android.graphics.Bitmap;
import android.os.*;
import android.view.*;
import android.widget.*;

import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.runner.lifecycle.*;

import cc.huoyan.receipt.ReceiptApplication;
import cc.huoyan.receipt.domain.RecognitionPolicy;
import cc.huoyan.receipt.ui.CaptureActivity;
import cc.huoyan.receipt.ui.HomeActivity;
import cc.huoyan.receipt.ui.RecognitionActivity;
import cc.huoyan.receipt.R;

import org.junit.*;
import org.junit.runner.RunWith;

import java.io.*;
import java.util.*;

import static org.junit.Assert.*;
import static cc.huoyan.receipt.domain.Records.*;
import static cc.huoyan.receipt.domain.ReceiptRules.*;

/**
 * 实际点击本地业务页面并验证横竖屏重建；使用隔离数据库，不留下演示业务数据。
 */
@RunWith(AndroidJUnit4.class)
public class AppFlowTest {
    private final android.app.Instrumentation instrument = InstrumentationRegistry.getInstrumentation();
    private ReceiptApplication app;
    private ReceiptStore original, isolated;
    private String database;
    private Map<String, ?> originalPreferences;
    private String originalLanguage;
    private long receiptStaffId;
    private final List<String> evidenceOwners = new ArrayList<>();

    private Activity current() {
        final Activity[] result = {null};
        instrument.runOnMainSync(() -> {
            for (Activity a : ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED))
                result[0] = a;
        });
        return result[0];
    }

    private View find(View root, String value, boolean description) {
        if (!root.isShown()) return null;
        if (description && root.getContentDescription() != null && value.contentEquals(root.getContentDescription()))
            return root;
        if (!description && root instanceof TextView && value.contentEquals(((TextView) root).getText()))
            return root;
        if (root instanceof ViewGroup)
            for (int i = 0; i < ((ViewGroup) root).getChildCount(); i++) {
                View hit = find(((ViewGroup) root).getChildAt(i), value, description);
                if (hit != null) return hit;
            }
        return null;
    }

    private View await(String value, boolean description) {
        long end = SystemClock.uptimeMillis() + 10000;
        final View[] match = {null};
        while (SystemClock.uptimeMillis() < end) {
            Activity a = current();
            if (a != null) instrument.runOnMainSync(() -> {
                match[0] = find(a.getWindow().getDecorView(), value, description);
                // DialogFragment 使用独立 Window，不能只在 Activity 的视图树查找。
                if (a instanceof androidx.fragment.app.FragmentActivity)
                    for (androidx.fragment.app.Fragment f : ((androidx.fragment.app.FragmentActivity) a).getSupportFragmentManager().getFragments())
                        if (f instanceof androidx.fragment.app.DialogFragment) {
                            android.app.Dialog dialog = ((androidx.fragment.app.DialogFragment) f).getDialog();
                            if (dialog != null && dialog.isShowing() && dialog.getWindow() != null) {
                                View hit = find(dialog.getWindow().getDecorView(), value, description);
                                if (hit != null) match[0] = hit;
                            }
                        }
            });
            if (match[0] != null) return match[0];
            SystemClock.sleep(80);
        }
        try {
            shot("failure-" + value.replaceAll("[^A-Za-z0-9\\u4e00-\\u9fa5]", "_"));
        } catch (Exception ignored) {
        }
        throw new AssertionError("未找到界面内容：" + value);
    }

    private void click(String value) {
        View view = await(value, false);
        tap(view);
    }

    private long receiptStaffId() {
        if (receiptStaffId == 0) receiptStaffId = isolated.addStaff("测试收菜员");
        return receiptStaffId;
    }

    private void confirmReceiptIdentity() {
        confirmReceiptIdentity(receiptStaffId(), "测试收菜员");
    }

    /**
     * 隔离业务回归显式回传本次人员识别结果，不借用全局会话，也不代表真实模型推理。
     */
    private void confirmReceiptIdentity(long staffId, String name) {
        until(() -> current() instanceof RecognitionActivity);
        Activity recognition = current();
        instrument.runOnMainSync(() -> {
            recognition.setResult(Activity.RESULT_OK, new Intent()
                    .putExtra(CaptureActivity.EXTRA_STAFF_ID, staffId)
                    .putExtra(CaptureActivity.EXTRA_STAFF_NAME, name));
            recognition.finish();
        });
    }

    private void tap(View view) {
        final View[] target = {view};
        instrument.runOnMainSync(() -> {
            while (!target[0].isClickable() && target[0].getParent() instanceof View)
                target[0] = (View) target[0].getParent();
            assertTrue(target[0].isClickable());
            target[0].requestRectangleOnScreen(new android.graphics.Rect(0, 0, target[0].getWidth(), target[0].getHeight()), true);
        });
        android.graphics.Rect bounds = new android.graphics.Rect();
        android.graphics.Rect previous = new android.graphics.Rect();
        long deadline = SystemClock.uptimeMillis() + 5000;
        boolean positioned = false;
        while (SystemClock.uptimeMillis() < deadline) {
            final boolean[] visible = {false};
            instrument.runOnMainSync(() -> {
                if (!target[0].isShown()) return;
                int[] origin = new int[2];
                // Dialog 的坐标以其 Window 为原点；首次布局和入场动画结束后才发送屏幕触摸。
                target[0].getLocationOnScreen(origin);
                bounds.set(origin[0], origin[1], origin[0] + target[0].getWidth(), origin[1] + target[0].getHeight());
                android.graphics.Rect screen = new android.graphics.Rect();
                target[0].getWindowVisibleDisplayFrame(screen);
                visible[0] = bounds.intersect(screen);
            });
            if (visible[0] && bounds.equals(previous)) {
                positioned = true;
                break;
            }
            previous.set(bounds);
            SystemClock.sleep(100);
        }
        assertTrue("控件尚未进入可触摸的屏幕区域", positioned);
        long now = SystemClock.uptimeMillis();
        android.util.Log.i("ReceiptUIQA", "触摸 " + (view instanceof TextView ? ((TextView) view).getText() : view.getId()) + " " + bounds.toShortString());
        MotionEvent down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, bounds.centerX(), bounds.centerY(), 0);
        MotionEvent up = MotionEvent.obtain(now, now + 60, MotionEvent.ACTION_UP, bounds.centerX(), bounds.centerY(), 0);
        try {
            instrument.sendPointerSync(down);
            instrument.sendPointerSync(up);
        } finally {
            down.recycle();
            up.recycle();
        }
        SystemClock.sleep(250);
    }

    private void type(String label, String value) {
        EditText view = (EditText) await(label, true);
        instrument.runOnMainSync(() -> view.setText(value));
    }

    private void back() {
        if (masterDialog() != null) instrument.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
        else {
            Activity a = current();
            instrument.runOnMainSync(a::onBackPressed);
        }
        SystemClock.sleep(250);
    }

    private View awaitReceiptRecordDeleteButton(int id) {
        View[] button = {null};
        until(() -> {
            Activity activity = current();
            if (!(activity instanceof androidx.fragment.app.FragmentActivity)) return false;
            instrument.runOnMainSync(() -> {
                androidx.fragment.app.Fragment dialog = ((androidx.fragment.app.FragmentActivity) activity)
                        .getSupportFragmentManager().findFragmentByTag("receipt-record-delete");
                if (dialog != null && dialog.getView() != null)
                    button[0] = dialog.getView().findViewById(id);
            });
            return button[0] != null && button[0].isShown();
        });
        return button[0];
    }

    private androidx.fragment.app.DialogFragment masterDialog() {
        final androidx.fragment.app.DialogFragment[] result = {null};
        Activity activity = current();
        if (activity instanceof androidx.fragment.app.FragmentActivity)
            instrument.runOnMainSync(() -> {
                androidx.fragment.app.Fragment fragment = ((androidx.fragment.app.FragmentActivity) activity)
                        .getSupportFragmentManager().findFragmentByTag("master-editor");
                if (fragment instanceof androidx.fragment.app.DialogFragment)
                    result[0] = (androidx.fragment.app.DialogFragment) fragment;
            });
        return result[0];
    }

    private View masterDialogRoot() {
        until(() -> masterDialog() != null && masterDialog().getView() != null);
        return masterDialog().requireView();
    }

    private EditText masterField(int group) {
        View field = masterDialogRoot().findViewById(group);
        assertNotNull("资料弹窗缺少输入分组", field);
        EditText input = field.findViewById(R.id.fieldInput);
        assertNotNull("资料输入分组缺少输入框", input);
        return input;
    }

    private void typeMaster(int group, String value) {
        EditText input = masterField(group);
        instrument.runOnMainSync(() -> input.setText(value));
    }

    private void selectMasterUnit(String unit) {
        Spinner spinner = masterDialogRoot().findViewById(R.id.masterUnit);
        instrument.runOnMainSync(() -> {
            for (int index = 0; index < spinner.getAdapter().getCount(); index++)
                if (unit.equals(spinner.getAdapter().getItem(index).toString())) {
                    spinner.setSelection(index);
                    return;
                }
            fail("资料弹窗缺少计价单位：" + unit);
        });
        instrument.waitForIdleSync();
    }

    private void setMasterEnabled(boolean enabled) {
        CompoundButton control = masterDialogRoot().findViewById(R.id.masterEnabled);
        if (control.isChecked() != enabled) tap(control);
        assertEquals(enabled, control.isChecked());
    }

    private void masterRowAction(String title, int actionId) {
        View titleView = await(title, false);
        final View[] action = {null};
        instrument.runOnMainSync(() -> {
            View row = titleView;
            while (row != null) {
                action[0] = row.findViewById(actionId);
                if (action[0] != null) break;
                row = row.getParent() instanceof View ? (View) row.getParent() : null;
            }
            assertNotNull("资料行缺少独立操作按钮", action[0]);
        });
        tap(action[0]);
    }

    private void openMasterEditor(String title) {
        masterRowAction(title, R.id.materialEdit);
        masterDialogRoot();
    }

    private void saveMasterEditor() {
        tap(masterDialogRoot().findViewById(R.id.masterSave));
        until(() -> masterDialog() == null);
    }

    private void cancelMasterEditor(boolean discard) {
        tap(masterDialogRoot().findViewById(R.id.masterCancel));
        if (discard) {
            await("离开资料编辑", false);
            click("确认");
        }
        until(() -> masterDialog() == null);
    }

    private void shot(String name) throws Exception {
        SystemClock.sleep(2300);
        Bitmap bitmap = instrument.getUiAutomation().takeScreenshot();
        assertNotNull(bitmap);
        File dir = new File(app.getExternalFilesDir(null), "qa");
        dir.mkdirs();
        try (OutputStream out = new FileOutputStream(new File(dir, name + ".png"))) {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out);
        }
        bitmap.recycle();
    }

    private void shell(String command) throws Exception {
        try (InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(instrument.getUiAutomation().executeShellCommand(command))) {
            byte[] bytes = new byte[1024];
            while (in.read(bytes) != -1) {
            }
        }
    }

    @Before
    public void setup() throws Exception {
        app = (ReceiptApplication) instrument.getTargetContext().getApplicationContext();
        original = app.store;
        originalLanguage = cc.huoyan.receipt.common.LocalePreference.get(app);
        cc.huoyan.receipt.common.LocalePreference.set(app, "zh");
        originalPreferences = new HashMap<>(app.getSharedPreferences("receipt_device", 0).getAll());
        shell("settings put secure immersive_mode_confirmations confirmed");
        database = "ui-qa-" + UUID.randomUUID() + ".db";
        isolated = new ReceiptStore(app, database);
        app.store = isolated;
        Intent intent = new Intent(app, HomeActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        instrument.startActivitySync(intent);
    }

    @After
    public void cleanup() {
        instrument.runOnMainSync(() -> {
            for (Activity a : new ArrayList<>(ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)))
                a.finish();
            cc.huoyan.receipt.device.camera.CameraController camera = cc.huoyan.receipt.device.camera.CameraController.getInstance();
            camera.stopCamera();
            Object originalType = originalPreferences.get("camera_source");
            camera.selectType(originalType instanceof String ? (String) originalType : "UVC");
        });
        for (cc.huoyan.receipt.domain.Records.Receipt r : isolated.receipts())
            isolated.evidence.deleteDraft(r.id);
        for (String owner : evidenceOwners) isolated.evidence.deleteDraft(owner);
        SharedPreferences.Editor editor = app.getSharedPreferences("receipt_device", 0).edit().clear();
        for (Map.Entry<String, ?> entry : originalPreferences.entrySet()) {
            Object value = entry.getValue();
            if (value instanceof String) editor.putString(entry.getKey(), (String) value);
            else if (value instanceof Boolean) editor.putBoolean(entry.getKey(), (Boolean) value);
            else if (value instanceof Integer) editor.putInt(entry.getKey(), (Integer) value);
        }
        editor.commit();
        app.store = original;
        cc.huoyan.receipt.common.LocalePreference.set(app, originalLanguage);
        isolated.close();
        app.deleteDatabase(database);
    }

    @Test
    public void materialPickerHandlesLargeCatalogSearchCategoriesAndRecreation() throws Exception {
        String[] categories = {"蔬菜", "肉类", "水产", "蛋类", "粮油", "豆制品"};
        String[] names = {"西兰花", "排骨", "鲈鱼", "鸡蛋", "大米", "豆腐"};
        for (int i = 0; i < 120; i++) {
            Master m = master("material", String.format(Locale.ROOT, "M%04d", i), names[i % 6] + "（" + (i / 6 + 1) + "号规格）");
            m.category = categories[i % 6];
            m.specification = "产地直供 · 每箱 5kg";
            isolated.saveMaster(m);
        }
        Master cabbage = master("material", "000123", "白菜");
        cabbage.category = "蔬菜";
        isolated.saveMaster(cabbage);
        Master other = master("material", "BC002", "白菜");
        other.category = "蔬菜";
        isolated.saveMaster(other);
        Master lettuce = master("material", "000124", "生菜");
        lettuce.category = "蔬菜";
        isolated.saveMaster(lettuce);
        master("material", "TD001", "土豆");
        Master disabled = master("material", "DISABLED", "停用物料");
        disabled.enabled = false;
        isolated.saveMaster(disabled);
        master("supplier", "SELECTSUP", "选料供应商");
        click("采购单");
        click("新建采购");
        click("请选择供应商  ›");
        click("选料供应商  [SELECTSUP]");
        click("＋ 添加采购物料");
        await("124 种物料", false);
        View root = pickerRoot();
        instrument.runOnMainSync(() -> {
            androidx.recyclerview.widget.RecyclerView list = root.findViewById(R.id.materialPickerItems);
            assertEquals(3, ((androidx.recyclerview.widget.GridLayoutManager) list.getLayoutManager()).getSpanCount());
            assertFalse(root.findViewById(R.id.materialPickerConfirm).isEnabled());
            list.scrollToPosition(123);
        });
        SystemClock.sleep(300);
        instrument.runOnMainSync(() -> {
            androidx.recyclerview.widget.RecyclerView list = root.findViewById(R.id.materialPickerItems);
            assertTrue(((androidx.recyclerview.widget.GridLayoutManager) list.getLayoutManager()).findLastVisibleItemPosition() >= 123);
            list.scrollToPosition(0);
        });
        shot("material-picker-all");
        type(app.getString(R.string.receipt_material_search_hint), "没有这种物料");
        await("0 种物料", false);
        await("没有匹配的物料\n请调整搜索内容或切换分类", false);
        click("清空");
        pickerCategory("未分类\n1 种");
        await("1 种物料", false);
        await("土豆 [TD001]", true);
        pickerCategory("蔬菜\n23 种");
        type(app.getString(R.string.receipt_material_search_hint), "bc");
        await("2 种物料", false);
        shot("material-picker-initials");
        type(app.getString(R.string.receipt_material_search_hint), "白菜 000123");
        await("1 种物料", false);
        await("白菜 [000123]", true);
        type(app.getString(R.string.receipt_material_search_hint), "sc");
        await("1 种物料", false);
        await("生菜 [000124]", true);
        type(app.getString(R.string.receipt_material_search_hint), "bc");
        await("2 种物料", false);
        tap(await("白菜 [BC002]", true));
        await("已选择：白菜 [BC002]", false);
        assertTrue(isolated.purchases().isEmpty());
        recreateCurrent();
        await("2 种物料", false);
        assertEquals("bc", ((EditText) pickerRoot().findViewById(R.id.materialPickerSearch)).getText().toString());
        await("已选择：白菜 [BC002]", false);
        shot("material-picker-selected-restored");
        // 真正打开系统键盘，确认底栏和输入框都在可见区域内。
        EditText search = pickerRoot().findViewById(R.id.materialPickerSearch);
        tap(search);
        instrument.runOnMainSync(() -> ((android.view.inputmethod.InputMethodManager)
                app.getSystemService(Context.INPUT_METHOD_SERVICE)).showSoftInput(search, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT));
        SystemClock.sleep(900);
        shot("material-picker-keyboard");
        View restoredRoot = pickerRoot();
        instrument.runOnMainSync(() -> {
            android.graphics.Rect screen = new android.graphics.Rect();
            search.getWindowVisibleDisplayFrame(screen);
            for (View control : new View[]{search, restoredRoot.findViewById(R.id.materialPickerConfirm)}) {
                int[] location = new int[2];
                control.getLocationOnScreen(location);
                assertTrue("键盘出现后控件应完整可见", screen.contains(location[0], location[1], location[0] + control.getWidth(), location[1] + control.getHeight()));
            }
        });
        // 关闭保留为空单据；重新打开后不得沿用上次未提交的选择。
        instrument.runOnMainSync(() -> search.onEditorAction(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH));
        await("2 种物料", false);
        tap(await("关闭物料选择", true));
        await("暂无采购物料\n添加物料，填写计划数量与单价", false);
        click("＋ 添加采购物料");
        await("124 种物料", false);
        assertFalse(pickerRoot().findViewById(R.id.materialPickerConfirm).isEnabled());
        type(app.getString(R.string.receipt_material_search_hint), "000123");
        await("1 种物料", false);
        tap(await("白菜 [000123]", true));
        click("确认选择");
        await("白菜 · kg", false);
        type("计划数量 *", "3");
        click("保存明细");
        click("保存采购单");
        until(() -> isolated.purchases().size() == 1);
        assertEquals(cabbage.id, isolated.purchases().get(0).lines.get(0).material.id);
        assertEquals("000123", isolated.purchases().get(0).lines.get(0).material.code);
        assertEquals(1, isolated.purchases().get(0).lines.size());
    }

    private void pickerCategory(String label) {
        View root = pickerRoot();
        androidx.recyclerview.widget.RecyclerView categories = root.findViewById(R.id.materialPickerCategories);
        View[] match = {null};
        for (int position = 0; position < categories.getAdapter().getItemCount(); position++) {
            int target = position;
            instrument.runOnMainSync(() -> categories.scrollToPosition(target));
            SystemClock.sleep(150);
            instrument.runOnMainSync(() -> match[0] = find(root, label, false));
            if (match[0] != null) {
                tap(match[0]);
                return;
            }
        }
        fail("未找到分类：" + label);
    }

    private View pickerRoot() {
        Activity a = current();
        androidx.fragment.app.DialogFragment dialog = (androidx.fragment.app.DialogFragment)
                ((androidx.fragment.app.FragmentActivity) a).getSupportFragmentManager().findFragmentByTag("materialPicker");
        assertNotNull(dialog);
        return dialog.requireView();
    }

    @Test
    public void homeManagementEntriesOpenExistingPages() {
        tapHomeTile(R.id.homeMasterData);
        click("取消");
        assertTrue(current() instanceof HomeActivity);
        tapHomeTile(R.id.homeMasterData);
        recreateCurrent();
        click("仓库管理");
        await("新增", false);
        await("仓库管理", false);
        back();
        tapHomeTile(R.id.homeMasterData);
        click("供应商管理");
        await("新增", false);
        await("供应商管理", false);
        back();
        tapHomeTile(R.id.homeStaff);
        await("新增人员", false);
    }

    @Test
    public void purchaseManagementOpensWithoutRecognitionAndReceivingRequiresIt() {
        app.recognition.clear();
        Purchase purchase = purchase(master("material", "QA001", "测试白菜"),
                master("supplier", "QASUP", "测试供应商"));
        String row = purchase.number + "  ·  未收菜";

        tapHomeTile(R.id.homeRecognition);
        click("新建采购");
        await("保存采购单", false);
        back();
        await("新建采购", false);

        click(row);
        type("备注", "已保存的采购备注");
        click("保存采购单");
        until(() -> "已保存的采购备注".equals(isolated.purchase(purchase.id).note));
        await("新建采购", false);

        String receiveFromList = app.getString(R.string.purchase_receive_from_order);
        click(receiveFromList);
        until(() -> current() instanceof RecognitionActivity);
        back();
        await("新建采购", false);

        click(row);
        type("备注", "尚未保存的采购备注");
        click("按采购单收菜");
        until(() -> current() instanceof RecognitionActivity);
        back();
        assertEquals("尚未保存的采购备注", ((EditText) await("备注", true)).getText().toString());
        assertEquals("已保存的采购备注", isolated.purchase(purchase.id).note);
        assertTrue(isolated.receipts().isEmpty());
        assertNull(app.recognition.session(System.currentTimeMillis()));

        long staffId = isolated.addStaff("测试收菜员");
        click("按采购单收菜");
        confirmReceiptIdentity(staffId, "测试收菜员");
        await("采购收菜", false);
        assertEquals("尚未保存的采购备注", isolated.purchase(purchase.id).note);
        assertTrue(isolated.receipts().isEmpty());
    }

    @Test
    public void receiptRecordsOpenWithoutRecognitionAndNewReceiptRequiresIt() throws Exception {
        app.recognition.clear();
        Purchase purchase = purchase(master("material", "RECORD01", "测试白菜"),
                master("supplier", "RECORDSUP", "测试供应商"));
        Receipt completed = receiptFixture(purchase);
        RecognitionPolicy fixturePolicy = new RecognitionPolicy();
        isolated.saveDraft(completed);
        isolated.complete(completed.id, fixturePolicy, true, true);
        Receipt draft = new Receipt();
        draft.number = "SCQA-DRAFT";
        isolated.saveDraft(draft);

        tapHomeTile(R.id.homePrint);
        await("收菜记录", false);
        click("SCQA001  ·  已完成  ·  测试收菜员");
        await("采购收菜 · 已完成", false);
        type("作废原因 *", "验收作废原因");
        click("作废此单据");
        await("作废收菜单", false);
        click("确认");
        until(() -> current() instanceof RecognitionActivity);
        back();
        await("采购收菜 · 已完成", false);
        assertEquals("completed", isolated.receipt(completed.id).status);
        back();
        await("收菜记录", false);

        click("SCQA-DRAFT  ·  草稿");
        until(() -> current() instanceof RecognitionActivity);
        back();
        await("收菜记录", false);

        click("直接收菜");
        until(() -> current() instanceof RecognitionActivity);
        back();
        await("收菜记录", false);
        assertEquals(2, isolated.receipts().size());
        assertNull(app.recognition.session(System.currentTimeMillis()));
    }

    @Test
    public void leavingReceivingAutomaticallySavesContentWithoutPromptAndSkipsBlankDraft() throws Exception {
        long staffId = receiptStaffId();
        try {
            tapHomeTile(R.id.homePrint);
            click("直接收菜");
            confirmReceiptIdentity(staffId, "测试收菜员");
            await("直接收菜", false);
            back();
            await("收菜记录", false);
            assertTrue(isolated.receipts().isEmpty());
            click("直接收菜");
            confirmReceiptIdentity(staffId, "测试收菜员");
            await("直接收菜", false);
            type("备注", "只有备注也应自动保存");
            back();
            await("收菜记录", false);
            until(() -> isolated.receipts().size() == 1);
            assertEquals("只有备注也应自动保存", isolated.receipts().get(0).note);
            assertTrue(isolated.receipts().get(0).lines.isEmpty());
            back();

            Purchase purchase = purchase(master("material", "EXIT01", "测试白菜"),
                    master("supplier", "EXITSUP", "测试供应商"));
            Receipt draft = receiptFixture(purchase);
            tapHomeTile(R.id.homePrint);
            click("SCQA001  ·  草稿  ·  测试收菜员");
            await("采购收菜", false);
            type("备注", "保留的收菜备注");
            back();
            await("收菜记录", false);
            assertEquals("保留的收菜备注", isolated.receipt(draft.id).note);
            assertEquals(1, isolated.receipt(draft.id).lines.size());

            click("SCQA001  ·  草稿  ·  测试收菜员");
            await("采购收菜", false);
            type("备注", "返回前更新的收菜备注");
            back();
            await("收菜记录", false);
            assertEquals("返回前更新的收菜备注", isolated.receipt(draft.id).note);
        } finally {
            app.recognition.clear();
        }
    }

    private void tapHomeTile(int id) {
        long deadline = SystemClock.uptimeMillis() + 10000;
        while (SystemClock.uptimeMillis() < deadline) {
            Activity activity = current();
            if (activity instanceof HomeActivity) {
                View tile = activity.findViewById(id);
                if (tile != null) {
                    tap(tile);
                    return;
                }
            }
            SystemClock.sleep(80);
        }
        throw new AssertionError("主页入口未就绪：" + id);
    }

    @Test
    public void localMastersPurchaseAndDraftSurviveRotation() throws Exception {
        await("火眼收菜", false);
        shot("home-landscape");
        tapHomeTile(R.id.homeMasterData);
        click("供应商管理");
        await("供应商管理", false);
        click("新增");
        typeMaster(R.id.masterName, "测试供应商");
        typeMaster(R.id.masterCode, "SUP001");
        saveMasterEditor();
        await("供应商管理", false);
        back();
        click("物料管理");
        click("新增");
        typeMaster(R.id.masterName, "测试白菜");
        typeMaster(R.id.masterCode, "000123");
        typeMaster(R.id.masterPrice, "2.50");
        shot("material-landscape");
        saveMasterEditor();
        await("物料管理", false);
        back();
        click("采购单");
        click("新建采购");
        click("请选择供应商  ›");
        click("测试供应商  [SUP001]");
        click("＋ 添加采购物料");
        tap(await("测试白菜 [000123]", true));
        click("确认选择");
        type("计划数量 *", "10");
        type("计划单价（元） *", "2.50");
        click("保存明细");
        click("保存采购单");
        long deadline = SystemClock.uptimeMillis() + 8000;
        while (isolated.purchases().isEmpty() && SystemClock.uptimeMillis() < deadline)
            SystemClock.sleep(80);
        assertEquals(1, isolated.purchases().size());
        assertEquals("10", isolated.purchases().get(0).lines.get(0).quantity);
        shot("purchase-landscape");
        click("按采购单收菜");
        confirmReceiptIdentity();
        await("采购收菜", false);
        assertFalse(((EditText) await("收菜人员", true)).isEnabled());
        type("备注", "旋转后保留");
        Activity activity = current();
        Activity portraitActivity = activity;
        instrument.runOnMainSync(() -> portraitActivity.setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT));
        SystemClock.sleep(1000);
        EditText note = (EditText) await("备注", true);
        assertEquals("旋转后保留", note.getText().toString());
        assertDocumentLayout();
        shot("receipt-portrait");
        back();
        await("收菜记录", false);
        deadline = SystemClock.uptimeMillis() + 8000;
        while (isolated.receipts().isEmpty() && SystemClock.uptimeMillis() < deadline)
            SystemClock.sleep(80);
        assertEquals(1, isolated.receipts().size());
        assertEquals("draft", isolated.receipts().get(0).status);
        assertEquals("SUP001", isolated.receipts().get(0).supplier.code);
        Receipt savedReceipt = isolated.receipts().get(0);
        click(savedReceipt.number + "  ·  草稿" + (savedReceipt.operator.isEmpty() ? "" : "  ·  " + savedReceipt.operator));
        await("采购收菜", false);
        activity = current();
        Activity finalActivity = activity;
        instrument.runOnMainSync(() -> finalActivity.setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE));
        SystemClock.sleep(1000);
        await("采购收菜", false);
        assertDocumentLayout();
        shot("receipt-landscape");
    }

    @Test
    public void realCameraCaptureRetainsMaterialWhenSdkUnavailableAndBlocksFace() throws Exception {
        captureFallbackAndFaceBlock("CAMERA2");
    }

    @Test
    public void usbCameraCaptureRetainsMaterialWhenSdkUnavailableAndBlocksFace() throws Exception {
        captureFallbackAndFaceBlock("UVC");
    }

    private void captureFallbackAndFaceBlock(String cameraType) throws Exception {
        shell("pm grant " + app.getPackageName() + " android.permission.CAMERA");
        cc.huoyan.receipt.domain.Records.Master material = new cc.huoyan.receipt.domain.Records.Master();
        material.code = "CAM001";
        material.name = "拍照测试物料";
        material.priceFen = 250;
        isolated.saveMaster(material);
        cc.huoyan.receipt.domain.Records.Master supplier = new cc.huoyan.receipt.domain.Records.Master();
        supplier.kind = "supplier";
        supplier.code = "CAMSUP";
        supplier.name = "拍照测试供应商";
        isolated.saveMaster(supplier);
        SPManager sp = SPManager.getInstance();
        sp.putString("material_camera_type", cameraType);
        sp.putString("face_camera_type", cameraType);
        sp.putString("material_camera_id", "");
        sp.putString("face_camera_id", "");
        sp.putString("material_resolution", "640*480");
        sp.putString("sdk_url", "ws://127.0.0.1:1/ws");
        // 此流程只测相机与确认弹窗，隔离现场秤读数，避免自动收菜抢先触发。
        sp.putString("scale_transport", "设备串口");
        sp.putString("scale_serial_path", "/dev/ttyS999");
        // 此测试验证收菜页降级，不依赖首页 SDK 激活状态。
        instrument.startActivitySync(new Intent(app, cc.huoyan.receipt.ui.WorkspaceActivity.class)
                .putExtra("target", "newReceipt").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        confirmReceiptIdentity();
        await("直接收菜", false);
        click("请选择供应商  ›");
        click("拍照测试供应商  [CAMSUP]");
        assertFullyVisible(cc.huoyan.receipt.R.id.documentFace);
        if ("UVC".equals(cameraType)) acceptUsbPermissionIfShown();
        cc.huoyan.receipt.device.camera.CameraFrame frame = waitForCameraFrame();
        assertEquals(640 * 480, frame.getWidth() * frame.getHeight());
        shot("capture-inline-landscape");
        click("手工录入");
        await("1 种物料", false);
        tap(await("关闭物料选择", true));
        waitForCameraFrame();
        click("手工录入");
        await("1 种物料", false);
        recreateCurrent();
        await("1 种物料", false);
        tap(await("拍照测试物料 [CAM001]", true));
        click("确认选择");
        androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withId(R.id.dialogLineTitle))
                .inRoot(receiptDialogRoot()).check(androidx.test.espresso.assertion.ViewAssertions.matches(
                        androidx.test.espresso.matcher.ViewMatchers.withText("拍照测试物料 · 确认物料")));
        shot("material-confirm-dialog-landscape");
        androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withId(R.id.dialogQuantity))
                .inRoot(receiptDialogRoot()).perform(androidx.test.espresso.action.ViewActions.replaceText("1.25"));
        androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withId(R.id.dialogLineConfirm))
                .inRoot(receiptDialogRoot()).perform(androidx.test.espresso.action.ViewActions.click());
        await("直接收菜", false);
        shot("direct-receipt-items-landscape");
        long end = SystemClock.uptimeMillis() + 5000;
        while ((isolated.receipts().isEmpty() || isolated.receipts().get(0).lines.isEmpty()) && SystemClock.uptimeMillis() < end)
            SystemClock.sleep(80);
        cc.huoyan.receipt.domain.Records.Receipt receipt = isolated.receipts().get(0);
        assertEquals(1, receipt.lines.size());
        cc.huoyan.receipt.domain.Records.Proof proof = receipt.lines.get(0).photo;
        isolated.evidence.validate(receipt.id, proof);
        assertFalse(proof.recognitionAttempted);
        assertTrue(receipt.lines.get(0).manualConfirmation);
        assertNotNull(android.graphics.BitmapFactory.decodeFile(proof.path));
        assertTrue(proof.recognitionNote.contains("手工录入"));
        click("拍摄收菜人员人脸 *");
        await("拍摄收菜人员人脸", false);
        if ("UVC".equals(cameraType)) acceptUsbPermissionIfShown();
        waitForCameraFrame();
        SystemClock.sleep(1500);
        assertTrue(current() instanceof cc.huoyan.receipt.ui.CaptureActivity);
        assertFalse(current().findViewById(R.id.faceShutter).isEnabled());
        assertNull(isolated.receipt(receipt.id).face);
        assertThrows(IllegalArgumentException.class, () -> isolated.complete(receipt.id, app.recognition, true, true));
        assertEquals("draft", isolated.receipt(receipt.id).status);
    }


    /**
     * 核对真实横屏可用区，防止明细和固定底部操作挤成竖向长表单。
     */
    private void assertDocumentLayout() {
        Activity activity = current();
        instrument.runOnMainSync(() -> {
            View list = activity.findViewById(cc.huoyan.receipt.R.id.documentLines);
            View supplier = activity.findViewById(cc.huoyan.receipt.R.id.documentSupplier);
            View complete = activity.findViewById(cc.huoyan.receipt.R.id.documentComplete);
            android.graphics.Rect listBounds = new android.graphics.Rect(), supplierBounds = new android.graphics.Rect(), actionBounds = new android.graphics.Rect();
            assertTrue(list.getGlobalVisibleRect(listBounds));
            assertTrue(complete.getGlobalVisibleRect(actionBounds));
            assertTrue(actionBounds.height() >= complete.getHeight());
            if (activity.getResources().getConfiguration().orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE) {
                assertTrue(supplier.getGlobalVisibleRect(supplierBounds));
                assertTrue(listBounds.right <= supplierBounds.left);
            }
        });
    }

    @Test
    public void landscapeSettingsAndDirectReceiptUseIndependentPanels() throws Exception {
        shell("pm grant " + app.getPackageName() + " android.permission.CAMERA");
        SPManager sp = SPManager.getInstance();
        sp.putString("material_camera_type", "CAMERA2");
        sp.putString("face_camera_type", "CAMERA2");
        sp.putString("material_camera_id", "");
        sp.putString("face_camera_id", "");
        sp.putString("material_resolution", "640*480");
        sp.putString("face_resolution", "1280*720");
        sp.putBoolean("material_mirror", false);
        sp.putBoolean("face_mirror", true);
        click("相机设置");
        await("物料相机 · 实时预览", false);
        waitForCameraFrame();
        assertPreviewFits();
        assertCameraRecognizeArea(true);
        shot("camera-material-landscape");
        click("人脸相机");
        await("人脸相机 · 实时预览", false);
        waitForCameraFrame();
        assertPreviewFits();
        assertCameraRecognizeArea(false);
        Activity faceSettings = current();
        instrument.runOnMainSync(() -> assertTrue(((CompoundButton) faceSettings.findViewById(R.id.settingsMirror)).isChecked()));
        shot("camera-face-landscape");
        click("物料相机");
        waitForCameraFrame();
        assertCameraRecognizeArea(true);
        Activity materialSettings = current();
        instrument.runOnMainSync(() -> assertFalse(((CompoundButton) materialSettings.findViewById(R.id.settingsMirror)).isChecked()));
        back();
        assertFalse(cc.huoyan.receipt.device.camera.CameraController.getInstance().isCameraOpen());
        click("电子秤");
        await("实时重量", false);
        shot("scale-landscape");
        back();
        click("SDK 连接");
        await("局域网 WS", false);
        shot("sdk-landscape");
        back();
        click("开始收菜");
        click("直接收菜");
        confirmReceiptIdentity();
        await("直接收菜", false);
        assertDocumentLayout();
        shot("direct-receipt-landscape");
        assertTrue(isolated.receipts().isEmpty());
    }

    private void assertCameraRecognizeArea(boolean shown) {
        Activity activity = current();
        until(() -> {
            boolean[] ready = {false};
            instrument.runOnMainSync(() -> ready[0] =
                    activity.findViewById(R.id.settingsPreviewEmpty).getVisibility() == View.GONE);
            return ready[0];
        });
        instrument.runOnMainSync(() ->
                assertEquals(shown, activity.findViewById(R.id.settingsRecognizeArea).isShown()));
    }

    private void assertPreviewFits() {
        Activity activity = current();
        instrument.runOnMainSync(() -> {
            View preview = activity.findViewById(cc.huoyan.receipt.R.id.settingsTexture);
            View hint = activity.findViewById(cc.huoyan.receipt.R.id.settingsPreviewHint);
            android.graphics.Rect visible = new android.graphics.Rect();
            assertTrue(preview.getGlobalVisibleRect(visible));
            assertEquals(preview.getWidth(), visible.width());
            assertEquals(preview.getHeight(), visible.height());
            assertTrue(hint.getGlobalVisibleRect(visible));
            assertEquals(hint.getHeight(), visible.height());
        });
    }

    private void assertFullyVisible(int viewId) {
        Activity activity = current();
        instrument.runOnMainSync(() -> {
            View view = activity.findViewById(viewId);
            android.graphics.Rect visible = new android.graphics.Rect();
            assertTrue(view.getGlobalVisibleRect(visible));
            assertEquals(view.getWidth(), visible.width());
            assertEquals(view.getHeight(), visible.height());
        });
    }

    private void until(java.util.function.BooleanSupplier condition) {
        long deadline = SystemClock.uptimeMillis() + 12000;
        while (!condition.getAsBoolean() && SystemClock.uptimeMillis() < deadline)
            SystemClock.sleep(80);
        if (!condition.getAsBoolean()) {
            try {
                shot("failure-business-" + SystemClock.uptimeMillis());
            } catch (Exception ignored) {
            }
        }
        assertTrue("等待业务状态更新超时", condition.getAsBoolean());
    }

    private void recreateCurrent() {
        Activity previous = current();
        instrument.runOnMainSync(previous::recreate);
        until(() -> current() != null && current() != previous);
        SystemClock.sleep(400);
    }

    private Master master(String kind, String code, String name) {
        Master m = new Master();
        m.kind = kind;
        m.code = code;
        m.name = name;
        m.priceFen = 250;
        isolated.saveMaster(m);
        return m;
    }

    private org.hamcrest.Matcher<androidx.test.espresso.Root> receiptDialogRoot() {
        return androidx.test.espresso.matcher.RootMatchers.withDecorView(
                androidx.test.espresso.matcher.ViewMatchers.hasDescendant(
                        androidx.test.espresso.matcher.ViewMatchers.withId(R.id.dialogQuantity)));
    }

    private androidx.test.espresso.ViewInteraction dateControl(int id) {
        return androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withId(id))
                .inRoot(androidx.test.espresso.matcher.RootMatchers.withDecorView(
                        androidx.test.espresso.matcher.ViewMatchers.hasDescendant(
                                androidx.test.espresso.matcher.ViewMatchers.withId(R.id.dateCalendar))));
    }

    private androidx.test.espresso.ViewInteraction dateCell(String description) {
        return androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withContentDescription(description))
                .inRoot(androidx.test.espresso.matcher.RootMatchers.withDecorView(
                        androidx.test.espresso.matcher.ViewMatchers.hasDescendant(
                                androidx.test.espresso.matcher.ViewMatchers.withId(R.id.dateCalendar))));
    }

    private androidx.test.espresso.ViewInteraction productionField() {
        return androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withId(R.id.dialogProduction))
                .inRoot(receiptDialogRoot());
    }

    @Test
    public void productionCalendarHandlesLeapYearCancelClearAndSave() throws Exception {
        SPManager.getInstance().putString("material_camera_type", "CAMERA2");
        Master material = master("material", "DATE001", "日期测试物料");
        Receipt fixture = receiptFixture(purchase(material, master("supplier", "DATESUP", "日期测试供应商")));
        fixture.lines.get(0).productionDate = "2024-02-28";
        isolated.saveDraft(fixture);
        click("收菜记录");
        click("SCQA001  ·  草稿  ·  测试收菜员");
        click("日期测试物料  ");
        androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withId(R.id.dialogQuantity))
                .inRoot(receiptDialogRoot()).perform(androidx.test.espresso.action.ViewActions.click());
        shot("production-keyboard-before");
        productionField().perform(androidx.test.espresso.action.ViewActions.scrollTo(), androidx.test.espresso.action.ViewActions.click());
        shot("production-calendar-after-keyboard");
        dateCell("2024-02-28").check(androidx.test.espresso.assertion.ViewAssertions.matches(
                androidx.test.espresso.matcher.ViewMatchers.isSelected()));
        dateCell("2024-02-29").perform(androidx.test.espresso.action.ViewActions.click());
        dateControl(R.id.dateCancel).perform(androidx.test.espresso.action.ViewActions.click());
        productionField().check(androidx.test.espresso.assertion.ViewAssertions.matches(
                androidx.test.espresso.matcher.ViewMatchers.withText("2024-02-28")));
        productionField().perform(androidx.test.espresso.action.ViewActions.click());
        dateControl(R.id.dateYear).perform(androidx.test.espresso.action.ViewActions.click());
        shot("production-calendar-years");
        dateCell("2025年").perform(androidx.test.espresso.action.ViewActions.click());
        dateCell("2025年2月").perform(androidx.test.espresso.action.ViewActions.click());
        dateCell("2025-02-29").check(androidx.test.espresso.assertion.ViewAssertions.doesNotExist());
        dateCell("2025-02-28").perform(androidx.test.espresso.action.ViewActions.click());
        dateControl(R.id.dateNext).perform(androidx.test.espresso.action.ViewActions.click());
        dateCell("2025-03-31").check(androidx.test.espresso.assertion.ViewAssertions.matches(
                androidx.test.espresso.matcher.ViewMatchers.isDisplayed()));
        dateControl(R.id.dateConfirm).perform(androidx.test.espresso.action.ViewActions.click());
        productionField().check(androidx.test.espresso.assertion.ViewAssertions.matches(
                androidx.test.espresso.matcher.ViewMatchers.withText("2025-02-28")));
        assertEquals("2024-02-28", isolated.receipt(fixture.id).lines.get(0).productionDate);
        productionField().perform(androidx.test.espresso.action.ViewActions.click());
        dateControl(R.id.dateClear).perform(androidx.test.espresso.action.ViewActions.click());
        productionField().check(androidx.test.espresso.assertion.ViewAssertions.matches(
                androidx.test.espresso.matcher.ViewMatchers.withText("")));
        androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withId(R.id.dialogLineCancel))
                .inRoot(receiptDialogRoot()).perform(androidx.test.espresso.action.ViewActions.click());
        assertEquals("2024-02-28", isolated.receipt(fixture.id).lines.get(0).productionDate);
        click("日期测试物料  ");
        productionField().perform(androidx.test.espresso.action.ViewActions.click());
        dateCell("2024-02-29").perform(androidx.test.espresso.action.ViewActions.click());
        shot("production-calendar-landscape");
        dateControl(R.id.dateConfirm).perform(androidx.test.espresso.action.ViewActions.click());
        androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withId(R.id.dialogLineConfirm))
                .inRoot(receiptDialogRoot()).perform(androidx.test.espresso.action.ViewActions.click());
        until(() -> "2024-02-29".equals(isolated.receipt(fixture.id).lines.get(0).productionDate));
        click("日期测试物料  ");
        productionField().perform(androidx.test.espresso.action.ViewActions.click());
        recreateCurrent();
        androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withId(R.id.dateConfirm))
                .check(androidx.test.espresso.assertion.ViewAssertions.doesNotExist());
        assertEquals("2024-02-29", isolated.receipt(fixture.id).lines.get(0).productionDate);
    }

    @Test
    public void receiptLineDialogCancelAndRemovePreserveDraftUntilConfirmed() throws Exception {
        shell("pm grant " + app.getPackageName() + " android.permission.CAMERA");
        SPManager.getInstance().putString("material_camera_type", "CAMERA2");
        Master material = master("material", "DIALOG001", "弹窗测试物料");
        Master supplier = master("supplier", "DIALOGSUP", "弹窗测试供应商");
        Receipt fixture = receiptFixture(purchase(material, supplier));
        click("收菜记录");
        click("SCQA001  ·  草稿  ·  测试收菜员");
        click("弹窗测试物料  ");
        androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withId(R.id.dialogQuantity))
                .inRoot(receiptDialogRoot()).perform(androidx.test.espresso.action.ViewActions.replaceText("3"));
        androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withId(R.id.dialogLineCancel))
                .inRoot(receiptDialogRoot()).perform(androidx.test.espresso.action.ViewActions.click());
        assertEquals("11", isolated.receipt(fixture.id).lines.get(0).quantity);
        click("弹窗测试物料  ");
        androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withId(R.id.dialogLineRemove))
                .inRoot(receiptDialogRoot()).perform(androidx.test.espresso.action.ViewActions.click());
        click("取消");
        assertEquals(1, isolated.receipt(fixture.id).lines.size());
        androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withId(R.id.dialogQuantity))
                .inRoot(receiptDialogRoot()).check(androidx.test.espresso.assertion.ViewAssertions.matches(
                        androidx.test.espresso.matcher.ViewMatchers.withText("11")));
        shot("material-edit-dialog-landscape");
        androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withId(R.id.dialogLineRemove))
                .inRoot(receiptDialogRoot()).perform(androidx.test.espresso.action.ViewActions.click());
        click("确认");
        until(() -> isolated.receipt(fixture.id).lines.isEmpty());
        assertEquals("draft", isolated.receipt(fixture.id).status);
        isolated.evidence.validate(fixture.id, fixture.lines.get(0).photo);
    }

    @Test
    public void receiptPreviewAndWeightDialogSaveWithoutOpeningLinePage() throws Exception {
        Master material = master("material", "LIVE001", "预览测试物料");
        Master supplier = master("supplier", "LIVESUP", "预览测试供应商");
        Receipt fixture = receiptFixture(purchase(material, supplier));
        SPManager.getInstance().putString("material_camera_type", "CAMERA2");
        click("收菜记录");
        click("SCQA001  ·  草稿  ·  测试收菜员");
        await("采购收菜", false);
        assertFullyVisible(R.id.receiptPreview);
        assertTrue(current().findViewById(R.id.receiptLiveWeight).isShown());
        View[] row = {null};
        Activity receiptActivity = current();
        instrument.runOnMainSync(() -> row[0] = ((androidx.recyclerview.widget.RecyclerView)
                receiptActivity.findViewById(R.id.documentLines)).getChildAt(0));
        assertNotNull(row[0]);
        tap(row[0]);
        shot("receipt-live-weight-dialog");
        androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withId(R.id.dialogQuantity))
                .inRoot(receiptDialogRoot())
                .perform(androidx.test.espresso.action.ViewActions.replaceText("2.5001"));
        androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withText("保存"))
                .inRoot(receiptDialogRoot())
                .perform(androidx.test.espresso.action.ViewActions.click());
        androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withId(R.id.dialogQuantity))
                .inRoot(receiptDialogRoot())
                .check(androidx.test.espresso.assertion.ViewAssertions.matches(androidx.test.espresso.matcher.ViewMatchers.isDisplayed()));
        assertEquals("11", isolated.receipt(fixture.id).lines.get(0).quantity);
        androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withId(R.id.dialogQuantity))
                .inRoot(receiptDialogRoot())
                .perform(androidx.test.espresso.action.ViewActions.replaceText("2.5"));
        androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withId(R.id.dialogPrice))
                .inRoot(receiptDialogRoot())
                .perform(androidx.test.espresso.action.ViewActions.replaceText("4.20"));
        androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withText("保存"))
                .inRoot(receiptDialogRoot())
                .perform(androidx.test.espresso.action.ViewActions.click());
        until(() -> "2.5".equals(isolated.receipt(fixture.id).lines.get(0).quantity));
        Receipt saved = isolated.receipt(fixture.id);
        assertEquals(1, saved.lines.size());
        assertEquals(Long.valueOf(420), saved.lines.get(0).priceFen);
        assertEquals(1050, amount(saved.lines.get(0)));
        assertEquals("手工录入", saved.lines.get(0).quantitySource);
        assertEquals(fixture.lines.get(0).photo.sha256, saved.lines.get(0).photo.sha256);
        assertNotNull(current().findViewById(R.id.receiptPreview));
        shot("receipt-live-preview-dialog-saved");
        Activity landscape = current();
        instrument.runOnMainSync(() -> landscape.setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT));
        until(() -> current() != null && current().getResources().getConfiguration().orientation
                == android.content.res.Configuration.ORIENTATION_PORTRAIT);
        await("采购收菜", false);
        assertFullyVisible(R.id.receiptPreview);
        assertTrue(current().findViewById(R.id.documentLines).getHeight() > 0);
        shot("receipt-live-preview-portrait");
    }

    private Purchase purchase(Master material, Master supplier) {
        Purchase p = new Purchase();
        p.number = "CGQA001";
        p.supplier = supplier;
        PurchaseLine line = new PurchaseLine();
        line.material = material;
        line.quantity = "10";
        line.priceFen = material.priceFen;
        p.lines.add(line);
        isolated.savePurchase(p);
        return p;
    }

    /**
     * 仅用于隔离业务流程的凭证夹具，不表示真实 SDK 检测通过。
     */
    private Receipt receiptFixture(Purchase p) throws Exception {
        Receipt r = new Receipt();
        evidenceOwners.add(r.id);
        r.number = "SCQA001";
        r.staffId = receiptStaffId();
        r.operator = "测试收菜员";
        r.purchaseId = p.id;
        r.supplier = p.supplier;
        for (Master m : isolated.masters()) if ("warehouse".equals(m.kind)) r.warehouse = m;
        if (r.warehouse == null) r.warehouse = master("warehouse", "QAWH01", "测试入库仓库");
        Bitmap bitmap = Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        bitmap.compress(Bitmap.CompressFormat.JPEG, 90, bytes);
        bitmap.recycle();
        ReceiptLine line = new ReceiptLine();
        line.material = p.lines.get(0).material;
        line.quantity = "11";
        line.priceFen = 0L;
        line.manualConfirmation = true;
        line.photo = isolated.evidence.write(r.id, bytes.toByteArray());
        line.photo.recognitionAttempted = true;
        r.lines.add(line);
        r.face = isolated.evidence.write(r.id, bytes.toByteArray());
        r.face.singleFace = true;
        r.face.detectionSession = r.face.requestId;
        isolated.saveDraft(r);
        return r;
    }

    @Test
    public void masterCrudSearchUnitsAndRecreation() throws Exception {
        click("物料管理");
        click("新增");
        Activity owner = current();
        assertNotNull(owner.findViewById(R.id.managementList));
        typeMaster(R.id.masterName, "回归物料");
        typeMaster(R.id.masterCode, "CRUD01");
        typeMaster(R.id.masterSpec, "一箱六袋");
        typeMaster(R.id.masterCategory, "粮油");
        typeMaster(R.id.masterBarcode, "0690012345");
        typeMaster(R.id.masterPrice, "12.34");
        selectMasterUnit("箱");
        assertEquals("12.34", masterField(R.id.masterPrice).getText().toString());
        recreateCurrent();
        assertEquals("回归物料", masterField(R.id.masterName).getText().toString());
        assertEquals("一箱六袋", masterField(R.id.masterSpec).getText().toString());
        assertEquals("粮油", masterField(R.id.masterCategory).getText().toString());
        assertEquals("0690012345", masterField(R.id.masterBarcode).getText().toString());
        assertEquals("箱", ((Spinner) masterDialogRoot().findViewById(R.id.masterUnit)).getSelectedItem().toString());
        assertTrue(isolated.masters().isEmpty());
        saveMasterEditor();
        await("物料管理", false);
        Master m = isolated.masters().stream().filter(x -> x.code.equals("CRUD01")).findFirst().get();
        assertEquals("箱", m.unit);
        assertEquals("粮油", m.category);
        assertEquals(1234, m.priceFen);
        assertEquals("0690012345", m.barcode);
        EditText search = current().findViewById(R.id.managementSearch);
        instrument.runOnMainSync(() -> search.setText("不存在的内容"));
        await("暂无记录，点击右上角新增", false);
        instrument.runOnMainSync(() -> search.setText("CRUD01"));
        openMasterEditor("回归物料  ");
        assertFalse(masterField(R.id.masterCode).isEnabled());
        setMasterEnabled(false);
        await("已停用", false);
        recreateCurrent();
        await("已停用", false);
        assertEquals("回归物料", masterField(R.id.masterName).getText().toString());
        setMasterEnabled(true);
        await("已启用", false);
        setMasterEnabled(false);
        saveMasterEditor();
        await("物料管理", false);
        assertFalse(isolated.master(m.id).enabled);
        click("全部");
        click("停用");
        openMasterEditor("回归物料  [已停用]");
        cancelMasterEditor(false);
        await("物料管理", false);
        click("删除");
        click("确认");
        until(() -> isolated.master(m.id) == null);
        await("物料管理", false);
    }

    @Test
    public void materialEditorCancelAndListLearningDoNotSaveEdits() throws Exception {
        Master m = master("material", "FOOTER001", "资料学习分离物料");
        click("物料管理");
        click("新增");
        View newEditor = masterDialogRoot();
        instrument.runOnMainSync(() -> assertNull("资料编辑弹窗不承载学习操作",
                find(newEditor, "拍照学习", false)));
        cancelMasterEditor(false);
        openMasterEditor(m.name + "  ");
        typeMaster(R.id.masterName, "尚未保存的物料名称");
        typeMaster(R.id.masterSpec, "尚未保存的规格");
        typeMaster(R.id.masterPrice, "14.88");
        recreateCurrent();
        assertEquals("尚未保存的规格", masterField(R.id.masterSpec).getText().toString());
        assertEquals("14.88", masterField(R.id.masterPrice).getText().toString());
        tap(masterDialogRoot().findViewById(R.id.masterCancel));
        await("离开资料编辑", false);
        click("取消");
        assertEquals("尚未保存的物料名称", masterField(R.id.masterName).getText().toString());
        cancelMasterEditor(true);
        assertEquals(m.name, isolated.master(m.id).name);
        assertEquals(m.priceFen, isolated.master(m.id).priceFen);
        masterRowAction(m.name + "  ", R.id.materialLearn);
        await("已学图片", false);
        assertNull("列表学习不应同时打开编辑弹窗", masterDialog());
        assertEquals(m.code, current().getIntent().getStringExtra("code"));
        assertEquals(m.name, isolated.master(m.id).name);
        assertEquals(m.priceFen, isolated.master(m.id).priceFen);
        back();
        await("物料管理", false);
        openMasterEditor(m.name + "  ");
        assertEquals(m.name, masterField(R.id.masterName).getText().toString());
        typeMaster(R.id.masterName, "尚未保存的物料名称");
        typeMaster(R.id.masterPrice, "14.88");
        shot("material-independent-editor");
        saveMasterEditor();
        assertEquals("尚未保存的物料名称", isolated.master(m.id).name);
        assertEquals(1488, isolated.master(m.id).priceFen);
    }

    @Test
    public void materialListLearningAndDeleteActionsAreIndependent() throws Exception {
        Master free = master("material", "ROWFREE", "未引用物料");
        Master used = master("material", "ROWUSED", "已引用物料");
        Master supplier = master("supplier", "ROWSUPPLIER", "行操作供应商");
        purchase(used, supplier);
        click("物料管理");
        shot("master-material-list");
        EditText search = current().findViewById(R.id.managementSearch);
        instrument.runOnMainSync(() -> search.setText(free.code));
        click("学习管理");
        await("已学图片", false);
        assertEquals("learn", current().getIntent().getStringExtra("role"));
        assertEquals(free.code, current().getIntent().getStringExtra("code"));
        assertEquals("learning-" + free.id, current().getIntent().getStringExtra("owner"));
        back();
        await("物料管理", false);
        assertEquals(free.code, ((EditText) current().findViewById(R.id.managementSearch)).getText().toString());
        click("删除");
        click("取消");
        assertNotNull(isolated.master(free.id));
        click("删除");
        click("确认");
        until(() -> isolated.master(free.id) == null);
        await("暂无记录，点击右上角新增", false);
        EditText usedSearch = current().findViewById(R.id.managementSearch);
        instrument.runOnMainSync(() -> usedSearch.setText(used.code));
        click("删除");
        click("确认");
        until(() -> {
            Activity activity = current();
            final boolean[] complete = {false};
            instrument.runOnMainSync(() -> complete[0] = ((androidx.fragment.app.FragmentActivity) activity)
                    .getSupportFragmentManager().findFragmentByTag("work") == null);
            return complete[0];
        });
        assertNotNull(isolated.master(used.id));
        assertEquals(used.id, isolated.purchases().get(0).lines.get(0).material.id);
        openMasterEditor(used.name + "  ");
        assertEquals(used.name, masterField(R.id.masterName).getText().toString());
    }

    @Test
    public void keyboardKeepsWholeMasterFieldAboveFooter() throws Exception {
        for (String kind : new String[]{"warehouse", "supplier", "material"}) {
            Master m = master(kind, "IME" + kind.toUpperCase(Locale.ROOT), "键盘测试" + kind);
            instrument.startActivitySync(new Intent(app, cc.huoyan.receipt.ui.WorkspaceActivity.class)
                    .putExtra("target", kind).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            await("新增", false);
            shot("master-" + kind + "-list");
            openMasterEditor(m.name + "  ");
            checkKeyboardField(R.id.masterName, kind + "-name");
            if ("material".equals(kind)) {
                checkKeyboardField(R.id.masterSpec, "material-spec");
                checkKeyboardField(R.id.masterPrice, "material-price");
            }
            assertEquals(m.name, isolated.master(m.id).name);
            cancelMasterEditor(false);
        }
    }

    private void checkKeyboardField(int fieldGroup, String screenshot) throws Exception {
        View nav = current().findViewById(R.id.navTitle);
        int[] navBefore = new int[2];
        instrument.runOnMainSync(() -> nav.getLocationOnScreen(navBefore));
        View root = masterDialogRoot();
        EditText edit = masterField(fieldGroup);
        tap(edit);
        instrument.runOnMainSync(() -> ((android.view.inputmethod.InputMethodManager)
                app.getSystemService(Context.INPUT_METHOD_SERVICE)).showSoftInput(edit,
                android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT));
        until(() -> {
            final boolean[] visible = {false};
            instrument.runOnMainSync(() -> {
                androidx.core.view.WindowInsetsCompat insets = androidx.core.view.ViewCompat.getRootWindowInsets(edit);
                visible[0] = insets != null && insets.isVisible(androidx.core.view.WindowInsetsCompat.Type.ime());
            });
            return visible[0];
        });
        SystemClock.sleep(600);
        shot(screenshot + "-keyboard-field");
        View save = root.findViewById(R.id.masterSave);
        View cancel = root.findViewById(R.id.masterCancel);
        instrument.runOnMainSync(() -> {
            int[] navAfter = new int[2];
            nav.getLocationOnScreen(navAfter);
            assertArrayEquals("键盘不应平移整个页面的导航栏", navBefore, navAfter);
            android.graphics.Rect screen = new android.graphics.Rect();
            edit.getWindowVisibleDisplayFrame(screen);
            for (View control : new View[]{edit, save, cancel}) {
                int[] location = new int[2];
                control.getLocationOnScreen(location);
                assertTrue("键盘出现后输入框及弹窗操作应完整可见",
                        screen.contains(location[0], location[1], location[0] + control.getWidth(), location[1] + control.getHeight()));
            }
            int[] field = new int[2];
            int[] footer = new int[2];
            edit.getLocationOnScreen(field);
            save.getLocationOnScreen(footer);
            assertTrue("输入框应完整位于固定底栏上方", field[1] + edit.getHeight() <= footer[1]);
        });
        shell("input keyevent 4");
        SystemClock.sleep(400);
    }

    @Test
    public void masterStatusActionPreservesEditsAndOnlySavesOnConfirm() throws Exception {
        for (String kind : new String[]{"warehouse", "supplier", "material"}) {
            Master m = master(kind, "STATUS" + kind.toUpperCase(Locale.ROOT), "warehouse".equals(kind) ? "状态仓库" : "状态供应商");
            instrument.startActivitySync(new Intent(app, cc.huoyan.receipt.ui.WorkspaceActivity.class)
                    .putExtra("target", kind).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            openMasterEditor(m.name + "  ");
            await("已启用", false);
            String editedName = m.name + "修改";
            typeMaster(R.id.masterName, editedName);
            setMasterEnabled(false);
            await("已停用", false);
            assertTrue(isolated.master(m.id).enabled);
            assertEquals(m.name, isolated.master(m.id).name);
            assertEquals(editedName, masterField(R.id.masterName).getText().toString());
            recreateCurrent();
            await("已停用", false);
            assertEquals(editedName, masterField(R.id.masterName).getText().toString());
            if ("warehouse".equals(kind)) shot("warehouse-disabled-header");
            saveMasterEditor();
            openMasterEditor(editedName + "  [已停用]");
            assertFalse(isolated.master(m.id).enabled);
            setMasterEnabled(true);
            await("已启用", false);
            if ("warehouse".equals(kind)) shot("warehouse-enabled-header");
            cancelMasterEditor(true);
            assertFalse(isolated.master(m.id).enabled);
            openMasterEditor(editedName + "  [已停用]");
            await("已停用", false);
            setMasterEnabled(true);
            saveMasterEditor();
            openMasterEditor(editedName + "  ");
            assertTrue(isolated.master(m.id).enabled);
            await("已启用", false);
            cancelMasterEditor(false);
        }
    }

    @Test
    public void masterDialogRestoresRawDraftAndSaveFailureCanRetry() throws Exception {
        Master existing = master("material", "DUPLICATE", "已存在的物料");
        click("物料管理");
        click("新增");
        typeMaster(R.id.masterCode, existing.code);
        typeMaster(R.id.masterName, "  表单草稿  ");
        typeMaster(R.id.masterSpec, "  三袋 / 箱  ");
        typeMaster(R.id.masterCategory, " 蔬菜 ");
        typeMaster(R.id.masterBarcode, "0012345678");
        typeMaster(R.id.masterPrice, "12.");
        selectMasterUnit("箱");
        setMasterEnabled(false);
        recreateCurrent();
        assertEquals("  表单草稿  ", masterField(R.id.masterName).getText().toString());
        assertEquals("  三袋 / 箱  ", masterField(R.id.masterSpec).getText().toString());
        assertEquals(" 蔬菜 ", masterField(R.id.masterCategory).getText().toString());
        assertEquals("0012345678", masterField(R.id.masterBarcode).getText().toString());
        assertEquals("12.", masterField(R.id.masterPrice).getText().toString());
        assertEquals("箱", ((Spinner) masterDialogRoot().findViewById(R.id.masterUnit)).getSelectedItem().toString());
        assertFalse(((CompoundButton) masterDialogRoot().findViewById(R.id.masterEnabled)).isChecked());
        View retryEditor = masterDialogRoot();
        tap(retryEditor.findViewById(R.id.masterSave));
        assertNotNull("非法单价应在原表单提示并保留输入", masterField(R.id.masterPrice).getError());
        assertEquals("12.", masterField(R.id.masterPrice).getText().toString());
        typeMaster(R.id.masterPrice, "12.34");
        tap(retryEditor.findViewById(R.id.masterSave));
        // 重复编码由持久化层拒绝，失败回调必须恢复原弹窗的可提交状态。
        until(() -> masterDialog() != null && retryEditor.findViewById(R.id.masterSave).isEnabled());
        assertEquals(1, isolated.masters().size());
        assertEquals(existing.name, isolated.master(existing.id).name);
        assertEquals("  表单草稿  ", masterField(R.id.masterName).getText().toString());
        typeMaster(R.id.masterCode, "RETRY01");
        typeMaster(R.id.masterName, "");
        tap(masterDialogRoot().findViewById(R.id.masterSave));
        assertNotNull("名称校验失败后应保留可修正的输入框", masterField(R.id.masterName).getError());
        assertEquals(1, isolated.masters().size());
        recreateCurrent();
        assertEquals("RETRY01", masterField(R.id.masterCode).getText().toString());
        assertNotNull("重建后应保留尚未修正的名称错误", masterField(R.id.masterName).getError());
        typeMaster(R.id.masterName, "重试保存物料");
        typeMaster(R.id.masterPrice, "12.34");
        saveMasterEditor();
        Master saved = isolated.masters().stream().filter(item -> "RETRY01".equals(item.code)).findFirst().get();
        assertEquals(2, isolated.masters().size());
        assertEquals(1234, saved.priceFen);
        assertEquals("箱", saved.unit);
        assertFalse(saved.enabled);
    }

    @Test
    public void masterDialogCancelAndSystemBackNeverWriteNewDraft() throws Exception {
        for (String kind : new String[]{"warehouse", "supplier", "material"}) {
            instrument.startActivitySync(new Intent(app, cc.huoyan.receipt.ui.WorkspaceActivity.class)
                    .putExtra("target", kind).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            click("新增");
            Activity listOwner = current();
            masterDialogRoot();
            assertNotNull("新增弹窗下方应保留原资料列表", listOwner.findViewById(R.id.managementList));
            cancelMasterEditor(false);
            assertSame(listOwner, current());
            click("新增");
            typeMaster(R.id.masterName, "取消的新资料");
            typeMaster(R.id.masterCode, "CANCEL" + kind.toUpperCase(Locale.ROOT));
            back();
            await("离开资料编辑", false);
            click("取消");
            assertEquals("取消的新资料", masterField(R.id.masterName).getText().toString());
            cancelMasterEditor(true);
            assertTrue("取消和系统返回不得创建任何基础资料", isolated.masters().isEmpty());
            assertSame(listOwner, current());
        }
    }

    @Test
    public void onlyWarehouseIsNotAutomaticallySelectedForDirectOrPurchaseReceipt() throws Exception {
        master("warehouse", "WHONLY", "手动选择仓库");
        Master material = master("material", "WHTEST", "测试物料");
        Master supplier = master("supplier", "WHSUP", "测试供应商");
        purchase(material, supplier);
        instrument.startActivitySync(new Intent(app, cc.huoyan.receipt.ui.WorkspaceActivity.class)
                .putExtra("target", "receipts").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        click("直接收菜");
        confirmReceiptIdentity();
        await("直接收菜", false);
        await("请选择仓库  ›", false);
        type("备注", "检查仓库不得自动选择");
        back();
        await("收菜记录", false);
        until(() -> isolated.receipts().size() == 1);
        assertNull(isolated.receipts().get(0).warehouse);
        back();
        click("采购单");
        click("CGQA001  ·  未收菜");
        click("按采购单收菜");
        confirmReceiptIdentity();
        await("采购收菜", false);
        await("请选择仓库  ›", false);
        until(() -> isolated.receipts().size() == 2);
        for (Receipt r : isolated.receipts()) assertNull(r.warehouse);
        click("请选择仓库  ›");
        click("手动选择仓库  [WHONLY]");
        back();
        await("收菜记录", false);
        until(() -> isolated.receipts().stream().anyMatch(r -> r.warehouse != null));
        assertEquals(2, isolated.receipts().size());
    }

    @Test
    public void quickCreateSupplierWarehouseDraftAndDelete() throws Exception {
        // 隔离人员回执仅用于资料弹窗回填验证，不代表真实人脸识别验收。
        RecognitionPolicy.Session previousSession = app.recognition.session(System.currentTimeMillis());
        long staffId = isolated.addStaff("现场验收员");
        try {
            instrument.startActivitySync(new Intent(app, cc.huoyan.receipt.ui.WorkspaceActivity.class)
                    .putExtra("target", "newReceipt").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            confirmReceiptIdentity(staffId, "现场验收员");
            await("直接收菜", false);
            assertFalse(((EditText) await("收菜人员", true)).isEnabled());
            type("备注", "快速新建仍保留");
            click("请选择供应商  ›");
            click("＋ 新增供应商");
            typeMaster(R.id.masterName, "不应创建的快捷供应商");
            typeMaster(R.id.masterCode, "CANCELSUP");
            cancelMasterEditor(true);
            assertTrue(isolated.masters().stream().noneMatch(item -> "CANCELSUP".equals(item.code)));
            assertEquals("快速新建仍保留", ((EditText) await("备注", true)).getText().toString());
            click("请选择供应商  ›");
            click("＋ 新增供应商");
            typeMaster(R.id.masterName, "快速供应商");
            typeMaster(R.id.masterCode, "QSUP01");
            saveMasterEditor();
            await("直接收菜", false);
            await("快速供应商", false);
            click("请选择仓库  ›");
            click("＋ 新增仓库");
            typeMaster(R.id.masterName, "不应创建的快捷仓库");
            typeMaster(R.id.masterCode, "CANCELWH");
            cancelMasterEditor(true);
            assertTrue(isolated.masters().stream().noneMatch(item -> "CANCELWH".equals(item.code)));
            await("快速供应商", false);
            click("请选择仓库  ›");
            click("＋ 新增仓库");
            typeMaster(R.id.masterName, "现场仓库");
            typeMaster(R.id.masterCode, "QWH01");
            saveMasterEditor();
            await("现场仓库", false);
            recreateCurrent();
            assertEquals("现场验收员", ((EditText) await("收菜人员", true)).getText().toString());
            assertEquals("快速新建仍保留", ((EditText) await("备注", true)).getText().toString());
            back();
            await("收菜记录", false);
            until(() -> isolated.receipts().size() == 1);
            Receipt r = isolated.receipts().get(0);
            assertEquals("QSUP01", r.supplier.code);
            assertEquals("QWH01", r.warehouse.code);
            await("收菜记录", false);
            click(r.number + "  ·  草稿  ·  现场验收员");
            await("直接收菜", false);
            click("删除本单及照片");
            tap(awaitReceiptRecordDeleteButton(R.id.cancel));
            assertNotNull(isolated.receipt(r.id));
            click("删除本单及照片");
            tap(awaitReceiptRecordDeleteButton(R.id.confirm));
            until(() -> isolated.receipts().isEmpty());
            await("收菜记录", false);
        } finally {
            app.recognition.clear();
            if (previousSession != null)
                app.recognition.identify(previousSession.staffId, previousSession.staffName, previousSession.identifiedAt);
        }
    }

    @Test
    public void purchaseLineDialogKeepsPageAndRestoresUnsubmittedInput() throws Exception {
        Purchase p = purchase(master("material", "PD01", "弹窗采购物料"), master("supplier", "PDSUP", "弹窗供应商"));
        Master next = master("material", "PD02", "新增采购物料");
        click("采购单");
        click("CGQA001  ·  未收菜");
        Activity editor = current();
        type("备注", "弹窗期间保留采购备注");
        click("弹窗采购物料  ");
        await("编辑采购物料", false);
        assertSame(editor, current());
        assertEquals("采购单", ((TextView) editor.findViewById(R.id.navTitle)).getText().toString());
        EditText quantity = (EditText) await("计划数量 *", true);
        assertNotSame(editor.getWindow().getDecorView(), quantity.getRootView());
        type("计划数量 *", "0");
        click("保存明细");
        assertNotNull(quantity.getError());
        assertEquals("10", isolated.purchase(p.id).lines.get(0).quantity);
        type("计划数量 *", "12.345");
        type("计划单价（元） *", "1.235");
        click("保存明细");
        assertNotNull(((EditText) await("计划单价（元） *", true)).getError());
        type("计划单价（元） *", "3.60");
        recreateCurrent();
        assertEquals("采购单", ((TextView) current().findViewById(R.id.navTitle)).getText().toString());
        assertEquals("12.345", ((EditText) await("计划数量 *", true)).getText().toString());
        cc.huoyan.receipt.common.LocalePreference.set(app, "en");
        recreateCurrent();
        await("Edit purchase item", false);
        assertEquals("12.345", ((EditText) await("Planned quantity *", true)).getText().toString());
        assertEquals("3.60", ((EditText) await("Unit price (CNY) *", true)).getText().toString());
        shot("purchase-line-dialog-english");
        cc.huoyan.receipt.common.LocalePreference.set(app, "zh");
        recreateCurrent();
        EditText price = (EditText) await("计划单价（元） *", true);
        assertEquals("3.60", price.getText().toString());
        shot("purchase-line-edit-dialog");
        tap(price);
        shot("purchase-line-dialog-keyboard");
        View save = await("保存明细", false);
        instrument.runOnMainSync(() -> {
            android.graphics.Rect visible = new android.graphics.Rect();
            price.getWindowVisibleDisplayFrame(visible);
            for (View control : new View[]{price, save}) {
                int[] location = new int[2];
                control.getLocationOnScreen(location);
                assertTrue("输入框和保存按钮不能被键盘遮挡", visible.contains(location[0], location[1],
                        location[0] + control.getWidth(), location[1] + control.getHeight()));
            }
        });
        instrument.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
        click("取消");
        await("计划 10 kg · ¥2.50 / kg\n累计收菜 0 kg", false);
        assertEquals("弹窗期间保留采购备注", ((EditText) await("备注", true)).getText().toString());
        click("＋ 添加采购物料");
        tap(await("新增采购物料 [PD02]", true));
        click("确认选择");
        await("添加采购物料", false);
        View addRoot = await("保存明细", false).getRootView();
        assertFalse(addRoot.findViewById(R.id.purchaseLineRemove).isShown());
        type("计划数量 *", "2");
        click("取消");
        assertEquals(1, isolated.purchase(p.id).lines.size());
        click("＋ 添加采购物料");
        tap(await("新增采购物料 [PD02]", true));
        click("确认选择");
        assertEquals("", ((EditText) await("计划数量 *", true)).getText().toString());
        type("计划数量 *", "2.5");
        type("计划单价（元） *", "4.20");
        shot("purchase-line-add-dialog");
        click("保存明细");
        Activity purchaseEditor = current();
        instrument.runOnMainSync(() -> ((androidx.recyclerview.widget.RecyclerView)
                purchaseEditor.findViewById(R.id.documentLines)).scrollToPosition(1));
        await("新增采购物料  ", false);
        click("保存采购单");
        until(() -> isolated.purchase(p.id).lines.size() == 2);
        assertEquals(next.id, isolated.purchase(p.id).lines.get(1).material.id);
        assertEquals("2.5", isolated.purchase(p.id).lines.get(1).quantity);
        assertEquals(420, isolated.purchase(p.id).lines.get(1).priceFen);
        assertEquals("弹窗期间保留采购备注", isolated.purchase(p.id).note);
    }

    @Test
    public void purchaseEditRemoveCloseAndFilter() throws Exception {
        Master m = master("material", "P01", "计划物料");
        Master s = master("supplier", "S01", "计划供应商");
        Purchase p = purchase(m, s);
        click("采购单");
        click("CGQA001  ·  未收菜");
        click("计划物料  ");
        type("计划数量 *", "12");
        click("保存明细");
        click("保存采购单");
        until(() -> isolated.purchase(p.id).lines.get(0).quantity.equals("12"));
        click("CGQA001  ·  未收菜");
        click("计划物料  ");
        click("移除明细");
        await("暂无采购物料\n添加物料，填写计划数量与单价", false);
        click("＋ 添加采购物料");
        tap(await("计划物料 [P01]", true));
        click("确认选择");
        type("计划数量 *", "3");
        click("保存明细");
        click("保存采购单");
        until(() -> isolated.purchase(p.id).lines.get(0).quantity.equals("3"));
        click("CGQA001  ·  未收菜");
        click("更多操作");
        click("关闭采购单");
        type("关闭原因", "供应完成");
        click("确认关闭");
        until(() -> isolated.purchase(p.id).closed);
        await("关闭原因：供应完成\n关闭时间：" + new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(new Date(isolated.purchase(p.id).closedAt)), false);
        assertFalse(current().findViewById(R.id.documentAdd).isShown());
        assertFalse(current().findViewById(R.id.documentComplete).isShown());
        back();
        click("确认");
        await("新建采购", false);
        click("全部");
        View filterRoot = await("筛选", false).getRootView();
        instrument.runOnMainSync(() -> ((androidx.recyclerview.widget.RecyclerView)
                filterRoot.findViewById(R.id.choiceList)).scrollToPosition(4));
        click("已关闭");
        await("CGQA001  ·  已关闭", false);
    }

    @Test
    public void purchaseMoreActionsCloseRequiresReasonAndRestoresInput() throws Exception {
        Purchase p = purchase(master("material", "CLOSE01", "关闭测试物料"), master("supplier", "CLOSESUP", "关闭测试供应商"));
        click("采购单");
        click("CGQA001  ·  未收菜");
        Activity editor = current();
        assertFullyVisible(R.id.navAction);
        assertFalse(editor.findViewById(R.id.documentReason).isShown());
        assertFalse(editor.findViewById(R.id.documentDanger).isShown());
        assertFalse(editor.findViewById(R.id.documentDelete).isShown());
        EditText note = (EditText) await("备注", true);
        assertTrue(note.getHeight() >= editor.getResources().getDimensionPixelSize(R.dimen.dp_120));
        type("备注", "采购备注第一行\n采购备注第二行");
        shot("purchase-note-and-more");
        click("更多操作");
        TextView close = (TextView) await("关闭采购单", false);
        TextView delete = (TextView) await("删除采购单", false);
        assertEquals(0xFFF4C542, close.getBackgroundTintList().getDefaultColor());
        assertEquals(0xFFD83A42, delete.getBackgroundTintList().getDefaultColor());
        assertFalse(close.getRootView().findViewById(R.id.purchaseActionFooter).isShown());
        shot("purchase-more-actions");
        instrument.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
        assertFalse(isolated.purchase(p.id).closed);
        assertEquals("", isolated.purchase(p.id).note);
        click("更多操作");
        click("关闭采购单");
        click("确认关闭");
        EditText reason = (EditText) await("关闭原因", true);
        assertNotNull(reason.getError());
        assertFalse(isolated.purchase(p.id).closed);
        type("关闭原因", "取消的原因");
        click("取消");
        assertFalse(isolated.purchase(p.id).closed);
        assertEquals("采购备注第一行\n采购备注第二行", ((EditText) await("备注", true)).getText().toString());
        click("更多操作");
        click("关闭采购单");
        assertEquals("", ((EditText) await("关闭原因", true)).getText().toString());
        type("关闭原因", "  供应商提前结束供应  ");
        recreateCurrent();
        EditText restoredReason = (EditText) await("关闭原因", true);
        assertEquals("  供应商提前结束供应  ", restoredReason.getText().toString());
        shot("purchase-close-reason");
        tap(restoredReason);
        shot("purchase-close-reason-keyboard");
        TextView confirmClose = (TextView) await("确认关闭", false);
        instrument.runOnMainSync(() -> {
            android.graphics.Rect visible = new android.graphics.Rect();
            restoredReason.getWindowVisibleDisplayFrame(visible);
            int[] location = new int[2];
            confirmClose.getLocationOnScreen(location);
            assertTrue("关闭按钮不能被键盘遮挡", location[1] + confirmClose.getHeight() <= visible.bottom);
        });
        instrument.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
        click("确认关闭");
        until(() -> isolated.purchase(p.id).closed);
        await("关闭原因：供应商提前结束供应\n关闭时间：" + new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(new Date(isolated.purchase(p.id).closedAt)), false);
        assertFalse(current().findViewById(R.id.navAction).isShown());
        assertFalse(current().findViewById(R.id.documentComplete).isShown());
        assertEquals("供应商提前结束供应", isolated.purchase(p.id).closeReason);
        assertEquals("", isolated.purchase(p.id).note);
    }

    @Test
    public void purchaseMoreActionsDeleteNeedsConfirmation() throws Exception {
        Purchase p = purchase(master("material", "DELETE01", "删除测试物料"), master("supplier", "DELETESUP", "删除测试供应商"));
        click("采购单");
        click("新建采购");
        assertFalse(current().findViewById(R.id.navAction).isShown());
        back();
        click("CGQA001  ·  未收菜");
        click("更多操作");
        recreateCurrent();
        click("删除采购单");
        shot("purchase-delete-confirm");
        click("取消");
        assertNotNull(isolated.purchase(p.id));
        click("更多操作");
        click("删除采购单");
        click("确认删除");
        until(() -> isolated.purchase(p.id) == null);
        await("新建采购", false);
    }

    @Test
    public void completedReceiptConfirmationEvidenceAndVoidUseIsolatedFixture() throws Exception {
        Master m = master("material", "V01", "作废测试物料");
        Master s = master("supplier", "VS01", "作废供应商");
        Purchase p = purchase(m, s);
        Receipt r = receiptFixture(p);
        click("收菜记录");
        click("SCQA001  ·  草稿  ·  测试收菜员");
        assertFullyVisible(R.id.documentSupplier);
        assertFullyVisible(R.id.documentWarehouse);
        assertFullyVisible(R.id.documentFace);
        assertFullyVisible(R.id.documentViewFace);
        assertFullyVisible(R.id.documentOperator);
        assertFullyVisible(R.id.documentNote);
        shot("receipt-details-filled-landscape");
        click("完成收菜");
        View content = await("确认完成收菜", false).getRootView().findViewById(R.id.textView);
        String message = ((TextView) content).getText().toString();
        assertTrue(message.contains("含零单价"));
        assertTrue(message.contains("确认超收：作废测试物料 1 kg"));
        click("取消");
        assertEquals("draft", isolated.receipt(r.id).status);
        click("完成收菜");
        click("确认");
        until(() -> isolated.receipt(r.id).status.equals("completed"));
        await("采购收菜 · 已完成", false);
        assertEquals("已收齐 · 超收", purchaseStatus(p, isolated.receipts()));
        assertFalse(await("收菜人员", true).isEnabled());
        assertFalse(current().findViewById(R.id.documentAdd).isShown());
        click("查看人脸凭证");
        await(app.getString(R.string.receipt_close_photo), false);
        shot("completed-face-evidence");
        click(app.getString(R.string.receipt_close_photo));
        click("作废测试物料  ");
        await(app.getString(R.string.receipt_close_photo), false);
        click(app.getString(R.string.receipt_close_photo));
        type("作废原因 *", "数量录错重录");
        app.recognition.clear();
        click("作废此单据");
        click("确认");
        confirmReceiptIdentity(r.staffId, r.operator);
        until(() -> isolated.receipt(r.id).status.equals("void"));
        await("采购收菜 · 已作废", false);
        assertEquals("未收菜", purchaseStatus(p, isolated.receipts()));
        assertTrue(new File(r.face.path).isFile());
        assertTrue(new File(r.lines.get(0).photo.path).isFile());
        back();
        await("收菜记录", false);
        click("全部");
        click("已作废");
        await("SCQA001  ·  已作废  ·  测试收菜员", false);
    }

    @Test
    public void scaleSdkInputErrorsAndAboutRemainUsable() throws Exception {
        SPManager scaleSettings = SPManager.getInstance();
        scaleSettings.putString("scale_transport", "设备串口");
        scaleSettings.putString("scale_serial_path", "/dev/ttyS999");
        scaleSettings.putString("scale_baud", "9600");
        click("电子秤");
        await("/dev/ttyS999", false);
        tap(current().findViewById(R.id.settingsBaud));
        click("19200");
        await("19200", false);
        assertEquals("9600", scaleSettings.getString("scale_baud", ""));
        click("保存串口参数");
        assertEquals("19200", scaleSettings.getString("scale_baud", ""));
        assertEquals("/dev/ttyS999", scaleSettings.getString("scale_serial_path", ""));
        tap(current().findViewById(R.id.settingsProtocol));
        click("衡顶");
        await("衡顶", false);
        assertEquals("恒定", scaleSettings.getString("scale_protocol", ""));
        click("连接并查看重量");
        SystemClock.sleep(500);
        await("实时重量", false);
        back();
        SPManager.getInstance().putSdkConnection(SPManager.SdkConnectionMode.LOCAL_AIDL, "127.0.0.1");
        click("SDK 连接");
        click("局域网 WS");
        assertEquals("127.0.0.1", ((EditText) await("SDK 设备 IP", true)).getText().toString());
        String savedUrl = SPManager.getInstance().getString("sdk_url", "");
        type("SDK 设备 IP", "256.1.1.1");
        click("保存连接");
        assertEquals(savedUrl, SPManager.getInstance().getString("sdk_url", ""));
        click("本机 AIDL");
        assertFalse(SPManager.getInstance().getBoolean("sdk_lan"));
        assertEquals(savedUrl, SPManager.getInstance().getString("sdk_url", ""));
        back();
        click("关于设备");
        await("关于火眼收菜", false);
        shot("about-landscape");
    }

    @Test
    public void sdkConnectionDraftRestoreDiscardAndSaveMatchRetailFlow() throws Exception {
        SPManager sp = SPManager.getInstance();
        sp.putSdkConnection(SPManager.SdkConnectionMode.LOCAL_AIDL, "192.168.1.20");
        click("SDK 连接");
        click("局域网 WS");
        assertFullyVisible(R.id.wsProbe);
        assertFullyVisible(R.id.wsDiscover);
        assertFullyVisible(R.id.confirm);
        assertFullyVisible(R.id.sdkDiscoveryCard);
        type("SDK 设备 IP", "192.168.1.21");
        recreateCurrent();
        await("保存连接", false);
        assertEquals("192.168.1.21", ((EditText) await("SDK 设备 IP", true)).getText().toString());
        assertFalse(sp.getBoolean("sdk_lan"));
        shot("sdk-lan-draft-landscape");
        back();
        click("放弃修改并退出");
        await("火眼收菜", false);
        assertEquals("192.168.1.20", sp.getString("sdk_lan_ip", ""));
        click("SDK 连接");
        click("局域网 WS");
        type("SDK 设备 IP", "256.1.1.1");
        back();
        click("保存配置");
        await("保存连接", false);
        assertFalse(sp.getBoolean("sdk_lan"));
        type("SDK 设备 IP", "192.168.001.021");
        back();
        click("保存配置");
        await("火眼收菜", false);
        assertTrue(sp.getBoolean("sdk_lan"));
        assertEquals("ws://192.168.1.21:18086/ws", sp.getString("sdk_url", ""));
        click("SDK 连接");
        await("保存连接", false);
        assertEquals("192.168.1.21", ((EditText) await("SDK 设备 IP", true)).getText().toString());
        click("本机 AIDL");
        assertFalse(current().findViewById(R.id.sdkActions).isShown());
        assertFalse(current().findViewById(R.id.sdkLanContent).isShown());
        assertFalse(sp.getBoolean("sdk_lan"));
        assertEquals(SPManager.SdkConnectionMode.LOCAL_AIDL, sp.getSdkConnectionMode());
        assertEquals("192.168.1.21", sp.getString("sdk_lan_ip", ""));
        shot("sdk-local-landscape");
    }

    @Test
    public void sdkConnectionProbeAndCancelledDiscoveryNeverSaveDraft() throws Exception {
        SPManager sp = SPManager.getInstance();
        sp.putSdkConnection(SPManager.SdkConnectionMode.LOCAL_AIDL, "192.168.1.20");
        Map<String, ?> before = new HashMap<>(app.getSharedPreferences("receipt_device", 0).getAll());
        click("SDK 连接");
        click("局域网 WS");
        type("SDK 设备 IP", "127.0.0.1");
        click("测试连接");
        until(() -> {
            final boolean[] done = {false};
            Activity activity = current();
            instrument.runOnMainSync(() -> done[0] = activity.findViewById(R.id.wsProbe).isEnabled());
            return done[0];
        });
        assertEquals(before, app.getSharedPreferences("receipt_device", 0).getAll());
        shot("sdk-lan-real-probe-landscape");
        click("局域网探测");
        click("本机 AIDL");
        assertFalse(sp.getBoolean("sdk_lan"));
        assertEquals(before, app.getSharedPreferences("receipt_device", 0).getAll());
        assertFalse(current().findViewById(R.id.sdkLanContent).isShown());
        assertFullyVisible(R.id.sdkLocalContent);
    }

    @Test
    public void sdkDiscoveryCompletesWithinBoundAndKeepsConfiguration() throws Exception {
        SPManager sp = SPManager.getInstance();
        sp.putSdkConnection(SPManager.SdkConnectionMode.LOCAL_AIDL, "127.0.0.1");
        Map<String, ?> before = new HashMap<>(app.getSharedPreferences("receipt_device", 0).getAll());
        click("SDK 连接");
        click("局域网 WS");
        click("局域网探测");
        long deadline = SystemClock.uptimeMillis() + 28000;
        final boolean[] done = {false};
        while (!done[0] && SystemClock.uptimeMillis() < deadline) {
            Activity activity = current();
            instrument.runOnMainSync(() -> done[0] = activity.findViewById(R.id.wsDiscover).isEnabled());
            SystemClock.sleep(80);
        }
        assertTrue("局域网扫描未在限定时间内结束", done[0]);
        assertEquals(before, app.getSharedPreferences("receipt_device", 0).getAll());
        shot("sdk-lan-discovery-complete");
        click("本机 WS");
    }

    @Test
    public void learningWorkspaceQueriesPagesCapturesDeletesAndSwitches() throws Exception {
        shell("pm grant " + app.getPackageName() + " android.permission.CAMERA");
        Master first = master("material", "000123", "白菜");
        Master second = master("material", "000124", "生菜");
        SPManager sp = SPManager.getInstance();
        sp.putString("material_camera_type", "UVC");
        sp.putString("material_camera_id", "");
        sp.putString("material_resolution", "1280*720");
        try (LearningSdkStub sdk = new LearningSdkStub(first.code)) {
            sdk.detectMaterial = true;
            sp.putString("sdk_url", sdk.endpoint());
            click("物料管理");
            await("新增", false);
            EditText search = current().findViewById(R.id.managementSearch);
            instrument.runOnMainSync(() -> search.setText(first.code));
            click("学习管理");
            await("已学图片", false);
            acceptUsbPermissionIfShown();
            waitForCameraFrame();
            until(() -> learningImageCount() == 24);
            assertLearningGeometry();
            shot("learning-workspace-samples");
            click("上拉加载更多图片");
            until(() -> learningImageCount() == 30);
            click("切换物料");
            await("2 种物料", false);
            tap(await("生菜 [000124]", true));
            click("确认选择");
            await(app.getString(R.string.receipt_learning_selected, second.code, second.name), false);
            until(() -> learningImageCount() == 0);
            await("暂无学习数据", false);
            Activity emptyActivity = current();
            instrument.runOnMainSync(() -> {
                assertTrue(emptyActivity.findViewById(R.id.learningEmptyIcon).isShown());
                assertFalse(emptyActivity.findViewById(R.id.learningEmptyRetry).isShown());
                assertNull(find(emptyActivity.getWindow().getDecorView(), "保存学习", false));
            });
            shot("learning-no-data");
            sdk.queryCode = -100;
            recreateCurrent();
            await(app.getString(R.string.receipt_learning_selected, second.code, second.name), false);
            await("学习数据暂不可用", false);
            sdk.queryCode = 0;
            click("重新加载");
            await("暂无学习数据", false);
            acceptUsbPermissionIfShown();
            waitForCameraFrame();
            click("拍照学习");
            until(() -> learningImageCount() == 1);
            assertNotNull(sdk.captured);
            assertNotNull(android.graphics.BitmapFactory.decodeByteArray(sdk.captured, 0, sdk.captured.length));
            await("本次拍照", false);
            shot("learning-workspace-captured");
            // 拍照已写入 SDK；无需保存按钮，退出重进按实际样本重建。
            back();
            await("物料管理", false);
            EditText secondSearch = current().findViewById(R.id.managementSearch);
            instrument.runOnMainSync(() -> secondSearch.setText(second.code));
            click("学习管理");
            await(app.getString(R.string.receipt_learning_selected, second.code, second.name), false);
            until(() -> learningImageCount() == 1);
            acceptUsbPermissionIfShown();
            waitForCameraFrame();
            assertEquals(31, sdk.samples.size());
            Activity reenteredActivity = current();
            instrument.runOnMainSync(() -> assertNull(find(reenteredActivity.getWindow().getDecorView(), "本次拍照", false)));
            sdk.learnCode = -31;
            click("拍照学习");
            waitForCameraFrame();
            assertEquals(1, learningImageCount());
            assertEquals(31, sdk.samples.size());
            tap(await("删除这张学习图片", true));
            click("取消");
            assertEquals(31, sdk.samples.size());
            tap(await("删除这张学习图片", true));
            click("确认");
            until(() -> learningImageCount() == 0);
            await("暂无学习数据", false);
            assertEquals(30, sdk.samples.size());
            click("切换物料");
            await("2 种物料", false);
            tap(await("白菜 [000123]", true));
            click("确认选择");
            until(() -> learningImageCount() == 24);
            click("遗忘");
            click("取消");
            assertEquals(30, sdk.samples.size());
            click("遗忘");
            click("确认");
            until(() -> learningImageCount() == 0);
            await("暂无学习数据", false);
            assertTrue(sdk.samples.isEmpty());
            assertEquals(first.code, isolated.master(first.id).code);
            assertEquals(second.name, isolated.master(second.id).name);
            assertTrue(isolated.receipts().isEmpty());
            assertFalse(new File(app.getFilesDir(), "evidence/learning-" + first.id).exists());
            back();
            await("物料管理", false);
            assertFalse(cc.huoyan.receipt.device.camera.CameraController.getInstance().isCameraOpen());
        }
    }

    private int learningImageCount() {
        final int[] count = {-1};
        Activity activity = current();
        if (activity != null) instrument.runOnMainSync(() -> {
            androidx.recyclerview.widget.RecyclerView list = activity.findViewById(R.id.picRecycler);
            if (list != null) count[0] = list.getAdapter().getItemCount();
        });
        return count[0];
    }

    private void assertLearningGeometry() {
        Activity activity = current();
        instrument.runOnMainSync(() -> {
            View stage = activity.findViewById(R.id.learningCameraStage);
            View frame = ((ViewGroup) stage).getChildAt(0);
            assertEquals(16f / 9f, (float) frame.getWidth() / frame.getHeight(), 0.01f);
            ViewGroup bar = activity.findViewById(R.id.learningActions);
            for (int id : new int[]{R.id.capture, R.id.clearStudy}) {
                TextView button = activity.findViewById(id);
                assertEquals(android.view.Gravity.CENTER, button.getGravity());
                android.graphics.Rect visible = new android.graphics.Rect();
                assertTrue(button.getGlobalVisibleRect(visible));
                assertEquals(button.getWidth(), visible.width());
                assertEquals(button.getHeight(), visible.height());
                assertTrue(bar.getHeight() >= button.getHeight());
            }
            View images = activity.findViewById(R.id.learningImagesCard);
            int[] left = new int[2], right = new int[2];
            stage.getLocationOnScreen(left);
            images.getLocationOnScreen(right);
            assertTrue("横屏图片卡片位于取景右侧", right[0] > left[0] + stage.getWidth());
        });
    }

    @Test
    public void learningCameraCancelAndFailureKeepBusinessData() throws Exception {
        shell("pm grant " + app.getPackageName() + " android.permission.CAMERA");
        Master m = master("material", "LEARN01", "学习测试物料");
        evidenceOwners.add("learning-" + m.id);
        SPManager sp = SPManager.getInstance();
        sp.putString("material_camera_type", "UVC");
        sp.putString("material_camera_id", "");
        sp.putString("material_resolution", "640*480");
        sp.putString("sdk_url", "ws://127.0.0.1:1/ws");
        click("物料管理");
        masterRowAction("学习测试物料  ", R.id.materialLearn);
        await("已学图片", false);
        acceptUsbPermissionIfShown();
        waitForCameraFrame();
        assertLearningGeometry();
        shot("learning-sdk-unavailable");
        click("拍照学习");
        waitForCameraFrame();
        assertTrue(isolated.receipts().isEmpty());
        assertFalse(new File(app.getFilesDir(), "evidence/learning-" + m.id).exists());
        back();
        await("物料管理", false);
        assertFalse(cc.huoyan.receipt.device.camera.CameraController.getInstance().isCameraOpen());
        await("新增", false);
    }

    @Test
    public void usbCameraPreviewRolesAndRelease() throws Exception {
        shell("pm grant " + app.getPackageName() + " android.permission.CAMERA");
        SPManager sp = SPManager.getInstance();
        for (String role : new String[]{"material", "face"}) {
            sp.putString(role + "_camera_type", "UVC");
            sp.putString(role + "_camera_id", "");
            sp.putString(role + "_resolution", "640*480");
        }
        click("相机设置");
        acceptUsbPermissionIfShown();
        waitForCameraFrame();
        assertPreviewFits();
        shot("usb-camera-material");
        click("人脸相机");
        acceptUsbPermissionIfShown();
        waitForCameraFrame();
        assertPreviewFits();
        shot("usb-camera-face");
        click("物料相机");
        acceptUsbPermissionIfShown();
        waitForCameraFrame();
        back();
        assertFalse(cc.huoyan.receipt.device.camera.CameraController.getInstance().isCameraOpen());
    }

    private void acceptUsbPermissionIfShown() {
        long deadline = SystemClock.uptimeMillis() + 4000;
        while (SystemClock.uptimeMillis() < deadline) {
            android.view.accessibility.AccessibilityNodeInfo root = instrument.getUiAutomation().getRootInActiveWindow();
            if (root != null) {
                for (android.view.accessibility.AccessibilityNodeInfo button : root.findAccessibilityNodeInfosByViewId("android:id/button1")) {
                    CharSequence label = button.getText();
                    if (label != null && (label.toString().contains("确定") || label.toString().contains("允许") || label.toString().equalsIgnoreCase("OK")))
                        button.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK);
                    button.recycle();
                }
                root.recycle();
            }
            if (cc.huoyan.receipt.device.camera.CameraController.getInstance().isCameraOpen())
                return;
            SystemClock.sleep(100);
        }
    }

    private cc.huoyan.receipt.device.camera.CameraFrame waitForCameraFrame() throws Exception {
        java.util.concurrent.CountDownLatch frame = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.atomic.AtomicReference<cc.huoyan.receipt.device.camera.CameraFrame> captured = new java.util.concurrent.atomic.AtomicReference<>();
        cc.huoyan.receipt.device.camera.CameraController camera = cc.huoyan.receipt.device.camera.CameraController.getInstance();
        camera.addListener("qa-frame", value -> {
            captured.set(value);
            frame.countDown();
        });
        try {
            boolean received = frame.await(10, java.util.concurrent.TimeUnit.SECONDS);
            if (!received) shot("failure-camera-" + SystemClock.uptimeMillis());
            assertTrue("当前设备相机应产生真实图像帧", received);
        } finally {
            camera.removeListener("qa-frame");
        }
        return captured.get();
    }
}
