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
 * 收菜记录删除按单据主键确认，重建后仍由当前页面接收结果。
 */
public final class ReceiptRecordDeleteDialog extends ImmersiveDialogFragment {
    static final String TAG = "receipt-record-delete";
    static final String RESULT = "receiptRecordDelete";
    static final String DISMISS = "receiptRecordDeleteDismiss";
    private boolean submitted;

    static ReceiptRecordDeleteDialog create(String id, String number) {
        ReceiptRecordDeleteDialog dialog = new ReceiptRecordDeleteDialog();
        Bundle args = new Bundle();
        args.putString("receiptId", id);
        args.putString("number", number);
        dialog.setArguments(args);
        return dialog;
    }

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup parent, Bundle state) {
        View root = inflater.inflate(R.layout.dialog_alert, parent, false);
        ((TextView) root.findViewById(R.id.title)).setText(R.string.receiving_record_delete_title);
        ((TextView) root.findViewById(R.id.textView)).setText(getString(R.string.receiving_record_delete_message,
                requireArguments().getString("number", "")));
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
