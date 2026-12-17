package cc.huoyan.receipt.common.ui;

import android.app.Dialog;

import androidx.fragment.app.DialogFragment;

/**
 * 在 DialogFragment 首次显示和恢复时，先为弹窗自己的窗口隐藏底部导航栏。
 */
public abstract class ImmersiveDialogFragment extends DialogFragment {
    @Override
    public void onStart() {
        Dialog dialog = getDialog();
        if (dialog == null) {
            super.onStart();
            return;
        }
        WindowUtil.showImmersive(dialog, super::onStart);
    }
}
