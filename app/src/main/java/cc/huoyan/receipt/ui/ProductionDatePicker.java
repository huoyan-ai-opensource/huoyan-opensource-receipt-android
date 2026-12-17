package cc.huoyan.receipt.ui;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.ContextWrapper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.TextView;

import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.DayOfWeek;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.util.Locale;

import cc.huoyan.receipt.R;
import cc.huoyan.receipt.common.LocalePreference;
import cc.huoyan.receipt.common.ui.BoundedDialogLayout;
import cc.huoyan.receipt.common.ui.WindowUtil;

/**
 * 生产日期使用应用内日历；确认或清空才回填，取消保留原值。
 */
final class ProductionDatePicker {
    private static final int MIN_YEAR = 1900;
    private static final int MAX_YEAR = 2100;

    private ProductionDatePicker() {
    }

    static void bind(EditText field) {
        field.setFocusable(false);
        field.setCursorVisible(false);
        field.setShowSoftInputOnFocus(false);
        field.setHint(R.string.rd_production_date_hint);
        field.setOnClickListener(view -> new CalendarDialog(field).show());
    }

    private enum Mode {DAY, MONTH, YEAR}

    private static final class CalendarDialog {
        private final EditText field;
        private final Dialog dialog;
        private final View root;
        private final RecyclerView calendar;
        private final GridLayoutManager grid;
        private final CalendarAdapter adapter = new CalendarAdapter();
        private LocalDate selected = LocalDate.now();
        private YearMonth month;
        private Mode mode = Mode.DAY;
        private int firstYear;

        CalendarDialog(EditText field) {
            this.field = field;
            try {
                LocalDate existing = LocalDate.parse(field.getText().toString());
                if (existing.getYear() >= MIN_YEAR && existing.getYear() <= MAX_YEAR)
                    selected = existing;
            } catch (RuntimeException ignored) {
                // 空值或历史非法值只影响初始定位，取消时仍保留原字段。
            }
            month = YearMonth.from(selected);
            firstYear = Math.min(MAX_YEAR - 11, Math.max(MIN_YEAR, month.getYear() - 5));
            dialog = new Dialog(field.getContext());
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
            root = LayoutInflater.from(field.getContext()).inflate(R.layout.receipt_date_dialog, null);
            dialog.setContentView(root);
            calendar = root.findViewById(R.id.dateCalendar);
            grid = new GridLayoutManager(field.getContext(), 7);
            calendar.setLayoutManager(grid);
            calendar.setItemAnimator(null);
            calendar.setAdapter(adapter);
            root.findViewById(R.id.datePrevious).setOnClickListener(v -> move(-1));
            root.findViewById(R.id.dateNext).setOnClickListener(v -> move(1));
            root.findViewById(R.id.dateYear).setOnClickListener(v -> changeMode(Mode.YEAR));
            root.findViewById(R.id.dateMonth).setOnClickListener(v -> changeMode(Mode.MONTH));
            root.findViewById(R.id.dateCancel).setOnClickListener(v -> dialog.dismiss());
            root.findViewById(R.id.dateClear).setOnClickListener(v -> commit(""));
            root.findViewById(R.id.dateConfirm).setOnClickListener(v -> commit(selected.toString()));
        }

        void show() {
            // 日期弹窗属于当前输入框；父弹窗关闭、页面重绘或销毁时同步释放窗口。
            View.OnAttachStateChangeListener owner = new View.OnAttachStateChangeListener() {
                @Override
                public void onViewAttachedToWindow(View view) {
                }

                @Override
                public void onViewDetachedFromWindow(View view) {
                    dialog.dismiss();
                }
            };
            field.addOnAttachStateChangeListener(owner);
            dialog.setOnDismissListener(ignored -> field.removeOnAttachStateChangeListener(owner));
            render();
            WindowUtil.showImmersive(dialog);
            Window window = dialog.getWindow();
            if (window == null) return;
            Context context = field.getContext();
            while (context instanceof ContextWrapper && !(context instanceof Activity))
                context = ((ContextWrapper) context).getBaseContext();
            View decor = context instanceof Activity ? ((Activity) context).getWindow().getDecorView() : root;
            int inset = field.getResources().getDimensionPixelSize(R.dimen.dp_16);
            int width = decor.getWidth() > 0 ? decor.getWidth() : field.getResources().getDisplayMetrics().widthPixels;
            int height = decor.getHeight() > 0 ? decor.getHeight() : field.getResources().getDisplayMetrics().heightPixels;
            ((BoundedDialogLayout) root).setMaxHeight(height - inset);
            window.setBackgroundDrawableResource(android.R.color.transparent);
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
            window.setLayout(Math.min(field.getResources().getDimensionPixelSize(R.dimen.dp_260),
                    width - inset), ViewGroup.LayoutParams.WRAP_CONTENT);
        }

        private void commit(String value) {
            if (field.isAttachedToWindow()) field.setText(value);
            dialog.dismiss();
        }

        private void changeMode(Mode target) {
            mode = mode == target ? Mode.DAY : target;
            firstYear = Math.min(MAX_YEAR - 11, Math.max(MIN_YEAR, month.getYear() - 5));
            render();
        }

        private void move(int direction) {
            if (mode == Mode.YEAR) {
                firstYear = Math.min(MAX_YEAR - 11, Math.max(MIN_YEAR, firstYear + direction * 12));
            } else {
                YearMonth next = mode == Mode.MONTH ? month.plusYears(direction) : month.plusMonths(direction);
                if (next.getYear() >= MIN_YEAR && next.getYear() <= MAX_YEAR) month = next;
            }
            render();
        }

