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
 * 员工匹配后的身份确认；重建时保留结果，确认前不创建识别会话。
 */
public final class StaffRecognitionDialog extends ImmersiveDialogFragment {
    public static final String RESULT = "staffRecognition";
    private StaffAvatarLoader avatars;
    private boolean submitted;

    public static StaffRecognitionDialog create(long staffId, String name) {
        StaffRecognitionDialog dialog = new StaffRecognitionDialog();
        Bundle args = new Bundle();
        args.putLong(CaptureActivity.EXTRA_STAFF_ID, staffId);
        args.putString(CaptureActivity.EXTRA_STAFF_NAME, name);
        dialog.setArguments(args);
        return dialog;
    }

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup parent, Bundle state) {
        View root = inflater.inflate(R.layout.receipt_staff_recognition, parent, false);
        Bundle args = requireArguments();
        String name = args.getString(CaptureActivity.EXTRA_STAFF_NAME, "");
        ((TextView) root.findViewById(R.id.recognitionName)).setText(name);
        avatars = new StaffAvatarLoader();
        avatars.bind(root.findViewById(R.id.recognitionAvatar),
                args.getLong(CaptureActivity.EXTRA_STAFF_ID), true);
        root.findViewById(R.id.recognitionRetry).setOnClickListener(v -> publish("retry"));
        root.findViewById(R.id.recognitionConfirm).setOnClickListener(v -> publish("confirm"));
        return root;
    }

    @Override
    public void onStart() {
        super.onStart();
        requireDialog().setCanceledOnTouchOutside(false);
        Window window = requireDialog().getWindow();
        if (window == null) return;
        window.setBackgroundDrawableResource(android.R.color.transparent);
        int inset = getResources().getDimensionPixelSize(R.dimen.dp_16);
        window.setLayout(Math.min(getResources().getDisplayMetrics().widthPixels - inset,
                getResources().getDimensionPixelSize(R.dimen.dp_280)), ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private void publish(String action) {
        if (submitted || getParentFragmentManager().isStateSaved()) return;
        submitted = true;
        Bundle result = new Bundle(requireArguments());
        result.putString("action", action);
        dismiss();
        getParentFragmentManager().setFragmentResult(RESULT, result);
    }

    @Override
    public void onCancel(DialogInterface dialog) {
        super.onCancel(dialog);
        publish("retry");
    }

    @Override
    public void onDestroyView() {
        if (avatars != null) avatars.close();
        avatars = null;
        super.onDestroyView();
    }
}
