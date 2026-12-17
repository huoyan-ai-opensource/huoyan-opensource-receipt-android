package cc.huoyan.receipt.common.ui;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.view.View;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;

import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.fragment.app.DialogFragment;

public class WindowUtil {
    public static void hideNavigationBar(Activity activity) {
        hideNavigationBar(activity.getWindow().getDecorView(), View.SYSTEM_UI_FLAG_FULLSCREEN);
    }

    private static void hideNavigationBar(View decor, int extraFlags) {
        // 窗口挂载前先设置兼容标志，挂载后再通知 Android 11 及以上的系统栏控制器。
        int flags = View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY;
        decor.setSystemUiVisibility(decor.getSystemUiVisibility() | flags | extraFlags);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            WindowInsetsController controller = decor.getWindowInsetsController();
            if (controller != null) {
                controller.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                controller.hide(WindowInsets.Type.navigationBars());
            }
        }
    }

    static void showImmersive(Dialog dialog, Runnable show) {
        Window window = dialog.getWindow();
        if (window == null) {
            show.run();
            return;
        }
        int notFocusable = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
        boolean restoreFocus = (window.getAttributes().flags & notFocusable) == 0;
        // 新窗口先继承沉浸状态再取焦点，避免首帧闪出导航栏。保留原有输入法和返回键行为。
        if (restoreFocus) window.addFlags(notFocusable);
        try {
            View decor = window.getDecorView();
            hideNavigationBar(decor, 0);
            if (!decor.isAttachedToWindow()) observeDialog(decor);
            show.run();
            hideNavigationBar(decor, 0);
        } finally {
            if (restoreFocus) window.clearFlags(notFocusable);
        }
    }

    private static void observeDialog(View decor) {
        // 监听只属于本次窗口的视图树，子弹窗关闭后焦点会先回到父弹窗。
        ViewTreeObserver observer = decor.getViewTreeObserver();
        observer.addOnWindowFocusChangeListener(focused -> {
            if (focused) hideNavigationBar(decor, 0);
        });
        // 软键盘收起未必改变焦点，只在可见状态发生转换时恢复沉浸。
        observer.addOnGlobalLayoutListener(new ViewTreeObserver.OnGlobalLayoutListener() {
            private boolean keyboardVisible;

            @Override
            public void onGlobalLayout() {
                WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(decor);
                if (insets == null) return;
                boolean visible = insets.isVisible(WindowInsetsCompat.Type.ime());
                boolean closed = keyboardVisible && !visible;
                keyboardVisible = visible;
                if (closed && decor.hasWindowFocus()) hideNavigationBar(decor, 0);
            }
        });
    }

    /**
     * Spinner 的下拉窗口由系统创建，在选项挂载后才能取得它自己的根视图。
     */
    public static void hideDropDownNavigation(View row) {
        row.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(View view) {
                hideNavigationBar(view.getRootView(), 0);
            }

            @Override
            public void onViewDetachedFromWindow(View view) {
            }
        });
    }

    public static void setDialogFragmentBackground(DialogFragment dialogFragment, ColorDrawable colorDrawable) {
        Dialog dialog = dialogFragment.getDialog();
        if (dialog != null) {
            Window window = dialog.getWindow();
            if (window != null) {
                window.setBackgroundDrawable(colorDrawable);
            }
        }
    }

    /**
     * 只收起指定窗口的输入法，不延迟到下一个弹窗取得焦点后再操作。
     */
    public static void hideKeyboard(View view) {
        if (view == null || view.getWindowToken() == null) return;
        InputMethodManager imm = (InputMethodManager) view.getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(view.getWindowToken(), 0);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && view.hasWindowFocus()) {
            WindowInsetsController controller = view.getWindowInsetsController();
            if (controller != null) controller.hide(WindowInsets.Type.ime());
        }
    }
}
