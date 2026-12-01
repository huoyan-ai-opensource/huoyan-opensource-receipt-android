package cc.huoyan.receipt.ui;

import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.fragment.app.FragmentActivity;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;

import cc.huoyan.receipt.R;
import cc.huoyan.receipt.common.ui.SelectOptionDialog;
import cc.huoyan.receipt.data.RecognitionSettings;

/**
 * 两种识别各自保存连续确认次数，选择即生效。
 */
public final class RecognitionSettingsPanel {
    private final FragmentActivity activity;
    private final List<String> labels = new ArrayList<>();
    private final List<String> values = new ArrayList<>();

    public RecognitionSettingsPanel(FragmentActivity activity, ViewGroup container) {
        this.activity = activity;
        View panel = activity.getLayoutInflater().inflate(R.layout.receipt_recognition_settings, container, false);
        container.addView(panel);
        for (int count = RecognitionSettings.MIN_CONFIRMATIONS; count <= RecognitionSettings.MAX_CONFIRMATIONS; count++) {
            labels.add(activity.getString(R.string.receipt_recognition_settings_count, count));
            values.add(String.valueOf(count));
        }
        bindRow(panel.findViewById(R.id.recognitionSettingsFace), R.string.receipt_recognition_settings_face,
                "recognitionSettingsFace", RecognitionSettings::faceConfirmations, RecognitionSettings::setFaceConfirmations);
        bindRow(panel.findViewById(R.id.recognitionSettingsMaterial), R.string.receipt_recognition_settings_material,
                "recognitionSettingsMaterial", RecognitionSettings::materialConfirmations, RecognitionSettings::setMaterialConfirmations);
    }

    private void bindRow(View row, int label, String key, IntSupplier current, IntConsumer save) {
        ((TextView) row.findViewById(R.id.settingLabel)).setText(label);
        TextView value = row.findViewById(R.id.settingValue);
        value.setText(activity.getString(R.string.receipt_recognition_settings_count, current.getAsInt()));
        row.setFocusable(true);
        row.setOnClickListener(v -> SelectOptionDialog.show(activity.getSupportFragmentManager(), key,
                activity.getString(label), labels, values, String.valueOf(current.getAsInt())));
        SelectOptionDialog.listen(activity.getSupportFragmentManager(), activity, key, (position, selected) -> {
            int count = position + RecognitionSettings.MIN_CONFIRMATIONS;
            if (position < 0 || count > RecognitionSettings.MAX_CONFIRMATIONS || !String.valueOf(count).equals(selected))
                return;
            save.accept(count);
            value.setText(activity.getString(R.string.receipt_recognition_settings_count, count));
        });
    }
}
