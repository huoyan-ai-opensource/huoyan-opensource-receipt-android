package cc.huoyan.receipt.ui;

import android.content.DialogInterface;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.os.*;
import android.text.*;
import android.view.*;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;

import androidx.recyclerview.widget.*;

import cc.huoyan.receipt.R;
import cc.huoyan.receipt.common.ui.ImmersiveDialogFragment;
import cc.huoyan.receipt.ReceiptApplication;
import cc.huoyan.receipt.domain.MaterialCatalog;

import java.util.*;
import java.util.concurrent.*;

/**
 * 大物料清单的搜索、分类与显式确认；结果只传主键，业务页面重新核对资料。
 */
public final class MaterialPickerDialog extends ImmersiveDialogFragment {
    public static final String RESULT = "materialPick", DISMISS = "materialPickDismiss";
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private MaterialCatalog catalog;
    private List<MaterialCatalog.Item> visible = Collections.emptyList();
    private String query = "", category, selected = "";
    private long viewEpoch, filterEpoch;
    private View root;
    private ItemAdapter itemAdapter;
    private CategoryAdapter categoryAdapter;
    private boolean confirmed, cancelled;
    private int noticeMaxHeight;
    private View activityDecor;
    private final ViewTreeObserver.OnGlobalLayoutListener windowLayout = this::fitWindow;

    public static MaterialPickerDialog create(String title, String purpose, String owner,
                                              ArrayList<String> ids, String selected) {
        return create(title, purpose, owner, ids, selected, "");
    }

