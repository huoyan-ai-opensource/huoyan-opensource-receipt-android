package cc.huoyan.receipt.ui;

import java.util.concurrent.Executor;
import java.util.concurrent.FutureTask;

import cc.huoyan.receipt.sdk.client.SdkSnapshot;

/**
 * 前台每五秒读取状态；点击及选择收菜方式后重新验证，离开页面立即废弃旧回调。
 */
final class HomeEntryPresenter {
    interface View {
        void render(HomeReceiptState state, SdkSnapshot snapshot);

        void enter(String target);

        void activate(SdkSnapshot snapshot);
    }

    interface Source extends AutoCloseable {
        SdkSnapshot read() throws Exception;

        void close();
    }

    interface Scheduler {
        void later(Runnable action);

        void cancel();
    }

    private View view;
    private final Source source;
    private final Executor worker, ui;
    private final Scheduler scheduler;
    private FutureTask<Void> flight;
    private int generation;
    private boolean active, reading;
    private String pendingTarget;

    HomeEntryPresenter(View view, Source source, Executor worker, Executor ui, Scheduler scheduler) {
        this.view = view;
        this.source = source;
        this.worker = worker;
        this.ui = ui;
        this.scheduler = scheduler;
    }

    void resume() {
        active = true;
        ++generation;
        view.render(HomeReceiptState.STARTING, null);
        query(generation, null);
    }

    void pause() {
        active = false;
        ++generation;
        scheduler.cancel();
        pendingTarget = null;
        reading = false;
        if (flight != null) flight.cancel(true);
        // 与读取共用同一个串行工作线程，避免 close 与在途 SDK 请求争用实例。
        worker.execute(source::close);
    }

    void detach() {
        pause();
        view = null;
    }

    /**
     * 空字符串代表先选收菜方式；非空目标只允许在本次检查通过后导航。
     */
    void requestEntry(String target) {
        if (!active || view == null || pendingTarget != null) return;
        scheduler.cancel();
        view.render(HomeReceiptState.STARTING, null);
        if (reading) pendingTarget = target;
        else query(generation, target);
    }

    private void query(int token, String target) {
        if (!active || view == null || token != generation || reading) return;
        reading = true;
        flight = new FutureTask<>(() -> {
            SdkSnapshot result;
            try {
                result = source.read();
            } catch (Exception failure) {
                result = null;
            }
            final SdkSnapshot snapshot = result;
            ui.execute(() -> deliver(token, target, snapshot));
            return null;
        });
        worker.execute(flight);
    }

    private void deliver(int token, String target, SdkSnapshot snapshot) {
        if (!active || view == null || token != generation) return;
        reading = false;
        if (pendingTarget != null) {
            String next = pendingTarget;
            pendingTarget = null;
            query(token, next);
            return;
        }
        HomeReceiptState state = HomeReceiptState.from(snapshot);
        view.render(state, snapshot);
        if (target != null) {
            if (state == HomeReceiptState.READY) view.enter(target);
            else if (state == HomeReceiptState.ACTIVATION_REQUIRED) view.activate(snapshot);
        }
        scheduler.later(() -> query(token, null));
    }
}
