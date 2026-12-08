package cc.huoyan.receipt.ui;

import android.content.Context;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import cc.huoyan.receipt.R;
import cc.huoyan.receipt.common.LocalePreference;
import cc.huoyan.receipt.common.ui.AlertConfirmDialogListener;
import cc.huoyan.receipt.common.ui.AlertDialog;
import cc.huoyan.receipt.common.ui.LoadingDialog;
import cc.huoyan.receipt.data.SPManager;
import cc.huoyan.receipt.data.SPManager.SdkConnectionMode;
import cc.huoyan.receipt.sdk.client.HuoyanReceiptClient;
import cc.huoyan.receipt.sdk.client.SdkConfig;
import cc.huoyan.receipt.sdk.client.SdkConnectionResult;
import cc.huoyan.receipt.sdk.client.SdkDiscovery;

/**
 * 识物 SDK 连接页的静态布局与交互，后台任务不持有页面 Context。
 */
final class SdkConnectionPanel implements SdkConnectionPresenter.View {
    private final ScreenActivity activity;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final SdkConnectionPresenter presenter;
    private final EditText address;
    private final TextView status;
    private final TextView probe;
    private final TextView discover;
    private final RecyclerView results;
    private final AddressAdapter adapter = new AddressAdapter();
    private boolean changingAddress;