    public static MaterialPickerDialog create(String title, String purpose, String owner,
                                              ArrayList<String> ids, String selected, String message) {
        MaterialPickerDialog dialog = new MaterialPickerDialog();
        Bundle args = new Bundle();
        args.putString("title", title);
        args.putString("purpose", purpose);
        args.putString("owner", owner);
        args.putStringArrayList("ids", ids);
        args.putString("selected", selected);
        // 原因属于本次采集结果，随弹窗参数恢复，搜索或页面重建不会把它清掉。
        args.putString("message", message);
        dialog.setArguments(args);
        return dialog;
    }

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup parent, Bundle state) {
        long epoch = ++viewEpoch;
        Bundle saved = state == null ? requireArguments() : state;
        query = saved.getString("query", "");
        category = saved.getString("category");
        selected = saved.getString("selected", "");
        root = inflater.inflate(R.layout.receipt_material_picker, parent, false);
        ((TextView) root.findViewById(R.id.materialPickerTitle)).setText(requireArguments().getString("title"));
        TextView message = root.findViewById(R.id.materialPickerMessage);
        String explanation = requireArguments().getString("message", "");
        message.setText(explanation);
        root.findViewById(R.id.materialPickerNotice).setVisibility(explanation.isEmpty() ? View.GONE : View.VISIBLE);
        noticeMaxHeight = 0;
        RecyclerView items = root.findViewById(R.id.materialPickerItems);
        items.setLayoutManager(new GridLayoutManager(requireContext(), getResources().getInteger(R.integer.receipt_material_columns)));
        itemAdapter = new ItemAdapter();
        items.setAdapter(itemAdapter);
        RecyclerView groups = root.findViewById(R.id.materialPickerCategories);
        groups.setLayoutManager(new LinearLayoutManager(requireContext()));
        categoryAdapter = new CategoryAdapter();
        groups.setAdapter(categoryAdapter);
        EditText search = root.findViewById(R.id.materialPickerSearch);
        search.setText(query);
        search.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                query = s.toString();
                filter();
            }

            @Override
            public void afterTextChanged(Editable value) {
            }
        });
        search.setOnEditorActionListener((view, action, event) -> {
            hideKeyboard();
            return true;
        });
        root.findViewById(R.id.materialPickerClear).setOnClickListener(v -> {
            search.setText("");
            hideKeyboard();
        });
        root.findViewById(R.id.materialPickerClose).setOnClickListener(v -> {
            cancelled = true;
            hideKeyboard();
            dismiss();
        });
        root.findViewById(R.id.materialPickerConfirm).setOnClickListener(v -> {
            MaterialCatalog.Item item = catalog == null ? null : catalog.find(selected);
            if (item == null) return;
            confirmed = true;
            Bundle result = request();
            result.putString("id", item.id);
            getParentFragmentManager().setFragmentResult(RESULT, result);
            hideKeyboard();
            dismiss();
        });
        selection();
        Set<String> allowed = new HashSet<>(requireArguments().getStringArrayList("ids"));
        if (allowed.isEmpty())
            ((TextView) root.findViewById(R.id.materialPickerEmpty)).setText(R.string.receipt_material_picker_no_available);
        worker.execute(() -> {
            try {
                MaterialInitials initials = new MaterialInitials();
                MaterialCatalog loaded = new MaterialCatalog(ReceiptApplication.getInstance().store.masters(), allowed, initials::of);
                main.post(() -> {
                    if (!current(epoch)) return;
                    catalog = loaded;
                    if (catalog.categories().stream().noneMatch(group -> Objects.equals(group.value, category)))
                        category = null;
                    if (catalog.find(selected) == null) selected = "";
                    categoryAdapter.notifyDataSetChanged();
                    for (int position = 0; position < catalog.categories().size(); position++)
                        if (Objects.equals(catalog.categories().get(position).value, category)) {
                            groups.scrollToPosition(position);
                            break;
                        }
                    selection();
                    filter();
                });
            } catch (RuntimeException failure) {
                main.post(() -> {
                    if (!current(epoch)) return;
                    ((TextView) root.findViewById(R.id.materialPickerCount)).setText(R.string.rd_material_load_failed);
                });
            }
        });
        return root;
    }

    private Bundle request() {
        Bundle result = new Bundle();
        result.putString("purpose", requireArguments().getString("purpose"));
        result.putString("owner", requireArguments().getString("owner"));
        return result;
    }

    private boolean current(long epoch) {
        return epoch == viewEpoch && root != null && isAdded();
    }

    private void filter() {
        if (catalog == null || root == null) return;
        long request = ++filterEpoch, epoch = viewEpoch;
        MaterialCatalog source = catalog;
        String text = query, group = category;
        worker.execute(() -> {
            List<MaterialCatalog.Item> result = source.filter(text, group);
            main.post(() -> {
                if (!current(epoch) || request != filterEpoch) return;
                visible = result;
                itemAdapter.notifyDataSetChanged();
                ((RecyclerView) root.findViewById(R.id.materialPickerItems)).scrollToPosition(0);
                ((TextView) root.findViewById(R.id.materialPickerCount)).setText(getString(R.string.receipt_material_result_count, result.size()));
                root.findViewById(R.id.materialPickerEmpty).setVisibility(result.isEmpty() ? View.VISIBLE : View.GONE);
            });
        });
    }

    private void selection() {
        MaterialCatalog.Item item = catalog == null ? null : catalog.find(selected);
        ((TextView) root.findViewById(R.id.materialPickerSelected)).setText(item == null
                ? getString(R.string.receipt_material_no_selection)
                : getString(R.string.receipt_material_selected, item.name + " [" + item.code + "]"));
        View button = root.findViewById(R.id.materialPickerConfirm);
        button.setEnabled(item != null);
        button.setAlpha(item == null ? 0.45f : 1f);
    }

    private void hideKeyboard() {
        if (root == null) return;
        InputMethodManager keyboard = (InputMethodManager) requireContext().getSystemService(android.content.Context.INPUT_METHOD_SERVICE);
        if (keyboard != null) keyboard.hideSoftInputFromWindow(root.getWindowToken(), 0);
        root.requestFocus();
    }

    @Override
    public void onStart() {
        super.onStart();
        Window window = requireDialog().getWindow();
        if (window == null) return;
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        root.getViewTreeObserver().addOnGlobalLayoutListener(windowLayout);
        activityDecor = requireActivity().getWindow().getDecorView();
        activityDecor.getViewTreeObserver().addOnGlobalLayoutListener(windowLayout);
        fitWindow();
    }

    private void fitWindow() {
        if (root == null || getDialog() == null || getDialog().getWindow() == null) return;
        Window window = getDialog().getWindow();
        Rect visibleFrame = new Rect();
        activityDecor.getWindowVisibleDisplayFrame(visibleFrame);
        int screenHeight = getResources().getDisplayMetrics().heightPixels;
        int available = visibleFrame.height() > 0 ? visibleFrame.height() : screenHeight;
        boolean keyboard = screenHeight - available > screenHeight / 4;
        int padding = getResources().getDimensionPixelSize(keyboard ? R.dimen.dp_6 : R.dimen.dp_12);
        if (root.getPaddingTop() != padding) {
            root.setPadding(padding, padding, padding, padding);
            root.findViewById(R.id.materialPickerHeader).setVisibility(keyboard ? View.GONE : View.VISIBLE);
            root.findViewById(R.id.materialPickerCount).setVisibility(keyboard ? View.GONE : View.VISIBLE);
            topMargin(R.id.materialPickerSearchRow, keyboard ? R.dimen.dp_4 : R.dimen.dp_10);
            topMargin(R.id.materialPickerFooter, keyboard ? R.dimen.dp_4 : R.dimen.dp_10);
        }
        // 固定横屏设备的浮动 Window 可能只平移而不缩小，按键盘上方真实区域限制高度。
        int width = Math.min(getResources().getDimensionPixelSize(R.dimen.dp_520),
                getResources().getDisplayMetrics().widthPixels - getResources().getDimensionPixelSize(R.dimen.dp_16));
        int height = Math.min(getResources().getDimensionPixelSize(R.dimen.dp_300),
                available - getResources().getDimensionPixelSize(R.dimen.dp_24));
        // 长名称与键盘不能挤掉可选清单和底部操作；完整原因仍可在提示区内滚动阅读。
        int noticeLimit = Math.min(getResources().getDimensionPixelSize(R.dimen.dp_64),
                Math.max(getResources().getDimensionPixelSize(R.dimen.dp_24), height / 4));
        if (noticeMaxHeight != noticeLimit) {
            noticeMaxHeight = noticeLimit;
            ((cc.huoyan.receipt.common.ui.BoundedDialogLayout) root.findViewById(R.id.materialPickerNotice))
                    .setMaxHeight(noticeLimit);
        }
        if (height > 0 && (window.getAttributes().width != width || window.getAttributes().height != height))
            window.setLayout(width, height);
    }

    private void topMargin(int id, int dimension) {
        View child = root.findViewById(id);
        ViewGroup.MarginLayoutParams params = (ViewGroup.MarginLayoutParams) child.getLayoutParams();
        params.topMargin = getResources().getDimensionPixelSize(dimension);
        child.setLayoutParams(params);
    }

    @Override
    public void onSaveInstanceState(Bundle state) {
        state.putString("query", query);
        state.putString("category", category);
        state.putString("selected", selected);
        super.onSaveInstanceState(state);
    }

    @Override
    public void onCancel(DialogInterface dialog) {
        cancelled = true;
        super.onCancel(dialog);
    }

    @Override
    public void onDismiss(DialogInterface dialog) {
        // 配置变化销毁旧 Window 不属于取消，重建后仍需继续当前选料。
        if (confirmed || cancelled) {
            Bundle result = request();
            result.putBoolean("confirmed", confirmed);
            getParentFragmentManager().setFragmentResult(DISMISS, result);
        }
        super.onDismiss(dialog);
    }

    @Override
    public void onDestroyView() {
        root.getViewTreeObserver().removeOnGlobalLayoutListener(windowLayout);
        if (activityDecor != null)
            activityDecor.getViewTreeObserver().removeOnGlobalLayoutListener(windowLayout);
        activityDecor = null;
        ++viewEpoch;
        ++filterEpoch;
        root = null;
        catalog = null;
        super.onDestroyView();
    }

    @Override
    public void onDestroy() {
        worker.shutdownNow();
        super.onDestroy();
    }

    private final class ItemAdapter extends RecyclerView.Adapter<Holder> {
        @Override
        public Holder onCreateViewHolder(ViewGroup parent, int type) {
            return new Holder(LayoutInflater.from(parent.getContext()).inflate(R.layout.receipt_material_picker_item, parent, false));
        }

        @Override
        public void onBindViewHolder(Holder holder, int position) {
            MaterialCatalog.Item item = visible.get(position);
            ((TextView) holder.itemView.findViewById(R.id.materialPickerItemName)).setText(item.name);
            ((TextView) holder.itemView.findViewById(R.id.materialPickerItemCode)).setText(getString(R.string.rd_material_code, item.code));
            ((TextView) holder.itemView.findViewById(R.id.materialPickerItemUnit)).setText(getString(R.string.rd_material_unit, ReceiptText.unit(requireContext(), item.unit)) + (item.specification.isEmpty() ? "" : " · " + item.specification));
            holder.itemView.setSelected(item.id.equals(selected));
            holder.itemView.setContentDescription(item.name + " [" + item.code + "]");
            holder.itemView.setOnClickListener(v -> {
                selected = item.id;
                notifyDataSetChanged();
                selection();
            });
        }

        @Override
        public int getItemCount() {
            return visible.size();
        }
    }

    private final class CategoryAdapter extends RecyclerView.Adapter<Holder> {
        @Override
        public Holder onCreateViewHolder(ViewGroup parent, int type) {
            return new Holder(LayoutInflater.from(parent.getContext()).inflate(R.layout.receipt_material_picker_category, parent, false));
        }

        @Override
        public void onBindViewHolder(Holder holder, int position) {
            MaterialCatalog.Category group = catalog.categories().get(position);
            TextView label = (TextView) holder.itemView;
            String categoryLabel = group.value == null ? getString(R.string.rd_category_all)
                    : group.value.isEmpty() ? getString(R.string.rd_category_none) : group.value;
            label.setText(getString(R.string.rd_category_count, categoryLabel, group.count));
            label.setSelected(Objects.equals(group.value, category));
            label.setOnClickListener(v -> {
                category = group.value;
                notifyDataSetChanged();
                filter();
            });
        }

        @Override
        public int getItemCount() {
            return catalog == null ? 0 : catalog.categories().size();
        }
    }

    private static final class Holder extends RecyclerView.ViewHolder {
        Holder(View view) {
            super(view);
        }
    }
}
