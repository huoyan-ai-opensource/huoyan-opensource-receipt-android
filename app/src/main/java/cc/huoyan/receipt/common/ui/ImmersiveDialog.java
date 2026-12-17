package cc.huoyan.receipt.common.ui;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;

/**
 * 弹窗在取得焦点前设置输入法状态，移除窗口前用自己的窗口令牌收起键盘。
 */
public final class ImmersiveDialog extends Dialog {
    public ImmersiveDialog(Context context) {
        this(context, 0);
    }

    public ImmersiveDialog(Context context, int theme) {
        super(context, theme);
        if (context instanceof Activity) setOwnerActivity((Activity) context);
    }

    @Override
    public void show() {
        Window window = getWindow();
        if (window != null && !isShowing()) {
            Activity owner = getOwnerActivity();
            if (owner != null && owner.hasWindowFocus()) {
                WindowUtil.hideKeyboard(owner.getCurrentFocus());
            }
            int mode = window.getAttributes().softInputMode;
            window.setSoftInputMode((mode & ~WindowManager.LayoutParams.SOFT_INPUT_MASK_STATE)
                    | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
            // 表单容器接住初始焦点，仍允许用户点按输入框正常调起系统键盘。
            ViewGroup content = window.findViewById(android.R.id.content);
            View form = content == null ? null : content.getChildAt(0);
            if (form instanceof ViewGroup && form.isFocusableInTouchMode()) form.requestFocus();
        }
        WindowUtil.showImmersive(this, super::show);
    }

    @Override
    public void hide() {
        hideOwnKeyboard();
        super.hide();
    }

    @Override
    public void dismiss() {
        // Dialog 允许从其他线程关闭，窗口操作须一起交给主线程。
        if (Looper.myLooper() != Looper.getMainLooper()) {
            new Handler(Looper.getMainLooper()).post(this::dismiss);
            return;
        }
        hideOwnKeyboard();
        super.dismiss();
    }

    private void hideOwnKeyboard() {
        Window window = getWindow();
        if (window != null && isShowing()) WindowUtil.hideKeyboard(window.peekDecorView());
    }
}
