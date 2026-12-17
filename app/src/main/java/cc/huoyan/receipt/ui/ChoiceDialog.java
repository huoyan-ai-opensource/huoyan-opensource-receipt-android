package cc.huoyan.receipt.ui;

import android.os.Bundle;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.view.*;
import android.widget.*;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import cc.huoyan.receipt.R;
import cc.huoyan.receipt.common.ui.ImmersiveDialogFragment;

/**
 * 可重建的选项弹窗；结果通过 FragmentResult 交给当前页面。
 */
public final class ChoiceDialog extends ImmersiveDialogFragment {
    @Override
    public void onDismiss(android.content.DialogInterface dialog) {
        super.onDismiss(dialog);
        getParentFragmentManager().setFragmentResult(requireArguments().getString("key") + "Dismiss", new Bundle());
    }

    public static ChoiceDialog create(String title, String key, String[] labels, String[] ids) {
        ChoiceDialog d = new ChoiceDialog();
        Bundle b = new Bundle();
        b.putString("title", title);
        b.putString("key", key);
        b.putStringArray("labels", labels);
        b.putStringArray("ids", ids);
        d.setArguments(b);
        return d;
    }

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup parent, Bundle state) {
        View root = inflater.inflate(R.layout.receipt_choice_dialog, parent, false);
        ((TextView) root.findViewById(R.id.choiceTitle)).setText(requireArguments().getString("title"));
        String[] labels = requireArguments().getStringArray("labels"), ids = requireArguments().getStringArray("ids");
        RecyclerView choices = root.findViewById(R.id.choiceList);
        choices.setLayoutManager(new LinearLayoutManager(requireContext()));
        choices.setAdapter(new RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            @Override
            public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup container, int type) {
                return new RecyclerView.ViewHolder(inflater.inflate(R.layout.receipt_action_secondary, container, false)) {
                };
            }

            @Override
            public void onBindViewHolder(RecyclerView.ViewHolder holder, int position) {
                String id = ids[position];
                UiKit.bindAction((TextView) holder.itemView, labels[position], () -> {
                    Bundle result = new Bundle();
                    result.putString("id", id);
                    getParentFragmentManager().setFragmentResult(requireArguments().getString("key"), result);
                    dismiss();
                });
            }

            @Override
            public int getItemCount() {
                return labels.length;
            }
        });
        root.findViewById(R.id.choiceCancel).setOnClickListener(v -> dismiss());
        return root;
    }

    @Override
    public void onStart() {
        super.onStart();
        Window w = requireDialog().getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            int max = getResources().getDimensionPixelSize(R.dimen.dp_280);
            int horizontal = getResources().getDimensionPixelSize(R.dimen.dp_16);
            int vertical = getResources().getDimensionPixelSize(R.dimen.dp_24);
            w.setLayout(Math.min(max, getResources().getDisplayMetrics().widthPixels - horizontal), Math.min(max, getResources().getDisplayMetrics().heightPixels - vertical));
        }
    }
}
