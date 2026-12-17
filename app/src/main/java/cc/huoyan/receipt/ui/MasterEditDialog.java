package cc.huoyan.receipt.ui;

import android.content.Context;
import android.graphics.Rect;
import android.os.Bundle;
import android.text.InputType;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.ArrayAdapter;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.Spinner;
import android.widget.TextView;


import com.google.gson.Gson;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

import cc.huoyan.receipt.R;
import cc.huoyan.receipt.common.ui.BoundedDialogLayout;
import cc.huoyan.receipt.common.ui.ImmersiveDialogFragment;
import cc.huoyan.receipt.common.ui.WindowUtil;
import cc.huoyan.receipt.domain.Records.Master;

import static cc.huoyan.receipt.domain.ReceiptRules.money;
import static cc.huoyan.receipt.domain.ReceiptRules.price;

/**
 * 物料、供应商和仓库共用资料弹窗；未提交的原始输入只保存在弹窗中。
 */
public final class MasterEditDialog extends ImmersiveDialogFragment {
    static final String TAG = "master-editor";
    static final String RESULT = "master-result";
    private static final String[] UNITS = {"kg", "斤", "个", "件", "袋", "箱"};
    private final Map<String, EditText> fields = new LinkedHashMap<>();
    private final Gson gson = new Gson();
    private Master original;
    private Spinner unit;
    private CompoundButton enabled;
    private TextView enabledText;
    private String baseline;
    private boolean submitting;
    private View observedDecor;
    private ViewTreeObserver.OnGlobalLayoutListener windowBoundsListener;
    private int availableHeight;

