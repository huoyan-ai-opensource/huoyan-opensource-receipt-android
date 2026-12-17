package cc.huoyan.receipt.common.ui;

import android.app.Dialog;
import android.os.Bundle;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.DialogFragment;

/**
 * 沿用 DialogFragment 的主题与生命周期，由弹窗统一管理导航栏和系统键盘。
 */
public abstract class ImmersiveDialogFragment extends DialogFragment {
    @NonNull
    @Override
    public Dialog onCreateDialog(@Nullable Bundle savedInstanceState) {
        return new ImmersiveDialog(requireContext(), getTheme());
    }
}
