package cc.huoyan.receipt.ui;

import java.util.Collections;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;

import cc.huoyan.receipt.data.SPManager.SdkConnectionMode;
import cc.huoyan.receipt.sdk.client.SdkConnectionResult;
import cc.huoyan.receipt.sdk.client.SdkDiscovery;

/**
 * 沿用识物连接页的草稿、保存与只读查询边界，所有回执在 UI 线程按代次交付。
 */
final class SdkConnectionPresenter {
    interface View {
        void showChannel(SdkConnectionMode mode);

        void invalidAddress();

        void saved(SdkConnectionMode mode, String ip);

        void resetQuery();

        void querying(boolean scan, String ip);

        void queryResult(boolean scan, String ip, SdkConnectionResult result, List<String> found);

        void localResult(SdkConnectionResult result);
    }

    interface Store {
        SdkConnectionMode mode();

        String ip();

        void save(SdkConnectionMode mode, String ip);
    }

    interface Gateway {
        SdkConnectionResult connectAidl() throws Exception;

        SdkConnectionResult probe(String ip) throws Exception;

        List<String> discover(String ip) throws Exception;
    }

    private View view;
    private final Store store;
    private final Gateway gateway;
    private final ExecutorService worker;
    private final Executor ui;
    private Future<?> pending;
    private int generation;
    private SdkConnectionMode mode;

    SdkConnectionPresenter(View view, Store store, Gateway gateway, ExecutorService worker, Executor ui) {
        this.view = view;
        this.store = store;
        this.gateway = gateway;
        this.worker = worker;
        this.ui = ui;
        mode = store.mode();
    }

    SdkConnectionMode mode() {
        return mode;
    }

    /**
     * 重建只恢复草稿，不能因为恢复到局域网页而保存配置。
     */
    void restore(SdkConnectionMode selectedMode) {
        cancel();
        mode = selectedMode;
        if (view != null) view.showChannel(mode);
    }

    void selectLan() {
        restore(SdkConnectionMode.LAN_WS);
    }

    /**
     * 本机 AIDL 点击即保存并连接，保留上次局域网 IP。
     */
    void selectAidl() {
        String ip = store.ip();
        if (store.mode() != SdkConnectionMode.LOCAL_AIDL) store.save(SdkConnectionMode.LOCAL_AIDL, ip);
        restore(SdkConnectionMode.LOCAL_AIDL);
        if (view != null) view.saved(mode, ip);
        connectAidl();
    }

    /**
     * 校验成功才保存连接方式与地址，失败时保留草稿。
     */
    boolean save(String address) {
        if (view == null) return false;
        if (mode == SdkConnectionMode.LOCAL_AIDL) {
            selectAidl();
            return true;
        }
        String ip = validIp(address);
        if (ip == null) return false;
        store.save(mode, ip);
        restore(mode);
        view.saved(mode, ip);
        query(false, ip);
        return true;
    }

    boolean hasUnsaved(String address) {
        return mode != store.mode() || mode == SdkConnectionMode.LAN_WS && !address.trim().equals(store.ip());
    }

    void addressChanged() {
        cancel();
        if (view != null) view.resetQuery();
    }

    /**
     * 测试与发现只读，不调用 Store；切页、输入变化及销毁均作废旧回执。
     */
    void query(boolean scan, String address) {
        if (view == null || mode != SdkConnectionMode.LAN_WS) return;
        String ip = validIp(address);
        if (ip == null) return;
        cancel();
        int request = generation;
        view.querying(scan, ip);
        Gateway source = gateway;
        pending = worker.submit(() -> {
            SdkConnectionResult result = new SdkConnectionResult(false, false);
            List<String> found = Collections.emptyList();
            try {
                if (scan) found = source.discover(ip);
                else result = source.probe(ip);
            } catch (Exception error) {
                if (error instanceof InterruptedException) Thread.currentThread().interrupt();
            }
            SdkConnectionResult completed = result;
            List<String> matches = found;
            ui.execute(() -> {
                if (view != null && request == generation)
                    view.queryResult(scan, ip, completed, matches);
            });
        });
    }

    void connectAidl() {
        if (view == null || mode != SdkConnectionMode.LOCAL_AIDL) return;
        cancel();
        int request = generation;
        Gateway source = gateway;
        pending = worker.submit(() -> {
            SdkConnectionResult result = new SdkConnectionResult(false, false);
            try {
                result = source.connectAidl();
            } catch (Exception error) {
                if (error instanceof InterruptedException) Thread.currentThread().interrupt();
            }
            SdkConnectionResult completed = result;
            ui.execute(() -> {
                if (view != null && request == generation) view.localResult(completed);
            });
        });
    }

    void cancel() {
        generation++;
        if (pending != null) {
            pending.cancel(true);
            pending = null;
        }
    }

    void detach() {
        cancel();
        view = null;
    }

    private String validIp(String address) {
        try {
            return SdkDiscovery.normalizeIp(address);
        } catch (IllegalArgumentException error) {
            view.invalidAddress();
            return null;
        }
    }
}