    static MasterEditDialog create(Master master, boolean exists, String destination) {
        MasterEditDialog dialog = new MasterEditDialog();
        Bundle arguments = new Bundle();
        arguments.putString("master", new Gson().toJson(master));
        arguments.putBoolean("exists", exists);
        arguments.putString("destination", destination);
        dialog.setArguments(arguments);
        return dialog;
    }

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup parent, Bundle state) {
        setCancelable(false);
        View root = inflater.inflate(R.layout.receipt_master_dialog, parent, false);
        original = gson.fromJson(requireArguments().getString("master"), Master.class);
        boolean material = "material".equals(original.kind);
        boolean exists = requireArguments().getBoolean("exists");
        int title = material ? (exists ? R.string.rd_edit_material : R.string.rd_add_material)
                : "supplier".equals(original.kind) ? (exists ? R.string.rd_edit_supplier : R.string.rd_add_supplier)
                : (exists ? R.string.rd_edit_warehouse : R.string.rd_add_warehouse);
        ((TextView) root.findViewById(R.id.masterDialogTitle)).setText(title);
        bind(root, R.id.masterCode, "code", getString(R.string.rd_code_fixed), original.code, false).setEnabled(!exists);
        bind(root, R.id.masterName, "name", getString(R.string.rd_name_required), original.name, false);
        bind(root, R.id.masterSpec, "spec", getString(R.string.rd_specification), original.specification, false);
        bind(root, R.id.masterCategory, "category", getString(R.string.receipt_material_category_hint), original.category, false);
        bind(root, R.id.masterBarcode, "barcode", getString(R.string.rd_barcode), original.barcode, false);
        bind(root, R.id.masterPrice, "price", getString(R.string.rd_reference_price), money(original.priceFen), true);
        EditText finalInput = fields.get(material ? "price" : "name");
        finalInput.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI
                | android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        finalInput.setOnEditorActionListener((view, action, event) -> {
            if (action != android.view.inputmethod.EditorInfo.IME_ACTION_DONE) return false;
            hideKeyboard();
            return true;
        });
        root.findViewById(R.id.materialFields).setVisibility(material ? View.VISIBLE : View.GONE);
        root.findViewById(R.id.masterUnitGroup).setVisibility(material ? View.VISIBLE : View.GONE);
        unit = root.findViewById(R.id.masterUnit);
        unit.setSaveEnabled(false);
        String[] labels = new String[UNITS.length];
        for (int i = 0; i < UNITS.length; i++)
            labels[i] = ReceiptText.unit(requireContext(), UNITS[i]);
        ArrayAdapter<String> units = new ArrayAdapter<String>(requireContext(), R.layout.receipt_master_unit_option, labels) {
            @Override
            public View getDropDownView(int position, View convertView, ViewGroup parent) {
                View row = super.getDropDownView(position, convertView, parent);
                if (row != convertView) WindowUtil.hideDropDownNavigation(row);
                return row;
            }
        };
        units.setDropDownViewResource(R.layout.receipt_master_unit_option);
        unit.setAdapter(units);
        unit.setSelection(Math.max(0, Arrays.asList(UNITS).indexOf(original.unit)));
        enabled = root.findViewById(R.id.masterEnabled);
        enabledText = root.findViewById(R.id.masterEnabledText);
        enabled.setSaveEnabled(false);
        enabled.setChecked(original.enabled);
        enabled.setOnCheckedChangeListener((button, checked) -> updateStatus());
        updateStatus();
        baseline = gson.toJson(rawValues());
        if (state != null) {
            for (Map.Entry<String, EditText> field : fields.entrySet()) {
                field.getValue().setText(state.getString(field.getKey(), field.getValue().getText().toString()));
                String error = state.getString("error:" + field.getKey());
                if (error != null)
                    field.getValue().setError(ReceiptText.message(requireContext(), error));
            }
            unit.setSelection(state.getInt("unit", unit.getSelectedItemPosition()));
            enabled.setChecked(state.getBoolean("enabled", original.enabled));
        }
        root.findViewById(R.id.masterCancel).setOnClickListener(view -> requestClose());
        root.findViewById(R.id.masterSave).setOnClickListener(view -> submit());
        return root;
    }

    /**
     * 字段沿用现有 XML 组件，独立保存原始文本，非法金额也能在重建后继续修改。
     */
    private EditText bind(View root, int id, String key, String label, String text, boolean numeric) {
        View group = root.findViewById(id);
        ((TextView) group.findViewById(R.id.fieldLabel)).setText(label);
        EditText input = group.findViewById(R.id.fieldInput);
        input.setSaveEnabled(false);
        input.setBackgroundResource(R.drawable.land_field);
        input.setInputType(numeric ? InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL
                : InputType.TYPE_CLASS_TEXT);
        input.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI
                | android.view.inputmethod.EditorInfo.IME_ACTION_NEXT);
        input.setContentDescription(label);
        input.setText(text);
        fields.put(key, input);
        return input;
    }

    private void updateStatus() {
        String status = getString(enabled.isChecked() ? R.string.rd_enabled : R.string.rd_disabled);
        enabledText.setText(status);
        enabled.setContentDescription(status);
    }

    private Map<String, String> rawValues() {
        Map<String, String> values = new LinkedHashMap<>();
        for (Map.Entry<String, EditText> field : fields.entrySet())
            values.put(field.getKey(), field.getValue().getText().toString());
        values.put("unit", String.valueOf(unit.getSelectedItemPosition()));
        values.put("enabled", String.valueOf(enabled.isChecked()));
        return values;
    }

    private String value(String key) {
        return fields.get(key).getText().toString().trim();
    }

    private void invalid(String key, String message) {
        EditText field = fields.get(key);
        field.setError(ReceiptText.message(requireContext(), message));
        field.requestFocus();
    }

    private void submit() {
        if (submitting || getParentFragmentManager().isStateSaved()) return;
        for (EditText field : fields.values()) field.setError(null);
        if (!value("code").matches("[A-Za-z0-9]{1,50}")) {
            invalid("code", getString(R.string.rd_code_invalid));
            return;
        }
        if (value("name").isEmpty()) {
            invalid("name", getString(R.string.rd_name_empty));
            return;
        }
        Master draft = gson.fromJson(gson.toJson(original), Master.class);
        draft.code = value("code");
        draft.name = value("name");
        draft.enabled = enabled.isChecked();
        if ("material".equals(draft.kind)) {
            if (value("category").length() > 50) {
                invalid("category", getString(R.string.rd_category_length));
                return;
            }
            draft.specification = value("spec");
            draft.category = value("category");
            draft.barcode = value("barcode");
            draft.unit = UNITS[unit.getSelectedItemPosition()];
            try {
                draft.priceFen = price(value("price"));
            } catch (IllegalArgumentException failure) {
                invalid("price", failure.getMessage());
                return;
            }
        }
        Bundle result = new Bundle();
        result.putString("master", gson.toJson(draft));
        result.putString("destination", requireArguments().getString("destination", ""));
        hideKeyboard();
        setSubmitting(true);
        // 写库成功前保留弹窗；重复编码等持久化失败可在原表单直接修正。
        getParentFragmentManager().setFragmentResult(RESULT, result);
    }

    void setSubmitting(boolean value) {
        submitting = value;
        if (getView() == null) return;
        getView().findViewById(R.id.masterSave).setEnabled(!value);
        getView().findViewById(R.id.masterCancel).setEnabled(!value);
    }

    private void requestClose() {
        if (submitting || getParentFragmentManager().isStateSaved()) return;
        if (baseline.equals(gson.toJson(rawValues()))) close();
        else if (getParentFragmentManager().findFragmentByTag("confirm") == null)
            ((ScreenActivity) requireActivity()).confirm(getString(R.string.rd_leave_editor), getString(R.string.rd_discard_changes), this::close);
    }

    void close() {
        hideKeyboard();
        dismiss();
    }

    private void hideKeyboard() {
        if (getView() == null) return;
        InputMethodManager keyboard = (InputMethodManager) requireContext().getSystemService(Context.INPUT_METHOD_SERVICE);
        if (keyboard != null) keyboard.hideSoftInputFromWindow(requireView().getWindowToken(), 0);
    }

    @Override
    public void onStart() {
        super.onStart();
        Window window = requireDialog().getWindow();
        if (window == null) return;
        window.setBackgroundDrawableResource(android.R.color.transparent);
        // 资料弹窗不能继承页面全屏标志，否则旧版 Android 会忽略键盘的 resize。
        window.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN
                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS);
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        int inset = getResources().getDimensionPixelSize(R.dimen.dp_16);
        ((BoundedDialogLayout) requireView()).setMaxHeight(getResources().getDisplayMetrics().heightPixels - inset);
        int preferred = "material".equals(original.kind) ? R.dimen.dp_360 : R.dimen.dp_280;
        window.setLayout(Math.min(getResources().getDisplayMetrics().widthPixels - inset,
                getResources().getDimensionPixelSize(preferred)), ViewGroup.LayoutParams.WRAP_CONTENT);
        observedDecor = window.getDecorView();
        availableHeight = 0;
        windowBoundsListener = this::updateAvailableHeight;
        observedDecor.getViewTreeObserver().addOnGlobalLayoutListener(windowBoundsListener);
        observedDecor.post(this::updateAvailableHeight);
        requireDialog().setOnKeyListener((dialog, key, event) -> {
            if (key != KeyEvent.KEYCODE_BACK) return false;
            if (event.getAction() == KeyEvent.ACTION_UP) requestClose();
            return true;
        });
    }

    private void updateAvailableHeight() {
        if (getView() == null || observedDecor == null) return;
        Rect visible = new Rect();
        observedDecor.getWindowVisibleDisplayFrame(visible);
        if (visible.height() <= 0) return;
        int inset = getResources().getDimensionPixelSize(R.dimen.dp_16);
        int height = Math.max(1, visible.height() - inset);
        if (height == availableHeight) return;
        availableHeight = height;
        // 所有资料项一起收缩进滚动区，只有取消和保存按钮留在键盘上方。
        ((BoundedDialogLayout) requireView()).setMaxHeight(height);
    }

    @Override
    public void onStop() {
        if (observedDecor != null && windowBoundsListener != null
                && observedDecor.getViewTreeObserver().isAlive())
            observedDecor.getViewTreeObserver().removeOnGlobalLayoutListener(windowBoundsListener);
        observedDecor = null;
        windowBoundsListener = null;
        super.onStop();
    }

    @Override
    public void onSaveInstanceState(Bundle state) {
        if (unit != null) {
            for (Map.Entry<String, EditText> field : fields.entrySet()) {
                state.putString(field.getKey(), field.getValue().getText().toString());
                CharSequence error = field.getValue().getError();
                if (error != null) state.putString("error:" + field.getKey(), error.toString());
            }
            state.putInt("unit", unit.getSelectedItemPosition());
            state.putBoolean("enabled", enabled.isChecked());
        }
        super.onSaveInstanceState(state);
    }

    @Override
    public void onDestroyView() {
        WorkspaceActivity owner = getActivity() instanceof WorkspaceActivity ? (WorkspaceActivity) getActivity() : null;
        fields.clear();
        unit = null;
        enabled = null;
        enabledText = null;
        submitting = false;
        super.onDestroyView();
        if (owner != null) owner.masterEditorClosed();
    }
}
