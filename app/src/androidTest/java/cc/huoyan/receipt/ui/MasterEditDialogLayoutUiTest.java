package cc.huoyan.receipt.ui;

import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.os.SystemClock;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;

import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.function.Predicate;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.io.File;
import java.io.FileOutputStream;

import cc.huoyan.receipt.R;
import cc.huoyan.receipt.common.ui.BoundedDialogLayout;
import cc.huoyan.receipt.common.ui.FormScrollView;
import cc.huoyan.receipt.domain.Records.Master;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * 隔离检查资料表单的完整滚动及真实软键盘避让，不保存测试物料。
 */
@RunWith(AndroidJUnit4.class)
public class MasterEditDialogLayoutUiTest {
    private final Instrumentation instrument = InstrumentationRegistry.getInstrumentation();
    private final Context app = instrument.getTargetContext();

    @Test
    public void unitAndStatusScrollWithAllFieldsInBothOrientations() throws InterruptedException {
        for (int orientation : new int[]{Configuration.ORIENTATION_PORTRAIT, Configuration.ORIENTATION_LANDSCAPE}) {
            try (ActivityScenario<WorkspaceActivity> page = ActivityScenario.launch(
                    new Intent(app, WorkspaceActivity.class).putExtra("target", "material"))) {
                page.onActivity(activity -> activity.setRequestedOrientation(
                        orientation == Configuration.ORIENTATION_PORTRAIT
                                ? ActivityInfo.SCREEN_ORIENTATION_PORTRAIT : ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE));
                await(page, activity -> !activity.busy
                                && activity.getResources().getConfiguration().orientation == orientation,
                        "资料页面须完成横竖屏切换");
                openEditor(page);
                page.onActivity(activity -> screenshot(editor(activity).requireDialog().getWindow().getDecorView(),
                        "master-material-normal-" + orientation));
                int[] expectedViewport = {0};
                page.onActivity(activity -> {
                    BoundedDialogLayout root = (BoundedDialogLayout) editor(activity).requireView();
                    FormScrollView scroll = root.findViewById(R.id.masterFormScroll);
                    View options = (View) root.findViewById(R.id.masterUnitGroup).getParent();
                    int spacing = root.getResources().getDimensionPixelSize(R.dimen.dp_8);
                    expectedViewport[0] = options.getHeight() + scroll.getChildAt(0).getPaddingBottom() + spacing;
                    // 使用真实已初始化弹窗的测量值，保留选项行空间并强制整个表单产生滚动。
                    root.requestFocus();
                    root.setMaxHeight(root.getHeight() - scroll.getHeight() + expectedViewport[0]);
                });
                await(page, activity -> {
                    FormScrollView scroll = editor(activity).requireView().findViewById(R.id.masterFormScroll);
                    return scroll.getHeight() > 0 && scroll.getHeight() <= expectedViewport[0]
                            && scroll.getChildAt(0).getHeight() > scroll.getHeight();
                }, "受限高度下表单须保留选项行并产生滚动");
                CountDownLatch settledFrame = new CountDownLatch(1);
                page.onActivity(activity -> {
                    FormScrollView scroll = editor(activity).requireView().findViewById(R.id.masterFormScroll);
                    scroll.scrollTo(0, 0);
                    scroll.postOnAnimation(() -> scroll.postOnAnimation(settledFrame::countDown));
                });
                assertTrue("回到表单顶部后须完成窗口帧布局", settledFrame.await(5, TimeUnit.SECONDS));
                page.onActivity(activity -> {
                    View root = editor(activity).requireView();
                    FormScrollView scroll = root.findViewById(R.id.masterFormScroll);
                    View unit = root.findViewById(R.id.masterUnit);
                    View status = root.findViewById(R.id.masterEnabled);
                    View actions = root.findViewById(R.id.masterDialogActions);
                    int beforeScroll = scroll.getScrollY();
                    assertEquals("滚动前须从表单顶部记录坐标", 0, beforeScroll);
                    int unitBefore = screenTop(unit);
                    int statusBefore = screenTop(status);
                    int actionsBefore = screenTop(actions);
                    int viewportHeight = scroll.getHeight() - scroll.getPaddingTop() - scroll.getPaddingBottom();
                    int bottomRange = Math.max(0, scroll.getChildAt(0).getHeight() - viewportHeight);
                    // 传入真实滚动范围，避免旧版 ScrollView 的 n + viewport 整数溢出。
                    scroll.scrollTo(0, bottomRange);
                    int distance = scroll.getScrollY() - beforeScroll;
                    assertEquals("滚动须到达内容实际底部", bottomRange, scroll.getScrollY());
                    assertTrue("受限高度下完整资料表单须能滚动", distance > 0);
                    assertEquals("单位须与输入字段一起滚动", distance, unitBefore - screenTop(unit));
                    assertEquals("状态须与输入字段一起滚动", distance, statusBefore - screenTop(status));
                    assertEquals("取消和保存按钮须固定", actionsBefore, screenTop(actions));
                    assertCompleteVisible("滚动到底后单位须完整可见", unit);
                    assertCompleteVisible("滚动到底后状态须完整可见", status);
                    assertTrue("固定操作区须位于表单下方", screenTop(scroll) + scroll.getHeight() <= screenTop(actions));
                    screenshot(editor(activity).requireDialog().getWindow().getDecorView(),
                            "master-options-" + orientation);
                    editor(activity).close();
                });
            }
        }
    }

