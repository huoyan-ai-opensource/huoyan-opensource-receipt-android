package cc.huoyan.receipt.ui;

import android.content.DialogInterface;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.TextView;


import cc.huoyan.receipt.R;
import cc.huoyan.receipt.common.ui.ImmersiveDialogFragment;

/**
 * 单笔草稿明细删除确认，绑定单据和明细主键，重建后也不影响其他行。
 */
public final class ReceiptLineDeleteDialog extends ImmersiveDialogFragment {
    static final String TAG = "receipt-line-delete";
    static final String RESULT = "receiptLineDelete";
    static final String DISMISS = "receiptLineDeleteDismiss";
    private boolean submitted;

    static ReceiptLineDeleteDialog create(String receiptId, String lineId, String name) {
        ReceiptLineDeleteDialog dialog = new ReceiptLineDeleteDialog();
        Bundle args = new Bundle();
        args.putString("receiptId", receiptId);
        args.putString("lineId", lineId);
        args.putString("name", name);
        dialog.setArguments(args);
        return dialog;
    }

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup parent, Bundle state) {
        View root = inflater.inflate(R.layout.dialog_alert, parent, false);
        ((TextView) root.findViewById(R.id.title)).setText(R.string.receiving_line_delete_title);
        ((TextView) root.findViewById(R.id.textView)).setText(getString(
                R.string.receiving_line_delete_message, requireArguments().getString("name", "")));
        ((TextView) root.findViewById(R.id.cancel)).setText(R.string.button_cancel);
        ((TextView) root.findViewById(R.id.confirm)).setText(R.string.learning_delete);
        root.findViewById(R.id.cancel).setOnClickListener(v -> dismiss());
        root.findViewById(R.id.confirm).setOnClickListener(v -> {
            if (submitted || getParentFragmentManager().isStateSaved()) return;
            submitted = true;
            getParentFragmentManager().setFragmentResult(RESULT, new Bundle(requireArguments()));
            dismiss();
        });
        return root;
    }

    @Override
    public void onStart() {
        super.onStart();
        Window window = requireDialog().getWindow();
        if (window == null) return;
        window.setBackgroundDrawableResource(android.R.color.transparent);
        int inset = getResources().getDimensionPixelSize(R.dimen.dp_16);
        window.setLayout(Math.min(getResources().getDisplayMetrics().widthPixels - inset,
                getResources().getDimensionPixelSize(R.dimen.dp_280)), ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    @Override
    public void onDismiss(DialogInterface dialog) {
        super.onDismiss(dialog);
        getParentFragmentManager().setFragmentResult(DISMISS, new Bundle());
    }
}
