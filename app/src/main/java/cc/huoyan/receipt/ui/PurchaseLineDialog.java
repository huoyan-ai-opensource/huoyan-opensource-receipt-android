package cc.huoyan.receipt.ui;

import android.content.Context;
import android.os.Bundle;
import android.text.InputType;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.TextView;


import com.google.gson.Gson;

import cc.huoyan.receipt.R;
import cc.huoyan.receipt.common.ui.ImmersiveDialogFragment;
import cc.huoyan.receipt.common.ui.BoundedDialogLayout;
import cc.huoyan.receipt.domain.Records.PurchaseLine;

import static cc.huoyan.receipt.domain.ReceiptRules.*;

/**
 * 采购物料在当前单据内编辑；未确认的输入由弹窗独立保存，避免污染采购计划。
 */
public final class PurchaseLineDialog extends ImmersiveDialogFragment {
    public static final String RESULT = "purchaseLineResult";
    private EditText quantityInput, priceInput;
    private boolean submitted;

    public static PurchaseLineDialog create(String purchaseId, PurchaseLine line, boolean editing) {
        PurchaseLineDialog dialog = new PurchaseLineDialog();
        Bundle args = new Bundle();
        args.putString("purchaseId", purchaseId);
        args.putString("line", new Gson().toJson(line));
        args.putBoolean("editing", editing);
        dialog.setArguments(args);
        return dialog;
    }

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup parent, Bundle state) {
        View root = inflater.inflate(R.layout.receipt_purchase_line_dialog, parent, false);
        PurchaseLine line = new Gson().fromJson(requireArguments().getString("line"), PurchaseLine.class);
        boolean editing = requireArguments().getBoolean("editing");
        ((TextView) root.findViewById(R.id.purchaseLineTitle)).setText(editing
                ? R.string.receipt_purchase_line_edit : R.string.receipt_purchase_line_add);
        ((TextView) root.findViewById(R.id.purchaseLineMaterial)).setText(line.material.name + " · " + ReceiptText.unit(requireContext(), line.material.unit));
        ((TextView) root.findViewById(R.id.purchaseLineDetail)).setText(getString(R.string.receipt_purchase_line_code, line.material.code)
                + (line.material.specification.isEmpty() ? "" : "\n" + getString(R.string.receipt_purchase_line_spec, line.material.specification)));
        quantityInput = root.findViewById(R.id.purchaseLineQuantity);
        priceInput = root.findViewById(R.id.purchaseLinePrice);
        quantityInput.setInputType(InputType.TYPE_CLASS_NUMBER
                | (isWeight(line.material.unit) ? InputType.TYPE_NUMBER_FLAG_DECIMAL : 0));
        quantityInput.setHint(getString(R.string.receipt_purchase_line_quantity_hint, ReceiptText.unit(requireContext(), line.material.unit)));
        quantityInput.setText(state == null ? line.quantity : state.getString("quantity", ""));
        priceInput.setText(state == null ? money(line.priceFen) : state.getString("price", ""));
        root.findViewById(R.id.purchaseLineSave).setOnClickListener(v -> {
            String text = quantityInput.getText().toString().trim();
            try {
                quantity(text, line.material.unit);
            } catch (IllegalArgumentException failure) {
                quantityInput.setError(getString(isWeight(line.material.unit)
                        ? R.string.receipt_purchase_line_weight_invalid : R.string.receipt_purchase_line_count_invalid));
                quantityInput.requestFocus();
                return;
            }
            long fen;
            try {
                fen = price(priceInput.getText().toString().trim());
            } catch (IllegalArgumentException failure) {
                priceInput.setError(getString(R.string.receipt_purchase_line_price_invalid));
                priceInput.requestFocus();
                return;
            }
            line.quantity = text;
            line.priceFen = fen;
            submit(line, false);
        });
        root.findViewById(R.id.purchaseLineRemove).setVisibility(editing ? View.VISIBLE : View.GONE);
        root.findViewById(R.id.purchaseLineRemove).setOnClickListener(v -> submit(line, true));
        root.findViewById(R.id.purchaseLineCancel).setOnClickListener(v -> {
            hideKeyboard();
            dismiss();
        });
        return root;
    }

    private void submit(PurchaseLine line, boolean remove) {
        if (submitted || getParentFragmentManager().isStateSaved()) return;
        submitted = true;
        Bundle result = new Bundle();
        result.putString("purchaseId", requireArguments().getString("purchaseId"));
        result.putString("line", new Gson().toJson(line));
        result.putBoolean("editing", requireArguments().getBoolean("editing"));
        result.putBoolean("remove", remove);
        hideKeyboard();
        dismiss();
        getParentFragmentManager().setFragmentResult(RESULT, result);
    }

    private void hideKeyboard() {
        if (quantityInput == null) return;
        InputMethodManager keyboard = (InputMethodManager) requireContext().getSystemService(Context.INPUT_METHOD_SERVICE);
        if (keyboard != null) keyboard.hideSoftInputFromWindow(quantityInput.getWindowToken(), 0);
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
        if (quantityInput != null) {
            state.putString("quantity", quantityInput.getText().toString());
            state.putString("price", priceInput.getText().toString());
        }
        super.onSaveInstanceState(state);
    }

    @Override
    public void onDestroyView() {
        quantityInput = null;
        priceInput = null;
        super.onDestroyView();
    }
}