    SdkConnectionPanel(ScreenActivity activity, Bundle state) {
        this.activity = activity;
        address = activity.findViewById(R.id.wsAddress);
        status = activity.findViewById(R.id.wsStatus);
        probe = activity.findViewById(R.id.wsProbe);
        discover = activity.findViewById(R.id.wsDiscover);
        results = activity.findViewById(R.id.wsResults);
        results.setLayoutManager(new LinearLayoutManager(activity));
        results.setAdapter(adapter);
        results.addItemDecoration(new RecyclerView.ItemDecoration() {
            @Override
            public void getItemOffsets(android.graphics.Rect out, View view, RecyclerView parent, RecyclerView.State state) {
                if (parent.getChildAdapterPosition(view) > 0)
                    out.top = activity.getResources().getDimensionPixelSize(R.dimen.dp_3);
            }
        });
        SPManager sp = SPManager.getInstance();
        SdkConnectionPresenter.Store store = new SdkConnectionPresenter.Store() {
            @Override
            public SdkConnectionMode mode() {
                return sp.getSdkConnectionMode();
            }

            @Override
            public String ip() {
                return sp.getSdkLanIp();
            }

            @Override
            public void save(SdkConnectionMode mode, String ip) {
                sp.putSdkConnection(mode, ip);
            }
        };
        presenter = new SdkConnectionPresenter(this, store,
                new SdkGateway(activity.getApplicationContext()), worker, ui::post);
        address.setText(state == null ? store.ip() : state.getString("address", store.ip()));
        address.setContentDescription(activity.getString(R.string.land_sdk_device_ip));
        String draftMode = state == null ? null : state.getString("sdkMode");
        boolean wsDraft = SdkConnectionMode.LAN_WS.name().equals(draftMode) || "LOCAL_WS".equals(draftMode);
        presenter.restore(wsDraft ? SdkConnectionMode.LAN_WS : store.mode());
        activity.findViewById(R.id.sdkAidl).setOnClickListener(v -> {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O_MR1) {
                activity.error(activity.getString(R.string.sdk_local_aidl_requires_android));
                return;
            }
            presenter.selectAidl();
        });
        activity.findViewById(R.id.sdkWs).setOnClickListener(v -> presenter.selectLan());
        probe.setOnClickListener(v -> presenter.query(false, address.getText().toString()));
        discover.setOnClickListener(v -> presenter.query(true, address.getText().toString()));
        activity.findViewById(R.id.confirm).setOnClickListener(v -> presenter.save(address.getText().toString()));
        address.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (!changingAddress) presenter.addressChanged();
            }

            @Override
            public void afterTextChanged(Editable value) {
            }
        });
        resume();
    }

    @Override
    public void showChannel(SdkConnectionMode mode) {
        boolean lan = mode == SdkConnectionMode.LAN_WS;
        showTab(R.id.sdkAidl, mode == SdkConnectionMode.LOCAL_AIDL);
        showTab(R.id.sdkWs, lan);
        activity.findViewById(R.id.sdkLanContent).setVisibility(lan ? View.VISIBLE : View.GONE);
        activity.findViewById(R.id.sdkLocalContent).setVisibility(lan ? View.GONE : View.VISIBLE);
        activity.findViewById(R.id.sdkActions).setVisibility(lan ? View.VISIBLE : View.GONE);
        address.setEnabled(lan);
        ((TextView) activity.findViewById(R.id.sdkLocalStatus)).setText(R.string.land_connection_untested);
        resetQuery();
    }

    private void showTab(int id, boolean active) {
        TextView tab = activity.findViewById(id);
        tab.setSelected(active);
        tab.setTextColor(Color.parseColor(active ? "#3F3EED" : "#6E7C90"));
    }

    static int label(SdkConnectionMode mode) {
        return mode == SdkConnectionMode.LOCAL_AIDL ? R.string.land_sdk_aidl : R.string.land_sdk_ws;
    }

    @Override
    public void invalidAddress() {
        address.setError(activity.getString(R.string.ws_invalid));
        activity.error(activity.getString(R.string.ws_invalid));
    }

    @Override
    public void saved(SdkConnectionMode mode, String ip) {
        if (mode == SdkConnectionMode.LAN_WS) {
            changingAddress = true;
            address.setText(ip);
            address.setError(null);
            changingAddress = false;
        }
        activity.success(activity.getString(R.string.sdk_connection_saved, activity.getString(label(mode))));
    }

    @Override
    public void resetQuery() {
        closeLoading();
        setBusy(false);
        status.setText(R.string.land_connection_untested);
        showAddresses(java.util.Collections.emptyList());
    }

    @Override
    public void querying(boolean scan, String ip) {
        closeLoading();
        setBusy(true);
        showAddresses(java.util.Collections.emptyList());
        status.setText(R.string.land_connection_untested);
        if (activity.getSupportFragmentManager().isStateSaved()) return;
        LoadingDialog loading = new LoadingDialog(scan ? activity.getString(R.string.ws_scanning)
                : activity.getString(R.string.ws_testing, ip));
        loading.setCancelAction(() -> {
            presenter.cancel();
            resetQuery();
        });
        loading.showNow(activity.getSupportFragmentManager(), "sdkQuery");
    }

    @Override
    public void queryResult(boolean scan, String ip, SdkConnectionResult result, List<String> found) {
        closeLoading();
        setBusy(false);
        if (scan) {
            showAddresses(found);
            if (found.isEmpty()) activity.error(activity.getString(R.string.ws_not_found));
            else activity.success(activity.getString(R.string.ws_found, found.size()));
        } else {
            status.setText(result.isConnected() ? R.string.receipt_sdk_available : R.string.receipt_sdk_unavailable);
            if (result.isConnected())
                activity.success(activity.getString(R.string.ws_test_success, ip));
            else if (!result.objectConnected && !result.faceConnected)
                activity.error(activity.getString(R.string.ws_test_failed, ip));
            else activity.error(activity.getString(R.string.receipt_sdk_partial, ip,
                        connectionLabel(result.objectConnected), connectionLabel(result.faceConnected)));
        }
    }

    /**
     * 页面离开、取消和回执共用关闭路径，重建时也清除旧查询的等待遮罩。
     */
    private void closeLoading() {
        androidx.fragment.app.Fragment previous = activity.getSupportFragmentManager().findFragmentByTag("sdkQuery");
        if (previous instanceof LoadingDialog)
            ((LoadingDialog) previous).dismissAllowingStateLoss();
    }

    @Override
    public void localResult(SdkConnectionResult result) {
        TextView local = activity.findViewById(R.id.sdkLocalStatus);
        if (result.isConnected()) local.setText(R.string.land_sdk_connected);
        else if (!result.objectConnected && !result.faceConnected)
            local.setText(R.string.sdk_local_unavailable);
        else local.setText(activity.getString(R.string.receipt_sdk_local_partial,
                    connectionLabel(result.objectConnected), connectionLabel(result.faceConnected)));
    }

    private String connectionLabel(boolean connected) {
        return activity.getString(connected ? R.string.receipt_sdk_available : R.string.receipt_sdk_unavailable);
    }

    private void showAddresses(List<String> found) {
        adapter.values.clear();
        adapter.values.addAll(found);
        adapter.notifyDataSetChanged();
        results.setVisibility(found.isEmpty() ? View.GONE : View.VISIBLE);
        activity.findViewById(R.id.sdkDiscoveryEmpty).setVisibility(found.isEmpty() ? View.VISIBLE : View.GONE);
    }

    private void setBusy(boolean busy) {
        probe.setEnabled(!busy);
        discover.setEnabled(!busy);
        probe.setAlpha(busy ? 0.5f : 1f);
        discover.setAlpha(busy ? 0.5f : 1f);
    }

    /**
     * 保存和放弃共用识物 App 的确认框；非法草稿不能通过“保存”退出。
     */
    void leave(Runnable exit) {
        if (!presenter.hasUnsaved(address.getText().toString())) {
            exit.run();
            return;
        }
        if (activity.getSupportFragmentManager().findFragmentByTag("sdk_unsaved") != null) return;
        new AlertDialog(activity.getString(R.string.settings_unsaved_title),
                activity.getString(R.string.settings_unsaved_message),
                activity.getString(R.string.button_save_config), activity.getString(R.string.settings_discard_exit),
                new AlertConfirmDialogListener() {
                    @Override
                    public void onConfirm() {
                        if (presenter.save(address.getText().toString())) exit.run();
                    }

                    @Override
                    public void onCancel() {
                        exit.run();
                    }
                }).show(activity.getSupportFragmentManager(), "sdk_unsaved");
    }

    Bundle saveState() {
        Bundle state = new Bundle();
        state.putString("address", address.getText().toString());
        state.putString("sdkMode", presenter.mode().name());
        return state;
    }

    void pause() {
        presenter.cancel();
        resetQuery();
    }

    void resume() {
        presenter.connectAidl();
    }

    void close() {
        closeLoading();
        presenter.detach();
        worker.shutdownNow();
        ui.removeCallbacksAndMessages(null);
    }

    /**
     * 仅保留 Application Context，借用进程会话检查当前本机服务绑定。
     */
    private static final class SdkGateway implements SdkConnectionPresenter.Gateway {
        private final Context context;

        SdkGateway(Context context) {
            this.context = context;
        }

        @Override
        public SdkConnectionResult connectAidl() throws Exception {
            SPManager preferences = SPManager.getInstance();
            if (preferences.getSdkConnectionMode() != SdkConnectionMode.LOCAL_AIDL)
                return new SdkConnectionResult(false, false);
            SdkConfig config = preferences.getSdkConnection();
            if (!config.isAidl()) return new SdkConnectionResult(false, false);
            try (HuoyanReceiptClient client = cc.huoyan.receipt.sdk.ReceiptSdk.open(config)) {
                return client.connect();
            }
        }

        @Override
        public SdkConnectionResult probe(String ip) throws Exception {
            return SdkDiscovery.probe(SdkConfig.lan(ip).withLanguage(LocalePreference.locale(context).getLanguage()));
        }

        @Override
        public List<String> discover(String ip) throws Exception {
            return SdkDiscovery.discover(ip);
        }
    }

    private final class AddressAdapter extends RecyclerView.Adapter<AddressHolder> {
        private final List<String> values = new ArrayList<>();

        @Override
        public AddressHolder onCreateViewHolder(ViewGroup parent, int type) {
            return new AddressHolder((TextView) LayoutInflater.from(parent.getContext()).inflate(R.layout.item_ws_address, parent, false));
        }

        @Override
        public void onBindViewHolder(AddressHolder holder, int position) {
            String ip = values.get(position);
            holder.text.setText(ip);
            holder.text.setActivated(ip.equals(address.getText().toString().trim()));
            holder.text.setOnClickListener(v -> {
                presenter.cancel();
                changingAddress = true;
                address.setText(ip);
                changingAddress = false;
                notifyDataSetChanged();
            });
        }

        @Override
        public int getItemCount() {
            return values.size();
        }
    }

    private static final class AddressHolder extends RecyclerView.ViewHolder {
        private final TextView text;

        AddressHolder(TextView text) {
            super(text);
            this.text = text;
        }
    }
}
