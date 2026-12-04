package cc.huoyan.receipt.data;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Rect;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.Spinner;
import android.widget.TextView;

import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentActivity;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.lang.reflect.Field;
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
import cc.huoyan.receipt.domain.Records.Master;
import cc.huoyan.receipt.ui.MaintenanceActivity;
import cc.huoyan.receipt.ui.ReceiptText;
import cc.huoyan.receipt.ui.WorkspaceActivity;

import static androidx.test.espresso.Espresso.onData;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.matcher.RootMatchers.isPlatformPopup;
import static org.hamcrest.Matchers.is;
import static org.junit.Assert.*;

/**
 * 英文页面实际选择、重建和保存回归；隔离资料库，不调用识别或写入真实 SDK。
 */
@RunWith(AndroidJUnit4.class)
public final class EnglishUiTest {
    private final Instrumentation instrument = InstrumentationRegistry.getInstrumentation();

    @Test
    public void englishRuntimeMessagesTranslateNestedDetailsAndCameraLabelsWithoutChangingBusinessNames() throws Exception {
        try (Fixture fixture = new Fixture("en")) {
            Context context = LocalePreference.wrap(fixture.app);
            assertEquals("Rear camera 0", ReceiptText.message(context, "后置摄像头 0"));
            assertEquals("Front camera 1", ReceiptText.message(context, "前置摄像头 1"));
            assertEquals("Built-in camera external", ReceiptText.message(context, "系统摄像头 external"));
            assertEquals("Could not open the built-in camera: The built-in camera timed out",
                    ReceiptText.get(R.string.receipt_runtime_camera_open_failed, "原生相机启动超时"));
            assertEquals("Could not open the built-in camera: 外部设备的原始原因",
                    ReceiptText.get(R.string.receipt_runtime_camera_open_failed, "外部设备的原始原因"));
            assertEquals("Face detection landmarks length does not match the detection count",
                    ReceiptText.message(context, "人脸检测 landmarks 长度与条数不符"));
            String licenseFailure = ReceiptText.message(context, "SDK 授权时间字段无效：issued_at");
            assertFalse(hasChinese(licenseFailure));
            assertTrue("动态协议字段须保留", licenseFailure.endsWith("issued_at"));
            assertFalse(hasChinese(ReceiptText.message(context,
                    "称重物料不能与不同物料、规格或单位一起结算，请分开放置后重新识别")));
            assertFalse(hasChinese(ReceiptText.message(context, "电子秤连接已中断，请重新连接")));
            assertEquals("识别之外的业务名称", ReceiptText.message(context, "识别之外的业务名称"));
        }
    }