        private void render() {
            ((TextView) root.findViewById(R.id.dateSelected)).setText(selected.format(
                    DateTimeFormatter.ofPattern(field.getContext().getString(R.string.rd_date_pattern), locale())));
            ((TextView) root.findViewById(R.id.dateYear)).setText(mode == Mode.YEAR
                    ? field.getContext().getString(R.string.rd_year_range, firstYear, firstYear + 11)
                    : field.getContext().getString(R.string.rd_year, month.getYear()) + " ▾");
            ((TextView) root.findViewById(R.id.dateMonth)).setText(monthLabel(month) + " ▾");
            root.findViewById(R.id.dateYear).setSelected(mode == Mode.YEAR);
            root.findViewById(R.id.dateMonth).setSelected(mode == Mode.MONTH);
            ((TextView) root.findViewById(R.id.dateYear)).setTextColor(mode == Mode.YEAR ? 0xFFFFFFFF : 0xFF293A51);
            ((TextView) root.findViewById(R.id.dateMonth)).setTextColor(mode == Mode.MONTH ? 0xFFFFFFFF : 0xFF293A51);
            boolean previous = mode == Mode.YEAR ? firstYear > MIN_YEAR
                    : mode == Mode.MONTH ? month.getYear() > MIN_YEAR : month.isAfter(YearMonth.of(MIN_YEAR, 1));
            boolean next = mode == Mode.YEAR ? firstYear + 11 < MAX_YEAR
                    : mode == Mode.MONTH ? month.getYear() < MAX_YEAR : month.isBefore(YearMonth.of(MAX_YEAR, 12));
            root.findViewById(R.id.datePrevious).setEnabled(previous);
            root.findViewById(R.id.datePrevious).setAlpha(previous ? 1f : .3f);
            root.findViewById(R.id.dateNext).setEnabled(next);
            root.findViewById(R.id.dateNext).setAlpha(next ? 1f : .3f);
            grid.setSpanCount(mode == Mode.DAY ? 7 : 3);
            adapter.notifyDataSetChanged();
            calendar.scrollToPosition(0);
        }

        private Locale locale() {
            return LocalePreference.locale(field.getContext());
        }

        private String monthLabel(YearMonth value) {
            return value.format(DateTimeFormatter.ofPattern(field.getContext().getString(R.string.rd_month_pattern), locale()));
        }

        private final class CalendarAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
            @Override
            public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup parent, int type) {
                return new RecyclerView.ViewHolder(LayoutInflater.from(parent.getContext())
                        .inflate(R.layout.receipt_date_cell, parent, false)) {
                };
            }

            @Override
            public void onBindViewHolder(RecyclerView.ViewHolder holder, int position) {
                TextView cell = (TextView) holder.itemView;
                int value;
                boolean chosen;
                String text;
                String description;
                if (mode == Mode.YEAR) {
                    value = firstYear + position;
                    chosen = value == month.getYear();
                    text = field.getContext().getString(R.string.rd_year, value);
                    description = text;
                } else if (mode == Mode.MONTH) {
                    value = position + 1;
                    chosen = value == month.getMonthValue();
                    text = monthLabel(month.withMonth(value));
                    description = month.withMonth(value).format(DateTimeFormatter.ofPattern(
                            field.getContext().getString(R.string.rd_year_month_pattern), locale()));
                } else {
                    int offset = month.atDay(1).getDayOfWeek().getValue() - 1;
                    value = position - 7 - offset + 1;
                    boolean day = position >= 7 && value >= 1 && value <= month.lengthOfMonth();
                    chosen = day && selected.equals(month.atDay(value));
                    text = position < 7 ? DayOfWeek.of(position + 1).getDisplayName(TextStyle.NARROW, locale()) : day ? Integer.toString(value) : "";
                    description = day ? month.atDay(value).toString() : position < 7
                            ? DayOfWeek.of(position + 1).getDisplayName(TextStyle.FULL, locale()) : null;
                }
                boolean actionable = mode != Mode.DAY || position >= 7 && value >= 1 && value <= month.lengthOfMonth();
                cell.setText(text);
                cell.setContentDescription(description);
                cell.setSelected(chosen);
                cell.setEnabled(actionable);
                cell.setClickable(actionable);
                cell.setFocusable(actionable);
                cell.setTextColor(chosen ? 0xFFFFFFFF : actionable ? 0xFF293A51 : 0xFF8792A3);
                int height = mode == Mode.DAY ? R.dimen.dp_22 : R.dimen.dp_30;
                cell.getLayoutParams().height = cell.getResources().getDimensionPixelSize(height);
                cell.setOnClickListener(actionable ? v -> {
                    if (mode == Mode.YEAR) {
                        month = month.withYear(value);
                        mode = Mode.MONTH;
                    } else if (mode == Mode.MONTH) {
                        month = month.withMonth(value);
                        mode = Mode.DAY;
                    } else selected = month.atDay(value);
                    render();
                } : null);
            }

            @Override
            public int getItemCount() {
                if (mode != Mode.DAY) return 12;
                int days = month.atDay(1).getDayOfWeek().getValue() - 1 + month.lengthOfMonth();
                return 7 + (days + 6) / 7 * 7;
            }
        }
    }
}