    @Test
    public void keyboardKeepsLastInputAndFixedActionsVisible() {
        try (ActivityScenario<WorkspaceActivity> page = ActivityScenario.launch(
                new Intent(app, WorkspaceActivity.class).putExtra("target", "material"))) {
            await(page, activity -> !activity.busy, "资料页面须先完成加载");
            openEditor(page);
            page.onActivity(activity -> {
                MasterEditDialog dialog = editor(activity);
                assertEquals(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE,
                        dialog.requireDialog().getWindow().getAttributes().softInputMode
                                & WindowManager.LayoutParams.SOFT_INPUT_MASK_ADJUST);
                assertFalse("弹窗全屏标志不能阻止键盘缩放",
                        (dialog.requireDialog().getWindow().getAttributes().flags
                                & WindowManager.LayoutParams.FLAG_FULLSCREEN) != 0);
                EditText price = dialog.requireView().findViewById(R.id.masterPrice).findViewById(R.id.fieldInput);
                price.requestFocus();
                ((InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE))
                        .showSoftInput(price, InputMethodManager.SHOW_IMPLICIT);
            });
            await(page, activity -> {
                MasterEditDialog dialog = editor(activity);
                WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(dialog.requireView());
                return insets != null && insets.isVisible(WindowInsetsCompat.Type.ime());
            }, "验证环境须显示真实软键盘");
            await(page, activity -> {
                View root = editor(activity).requireView();
                View price = root.findViewById(R.id.masterPrice).findViewById(R.id.fieldInput);
                Rect visible = new Rect();
                root.getWindowVisibleDisplayFrame(visible);
                return insideWindow(visible, price) && insideWindow(visible, root.findViewById(R.id.masterSave))
                        && insideWindow(visible, root.findViewById(R.id.masterCancel));
            }, "键盘弹出后末尾输入框及保存、取消按钮须完整可见");
            String requested = InstrumentationRegistry.getArguments().getString("receiptCaptureDirectory", "");
            if (!requested.isEmpty()) {
                Bitmap screen = instrument.getUiAutomation().takeScreenshot();
                assertTrue("真实键盘截图须可读取", screen != null);
                saveScreenshot(screen, "master-price-keyboard-full");
            }
            page.onActivity(activity -> {
                screenshot(editor(activity).requireDialog().getWindow().getDecorView(), "master-price-keyboard");
                editor(activity).close();
            });
        }
    }

    private static MasterEditDialog editor(WorkspaceActivity activity) {
        return (MasterEditDialog) activity.getSupportFragmentManager().findFragmentByTag(MasterEditDialog.TAG);
    }

    private static int screenTop(View view) {
        int[] location = new int[2];
        view.getLocationOnScreen(location);
        return location[1];
    }

    private static void assertCompleteVisible(String message, View view) {
        Rect visible = new Rect();
        assertTrue(message, view.getGlobalVisibleRect(visible));
        assertEquals(message + "（宽度）", view.getWidth(), visible.width());
        assertEquals(message + "（高度）", view.getHeight(), visible.height());
    }

    private void openEditor(ActivityScenario<WorkspaceActivity> page) {
        page.onActivity(activity -> {
            Master material = new Master();
            material.name = "仅验证表单布局";
            material.specification = "不保存测试数据";
            MasterEditDialog.create(material, false, "material")
                    .showNow(activity.getSupportFragmentManager(), MasterEditDialog.TAG);
        });
        await(page, activity -> editor(activity) != null && editor(activity).getView() != null
                        && editor(activity).requireView().getHeight() > 0,
                "资料弹窗须完成真实窗口布局");
    }

    private void screenshot(View decor, String name) {
        String requested = InstrumentationRegistry.getArguments().getString("receiptCaptureDirectory", "");
        if (requested.isEmpty()) return;
        Bitmap image = Bitmap.createBitmap(decor.getWidth(), decor.getHeight(), Bitmap.Config.ARGB_8888);
        decor.draw(new Canvas(image));
        saveScreenshot(image, name);
    }

    private void saveScreenshot(Bitmap image, String name) {
        try {
            String requested = InstrumentationRegistry.getArguments().getString("receiptCaptureDirectory", "");
            File directory = new File(requested);
            if (!directory.isAbsolute())
                directory = new File(app.getExternalFilesDir(null), requested);
            assertTrue(directory.isDirectory() || directory.mkdirs());
            try (FileOutputStream output = new FileOutputStream(new File(directory, name + ".png"))) {
                assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, output));
            }
        } catch (Exception failure) {
            throw new AssertionError("保存资料弹窗截图失败", failure);
        } finally {
            image.recycle();
        }
    }

    private static boolean insideWindow(Rect visible, View view) {
        int[] location = new int[2];
        view.getLocationOnScreen(location);
        return visible.contains(location[0], location[1], location[0] + view.getWidth(), location[1] + view.getHeight());
    }

    private static void await(ActivityScenario<WorkspaceActivity> page, Predicate<WorkspaceActivity> condition,
                              String failure) {
        long deadline = SystemClock.elapsedRealtime() + 10_000;
        do {
            boolean[] accepted = {false};
            page.onActivity(activity -> accepted[0] = condition.test(activity));
            if (accepted[0]) return;
            SystemClock.sleep(50);
        } while (SystemClock.elapsedRealtime() < deadline);
        throw new AssertionError(failure);
    }
}