    @Test
    public void selectingEnglishRecreatesThePageAndFiltersWithStableStoredKeys() throws Exception {
        try (Fixture fixture = new Fixture("zh")) {
            instrument.startActivitySync(new Intent(fixture.app, MaintenanceActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
            MaintenanceActivity original = await(MaintenanceActivity.class,
                    page -> page.findViewById(R.id.maintenanceLanguage) != null);
            tap(original.findViewById(R.id.maintenanceLanguage));
            await(MaintenanceActivity.class, page -> option(page, "selectOption", R.id.selectOptions, 2) != null);
            View[] english = {null};
            instrument.runOnMainSync(() -> {
                english[0] = option(original, "selectOption", R.id.selectOptions, 2);
                assertEquals("English", ((TextView) english[0]).getText().toString());
            });
            tap(english[0]);
            MaintenanceActivity recreated = await(MaintenanceActivity.class, page -> page != original
                    && page.findViewById(R.id.maintenanceLanguageValue) != null
                    && "English".contentEquals(((TextView) page.findViewById(R.id.maintenanceLanguageValue)).getText()));
            assertEquals("en", LocalePreference.get(fixture.app));
            instrument.runOnMainSync(() -> {
                assertEquals("en", recreated.getResources().getConfiguration().getLocales().get(0).getLanguage());
                assertFalse("维护页标题不能残留中文", hasChinese(text(recreated.findViewById(R.id.navTitle))));
            });

            WorkspaceActivity materials = fixture.openMaterials();
            instrument.runOnMainSync(() -> assertEquals(2, list(materials).getAdapter().getItemCount()));
            tap(materials.findViewById(R.id.managementPricing));
            await(WorkspaceActivity.class, page -> page == materials && option(page, "choice", R.id.choiceList, 2) != null);
            View[] disabled = {null};
            instrument.runOnMainSync(() -> {
                assertEquals("All", text(option(materials, "choice", R.id.choiceList, 0)));
                assertEquals("Enabled", text(option(materials, "choice", R.id.choiceList, 1)));
                disabled[0] = option(materials, "choice", R.id.choiceList, 2);
                assertEquals("Disabled", text(disabled[0]));
            });
            tap(disabled[0]);
            await(WorkspaceActivity.class, page -> page == materials && list(page).getAdapter().getItemCount() == 1
                    && row(page, fixture.disabled.name) != null);
            instrument.runOnMainSync(() -> {
                assertEquals("Disabled", text(materials.findViewById(R.id.managementPricing)));
                assertEquals("停用", field(materials, "statusFilter"));
                assertTrue(text(row(materials, fixture.disabled.name).findViewById(R.id.recordTitle)).contains("[Disabled]"));
                assertFalse("停用物料不允许进入学习", row(materials, fixture.disabled.name).findViewById(R.id.materialLearn).isEnabled());
            });
            assertEquals("过滤只改变显示，不能修改资料", 2, fixture.isolated.masters().size());
            assertFalse(fixture.isolated.master(fixture.disabled.id).enabled);
            assertTrue(fixture.isolated.master(fixture.active.id).enabled);
        }
    }

    @Test
    public void englishUnitSelectionAndPriceErrorsSurviveRecreationWithoutChangingDataCodes() throws Exception {
        try (Fixture fixture = new Fixture("en")) {
            WorkspaceActivity original = fixture.openMaterials();
            openEditor(original, fixture.active.name);
            tap(dialog(original).findViewById(R.id.masterUnit));
            // Spinner 下拉菜单使用独立 PopupWindow，不能让 Espresso 选到失去焦点的 Activity 根窗口。
            onData(is("jin")).inRoot(isPlatformPopup()).perform(click());
            instrument.runOnMainSync(() -> input(dialog(original), R.id.masterPrice).setText("12.345"));
            tap(dialog(original).findViewById(R.id.masterSave));
            await(WorkspaceActivity.class, page -> page == original && input(dialog(page), R.id.masterPrice).getError() != null);
            instrument.runOnMainSync(() -> {
                assertEquals("Enter a nonnegative unit price with up to two decimal places",
                        input(dialog(original), R.id.masterPrice).getError().toString());
                assertEquals("jin", ((Spinner) dialog(original).findViewById(R.id.masterUnit)).getSelectedItem());
                original.recreate();
            });
            WorkspaceActivity recreated = await(WorkspaceActivity.class, page -> page != original && dialog(page) != null
                    && input(dialog(page), R.id.masterPrice).getError() != null);
            instrument.runOnMainSync(() -> {
                assertEquals("12.345", input(dialog(recreated), R.id.masterPrice).getText().toString());
                assertEquals("jin", ((Spinner) dialog(recreated).findViewById(R.id.masterUnit)).getSelectedItem());
                assertFalse(hasChinese(input(dialog(recreated), R.id.masterPrice).getError().toString()));
            });
            assertEquals("非法输入及重建不能提前落库", "kg", fixture.isolated.master(fixture.active.id).unit);
            assertEquals(1234L, fixture.isolated.master(fixture.active.id).priceFen);
            instrument.runOnMainSync(() -> input(dialog(recreated), R.id.masterPrice).setText("7.50"));
            tap(dialog(recreated).findViewById(R.id.masterSave));
            await(WorkspaceActivity.class, page -> page == recreated && dialog(page) == null
                    && row(page, fixture.active.name) != null
                    && text(row(page, fixture.active.name).findViewById(R.id.recordDetail)).contains("¥7.50 / jin")
                    && page.getSupportFragmentManager().findFragmentByTag("work") == null);
            Master byWeight = fixture.isolated.master(fixture.active.id);
            assertEquals("斤", byWeight.unit);
            assertEquals(750L, byWeight.priceFen);
            assertEquals(fixture.active.name, byWeight.name);

            openEditor(recreated, fixture.active.name);
            tap(dialog(recreated).findViewById(R.id.masterUnit));
            onData(is("pcs")).inRoot(isPlatformPopup()).perform(click());
            instrument.runOnMainSync(() -> ((CompoundButton) dialog(recreated).findViewById(R.id.masterEnabled)).setChecked(false));
            instrument.runOnMainSync(() -> assertEquals("Disabled", text(dialog(recreated).findViewById(R.id.masterEnabledText))));
            tap(dialog(recreated).findViewById(R.id.masterSave));
            await(WorkspaceActivity.class, page -> page == recreated && dialog(page) == null
                    && row(page, fixture.active.name) != null
                    && text(row(page, fixture.active.name).findViewById(R.id.recordDetail)).contains("¥7.50 / pcs")
                    && page.getSupportFragmentManager().findFragmentByTag("work") == null);
            Master counted = fixture.isolated.master(fixture.active.id);
            assertEquals("英文 pcs 不能写入单位编码", "个", counted.unit);
            assertEquals(750L, counted.priceFen);
            assertEquals(fixture.active.code, counted.code);
            assertEquals("用户物料名必须保留原文", fixture.active.name, counted.name);
            assertFalse(counted.enabled);
        }
    }

    private void openEditor(WorkspaceActivity page, String name) {
        View[] edit = {null};
        instrument.runOnMainSync(() -> edit[0] = row(page, name).findViewById(R.id.materialEdit));
        tap(edit[0]);
        await(WorkspaceActivity.class, current -> current == page && dialog(page) != null);
    }

    private static RecyclerView list(WorkspaceActivity page) {
        return page.findViewById(R.id.managementList);
    }

    private static View row(WorkspaceActivity page, String name) {
        RecyclerView list = list(page);
        if (list == null || list.getAdapter() == null) return null;
        for (int position = 0; position < list.getAdapter().getItemCount(); position++) {
            RecyclerView.ViewHolder holder = list.findViewHolderForAdapterPosition(position);
            if (holder != null && text(holder.itemView.findViewById(R.id.recordTitle)).startsWith(name))
                return holder.itemView;
        }
        return null;
    }

    private static View option(FragmentActivity page, String tag, int listId, int position) {
        Fragment fragment = page.getSupportFragmentManager().findFragmentByTag(tag);
        if (fragment == null || fragment.getView() == null) return null;
        RecyclerView list = fragment.requireView().findViewById(listId);
        RecyclerView.ViewHolder holder = list.findViewHolderForAdapterPosition(position);
        return holder == null ? null : holder.itemView;
    }

    private static View dialog(WorkspaceActivity page) {
        Fragment fragment = page.getSupportFragmentManager().findFragmentByTag("master-editor");
        return fragment == null ? null : fragment.getView();
    }

    private static EditText input(View root, int group) {
        return root.findViewById(group).findViewById(R.id.fieldInput);
    }

    private static String text(View view) {
        return ((TextView) view).getText().toString();
    }

    private static boolean hasChinese(String text) {
        return text.matches(".*[\\u4e00-\\u9fff].*");
    }

    private static Object field(WorkspaceActivity page, String name) {
        try {
            Field field = WorkspaceActivity.class.getDeclaredField(name);
            field.setAccessible(true);
            return field.get(page);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }

    private <T extends Activity> T await(Class<T> type, Predicate<T> ready) {
        long deadline = SystemClock.uptimeMillis() + 15000;
        Activity[] result = {null};
        while (SystemClock.uptimeMillis() < deadline) {
            instrument.runOnMainSync(() -> {
                for (Activity page : ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED))
                    if (type.isInstance(page) && ready.test(type.cast(page))) result[0] = page;
            });
            if (result[0] != null) return type.cast(result[0]);
            SystemClock.sleep(80);
        }
        throw new AssertionError("英文回归页面未就绪：" + type.getSimpleName());
    }

    private void tap(View view) {
        Rect bounds = new Rect();
        instrument.runOnMainSync(() -> {
            assertNotNull(view);
            view.requestRectangleOnScreen(new Rect(0, 0, view.getWidth(), view.getHeight()), true);
        });
        SystemClock.sleep(300);
        instrument.runOnMainSync(() -> {
            int[] position = new int[2];
            view.getLocationOnScreen(position);
            bounds.set(position[0], position[1], position[0] + view.getWidth(), position[1] + view.getHeight());
            Rect available = new Rect();
            view.getWindowVisibleDisplayFrame(available);
            assertTrue("控件必须位于可点击区域", view.isShown() && bounds.intersect(available));
        });
        long now = SystemClock.uptimeMillis();
        MotionEvent down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, bounds.centerX(), bounds.centerY(), 0);
        MotionEvent up = MotionEvent.obtain(now, now + 60, MotionEvent.ACTION_UP, bounds.centerX(), bounds.centerY(), 0);
        try {
            instrument.sendPointerSync(down);
            instrument.sendPointerSync(up);
        } finally {
            down.recycle();
            up.recycle();
        }
    }

    private final class Fixture implements AutoCloseable {
        final ReceiptApplication app = (ReceiptApplication) instrument.getTargetContext().getApplicationContext();
        final ReceiptStore original = app.store;
        final String originalLanguage = LocalePreference.get(app);
        final SharedPreferences language = app.getSharedPreferences("receipt_language", 0);
        final Map<String, ?> originalLanguageValues = new HashMap<>(language.getAll());
        final String database = "english-ui-" + UUID.randomUUID() + ".db";
        final ReceiptStore isolated = new ReceiptStore(app, database);
        final Master active = new Master();
        final Master disabled = new Master();

        Fixture(String mode) throws Exception {
            app.worker.submit(() -> {
            }).get(15, TimeUnit.SECONDS);
            app.store = isolated;
            instrument.runOnMainSync(() -> LocalePreference.set(app, mode));
            active.code = "ENACTIVE";
            active.name = "保留中文物料名";
            active.priceFen = 1234;
            disabled.code = "ENDISABLED";
            disabled.name = "停用中文物料名";
            disabled.enabled = false;
            app.worker.submit(() -> {
                isolated.saveMaster(active);
                isolated.saveMaster(disabled);
            }).get(15, TimeUnit.SECONDS);
        }

        WorkspaceActivity openMaterials() {
            instrument.startActivitySync(new Intent(app, WorkspaceActivity.class).putExtra("target", "material")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
            return await(WorkspaceActivity.class, page -> list(page) != null && list(page).getAdapter() != null
                    && list(page).getAdapter().getItemCount() == 2 && row(page, active.name) != null);
        }

        @Override
        public void close() throws Exception {
            instrument.runOnMainSync(() -> {
                for (Stage stage : new Stage[]{Stage.RESUMED, Stage.PAUSED, Stage.STOPPED})
                    for (Activity activity : new ArrayList<>(ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(stage)))
                        if (activity instanceof MaintenanceActivity || activity instanceof WorkspaceActivity)
                            activity.finish();
            });
            instrument.waitForIdleSync();
            try {
                app.worker.submit(() -> {
                }).get(15, TimeUnit.SECONDS);
            } finally {
                app.store = original;
                instrument.runOnMainSync(() -> LocalePreference.set(app, originalLanguage));
                restore(language, originalLanguageValues);
                isolated.close();
                app.deleteDatabase(database);
            }
        }
    }

    private static void restore(SharedPreferences preferences, Map<String, ?> saved) {
        SharedPreferences.Editor editor = preferences.edit().clear();
        for (Map.Entry<String, ?> entry : saved.entrySet()) {
            Object value = entry.getValue();
            String key = entry.getKey();
            if (value instanceof String) editor.putString(key, (String) value);
            else if (value instanceof Boolean) editor.putBoolean(key, (Boolean) value);
            else if (value instanceof Integer) editor.putInt(key, (Integer) value);
            else if (value instanceof Long) editor.putLong(key, (Long) value);
            else if (value instanceof Float) editor.putFloat(key, (Float) value);
            else if (value instanceof Set) {
                Set<String> values = new HashSet<>();
                for (Object item : (Set<?>) value) values.add((String) item);
                editor.putStringSet(key, values);
            }
        }
        assertTrue(editor.commit());
    }
}
