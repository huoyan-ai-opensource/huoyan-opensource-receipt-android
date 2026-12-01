package cc.huoyan.receipt.ui;

import android.text.InputType;
import android.view.*;
import android.widget.*;

import cc.huoyan.receipt.R;

/**
 * 新增收菜内容沿用参考页的字体、卡片、输入高度和页面间距。
 */
public final class UiKit {
    private UiKit() {
    }

    private static <T extends View> T append(LinearLayout parent, int layout) {
        int index = parent.getChildCount();
        LayoutInflater.from(parent.getContext()).inflate(layout, parent, true);
        return (T) parent.getChildAt(index);
    }

    public static EditText field(LinearLayout parent, String label, String value, boolean numeric) {
        View root = append(parent, R.layout.receipt_form_field);
        ((TextView) root.findViewById(R.id.fieldLabel)).setText(label);
        EditText edit = root.findViewById(R.id.fieldInput);
        edit.setText(value);
        edit.setContentDescription(label);
        edit.setInputType(numeric ? InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL : InputType.TYPE_CLASS_TEXT);
        return edit;
    }

    public static void heading(LinearLayout parent, String title) {
        TextView text = append(parent, R.layout.receipt_heading);
        text.setText(title);
    }

    public static void note(LinearLayout parent, String value) {
        TextView text = append(parent, R.layout.receipt_note);
        text.setText(value);
    }

    public static LinearLayout card(LinearLayout parent) {
        return append(parent, R.layout.receipt_card);
    }

    public static void action(LinearLayout parent, String title, boolean primary, Runnable action) {
        TextView text = append(parent, primary ? R.layout.receipt_action_primary : R.layout.receipt_action_secondary);
        bindAction(text, title, action);
    }

    public static void bindAction(TextView text, String title, Runnable action) {
        text.setText(title);
        text.setOnClickListener(v -> {
            try {
                action.run();
            } catch (RuntimeException error) {
                cc.huoyan.receipt.common.ui.ToastEx.showFailureToast(text.getContext(),
                        error.getMessage() == null ? text.getContext().getString(R.string.rd_check_input) : ReceiptText.message(text.getContext(), error.getMessage()));
            }
        });
    }

    public static TextView scale(LinearLayout parent, String value, boolean inline) {
        TextView text = append(parent, inline ? R.layout.receipt_scale_inline : R.layout.receipt_scale_reading);
        text.setText(value);
        return text;
    }
}
