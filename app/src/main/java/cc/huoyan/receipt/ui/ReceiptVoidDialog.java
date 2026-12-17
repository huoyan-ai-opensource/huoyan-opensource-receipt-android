package cc.huoyan.receipt.ui;

import android.os.Bundle;
import android.util.DisplayMetrics;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;

import cc.huoyan.receipt.R;
import cc.huoyan.receipt.common.ui.BoundedDialogLayout;
import cc.huoyan.receipt.common.ui.ImmersiveDialogFragment;

/**
 * 收集当前单据的作废原因，身份核验及作废仍由工作台执行。
 */
public final class ReceiptVoidDialog extends ImmersiveDialogFragment {
    static final String TAG = "receipt-void";
    static final String RESULT = "receiptVoid";
    private boolean submitted;

    static ReceiptVoidDialog create(String id) {
        ReceiptVoidDialog dialog = new ReceiptVoidDialog();
        Bundle args = new Bundle();
        args.putString("receiptId", id);
        dialog.setArguments(args);
        return dialog;
    }

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup parent, Bundle state) {
        View root = inflater.inflate(R.layout.receipt_void_dialog, parent, false);
        EditText reason = root.findViewById(R.id.voidReason);
        root.findViewById(R.id.cancel).setOnClickListener(v -> dismiss());
        root.findViewById(R.id.confirm).setOnClickListener(v -> {
            if (submitted || getParentFragmentManager().isStateSaved()) return;
            String text = reason.getText().toString().trim();
            if (text.isEmpty()) {
                reason.requestFocus();
                reason.setError(getString(R.string.receipt_ws_enter_a_reason_for_voiding_this_receipt));
                return;
            }
            submitted = true;
            Bundle result = new Bundle(requireArguments());
            result.putString("reason", text);
            dismiss();
            getParentFragmentManager().setFragmentResult(RESULT, result);
        });
        return root;
    }

    @Override
    public void onStart() {
        super.onStart();
        Window window = requireDialog().getWindow();
        if (window == null) return;
        window.setBackgroundDrawableResource(android.R.color.transparent);
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        DisplayMetrics metrics = getResources().getDisplayMetrics();
        int inset = getResources().getDimensionPixelSize(R.dimen.dp_16);
        ((BoundedDialogLayout) requireView()).setMaxHeight(metrics.heightPixels - inset);
        int width = Math.min(metrics.widthPixels - inset, getResources().getDimensionPixelSize(R.dimen.dp_280));
        window.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT);
    }
}
