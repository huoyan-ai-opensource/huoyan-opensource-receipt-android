package cc.huoyan.receipt.ui;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.TextView;


import cc.huoyan.receipt.R;
import cc.huoyan.receipt.common.ui.ImmersiveDialogFragment;
import cc.huoyan.receipt.common.ui.BoundedDialogLayout;

/**
 * 采购单危险操作分步确认，通过可恢复的结果交给宿主执行。
 */
public final class PurchaseActionDialog extends ImmersiveDialogFragment {
    public static final String RESULT = "purchaseAction";
    private EditText reason;
    private boolean submitted;

    public static PurchaseActionDialog more(String id, boolean canDelete) {
        PurchaseActionDialog dialog = create(id, "more");
        dialog.requireArguments().putBoolean("canDelete", canDelete);
        return dialog;
    }

    public static PurchaseActionDialog close(String id) {
        return create(id, "close");
    }

    public static PurchaseActionDialog delete(String id) {
        return create(id, "delete");
    }

    private static PurchaseActionDialog create(String id, String mode) {
        PurchaseActionDialog dialog = new PurchaseActionDialog();
        Bundle args = new Bundle();
        args.putString("purchaseId", id);
        args.putString("mode", mode);
        dialog.setArguments(args);
        return dialog;
    }

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup parent, Bundle state) {
        View root = inflater.inflate(R.layout.receipt_purchase_action_dialog, parent, false);
        String mode = requireArguments().getString("mode");
        boolean more = "more".equals(mode), close = "close".equals(mode);
        ((TextView) root.findViewById(R.id.purchaseActionTitle)).setText(more ? R.string.rd_purchase_more : close ? R.string.rd_purchase_close : R.string.rd_purchase_delete);
        ((TextView) root.findViewById(R.id.purchaseActionHint)).setText(more ? R.string.rd_purchase_more_hint
                : close ? R.string.rd_purchase_close_hint : R.string.rd_purchase_delete_hint);
        root.findViewById(R.id.purchaseMoreOptions).setVisibility(more ? View.VISIBLE : View.GONE);
        root.findViewById(R.id.purchaseActionFooter).setVisibility(more ? View.GONE : View.VISIBLE);
        root.findViewById(R.id.purchaseReasonGroup).setVisibility(close ? View.VISIBLE : View.GONE);
        root.findViewById(R.id.purchaseDelete).setVisibility(requireArguments().getBoolean("canDelete") ? View.VISIBLE : View.GONE);
        reason = root.findViewById(R.id.purchaseCloseReason);
        if (state != null) reason.setText(state.getString("reason", ""));
        root.findViewById(R.id.purchaseClose).setOnClickListener(v -> submit("closeReason", ""));
        root.findViewById(R.id.purchaseDelete).setOnClickListener(v -> submit("deleteConfirm", ""));
        TextView confirm = root.findViewById(R.id.purchaseActionConfirm);
        confirm.setVisibility(more ? View.GONE : View.VISIBLE);
        confirm.setText(close ? R.string.rd_confirm_close : R.string.rd_confirm_delete);
        confirm.setBackgroundTintList(android.content.res.ColorStateList.valueOf(getResources().getColor(
                close ? R.color.home_checkout_unactivated : R.color.receipt_action_danger, null)));
        confirm.setTextColor(getResources().getColor(close ? R.color.receipt_action_warning_text : android.R.color.white, null));
        confirm.setOnClickListener(v -> {
            String text = reason.getText().toString().trim();
            if (close && text.isEmpty()) {
                reason.setError(getString(R.string.rd_close_reason_required));
                reason.requestFocus();
                return;
            }
            submit(close ? "close" : "delete", text);
        });
        root.findViewById(R.id.purchaseActionCancel).setOnClickListener(v -> dismiss());
        return root;
    }

    private void submit(String action, String text) {
        if (submitted || getParentFragmentManager().isStateSaved()) return;
        submitted = true;
        Bundle result = new Bundle();
        result.putString("purchaseId", requireArguments().getString("purchaseId"));
        result.putString("action", action);
        result.putString("reason", text);
        dismiss();
        getParentFragmentManager().setFragmentResult(RESULT, result);
    }

    @Override
    public void onStart() {
        super.onStart();
        Window window = requireDialog().getWindow();
        if (window == null) return;
        window.setBackgroundDrawableResource(android.R.color.transparent);
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        int inset = getResources().getDimensionPixelSize(R.dimen.dp_16);
        ((BoundedDialogLayout) requireView()).setMaxHeight(getResources().getDisplayMetrics().heightPixels - inset);
        window.setLayout(Math.min(getResources().getDimensionPixelSize(R.dimen.dp_240),
                getResources().getDisplayMetrics().widthPixels - inset), WindowManager.LayoutParams.WRAP_CONTENT);
    }

    @Override
    public void onSaveInstanceState(Bundle state) {
        if (reason != null) state.putString("reason", reason.getText().toString());
        super.onSaveInstanceState(state);
    }

    @Override
    public void onDestroyView() {
        reason = null;
        super.onDestroyView();
    }
}
