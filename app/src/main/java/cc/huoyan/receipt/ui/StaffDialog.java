package cc.huoyan.receipt.ui;

import android.os.Bundle;
import android.util.DisplayMetrics;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.TextView;


import cc.huoyan.receipt.R;
import cc.huoyan.receipt.common.ui.ImmersiveDialogFragment;
import cc.huoyan.receipt.common.ui.BoundedDialogLayout;

/**
 * 新增和编辑共用的人员档案弹窗。员工主键为 0 时新增。
 */
public final class StaffDialog extends ImmersiveDialogFragment {
    static final String RESULT = "staffName";
    static final String STAFF_ID = "staffId";
    static final String STAFF_NAME = "staffName";
    static final String ACTIVE = "active";
    private static final String INITIAL_NAME = "initialName";
    private static final String EMPTY_NAME = "emptyName";

    private EditText name;
    private CompoundButton active;
    private boolean submitted;

    static StaffDialog create(long staffId, String initial, boolean active) {
        StaffDialog dialog = new StaffDialog();
        Bundle args = new Bundle();
        args.putLong(STAFF_ID, staffId);
        args.putString(INITIAL_NAME, initial);
        args.putBoolean(ACTIVE, active);
        dialog.setArguments(args);
        return dialog;
    }

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup parent, Bundle state) {
        View root = inflater.inflate(R.layout.receipt_staff_dialog, parent, false);
        Bundle args = requireArguments();
        long staffId = args.getLong(STAFF_ID);
        ((TextView) root.findViewById(R.id.staffDialogTitle)).setText(
                staffId == 0 ? R.string.receipt_staff_add : R.string.receipt_staff_edit);
        name = root.findViewById(R.id.staffDialogName);
        name.setText(state == null ? args.getString(INITIAL_NAME, "")
                : state.getString(STAFF_NAME, ""));
        if (state != null && state.getBoolean(EMPTY_NAME))
            name.setError(getString(R.string.receipt_staff_name_required));
        active = root.findViewById(R.id.staffDialogActive);
        TextView activeLabel = root.findViewById(R.id.staffDialogStatusValue);
        active.setSaveEnabled(false);
        boolean initialActive = args.getBoolean(ACTIVE, true);
        active.setChecked(state == null ? initialActive : state.getBoolean(ACTIVE, initialActive));
        activeLabel.setText(statusLabel(active.isChecked()));
        active.setOnCheckedChangeListener((button, checked) -> activeLabel.setText(statusLabel(checked)));
        root.findViewById(R.id.staffDialogStatus).setOnClickListener(v -> active.toggle());
        root.findViewById(R.id.staffDialogCancel).setOnClickListener(v -> dismiss());
        root.findViewById(R.id.staffDialogConfirm).setOnClickListener(v -> submit(staffId));
        return root;
    }

    private static int statusLabel(boolean active) {
        return active ? R.string.receipt_staff_active : R.string.receipt_staff_inactive;
    }

    private void submit(long staffId) {
        if (submitted || getParentFragmentManager().isStateSaved()) return;
        String value = name.getText().toString().trim();
        if (value.isEmpty()) {
            name.requestFocus();
            name.setError(getString(R.string.receipt_staff_name_required));
            return;
        }
        submitted = true;
        Bundle result = new Bundle();
        result.putLong(STAFF_ID, staffId);
        result.putString(STAFF_NAME, value);
        result.putBoolean(ACTIVE, active.isChecked());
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
        DisplayMetrics metrics = getResources().getDisplayMetrics();
        int inset = getResources().getDimensionPixelSize(R.dimen.dp_16);
        ((BoundedDialogLayout) requireView()).setMaxHeight(metrics.heightPixels - inset);
        int width = Math.min(metrics.widthPixels - inset,
                getResources().getDimensionPixelSize(R.dimen.dp_280));
        window.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    @Override
    public void onSaveInstanceState(Bundle state) {
        if (name != null) {
            state.putString(STAFF_NAME, name.getText().toString());
            state.putBoolean(EMPTY_NAME, name.getError() != null);
            state.putBoolean(ACTIVE, active.isChecked());
        }
        super.onSaveInstanceState(state);
    }

    @Override
    public void onDestroyView() {
        name = null;
        active = null;
        super.onDestroyView();
    }
}
