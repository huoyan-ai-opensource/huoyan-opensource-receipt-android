package cc.huoyan.receipt.sdk;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Looper;
import android.util.Log;

import cc.huoyan.receipt.ReceiptApplication;
import cc.huoyan.receipt.data.SPManager;
import cc.huoyan.receipt.sdk.client.HuoyanReceiptClient;
import cc.huoyan.receipt.sdk.client.HuoyanReceiptSession;
import cc.huoyan.receipt.sdk.client.SdkConfig;

import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 进程持有唯一 SDK 会话；页面和单次操作借用客户端，不拥有底层连接。
 */
public final class ReceiptSdk {
    private static final ScheduledExecutorService connectionWorker = Executors.newSingleThreadScheduledExecutor();
    private static final AtomicBoolean refreshQueued = new AtomicBoolean();
    private static final Object connectionSelection = new Object();
    private static final SharedPreferences.OnSharedPreferenceChangeListener configurationChanged = (preferences, key) -> {
        if (key == null || key.startsWith("sdk_") || "mode".equals(key)) refreshConnection();
    };
    private static HuoyanReceiptSession session;
    private static boolean started;
    private static String lastFailure;

    private ReceiptSdk() {
    }

    /**
     * 启动即后台连接，空闲时只读维护；进程终止后由系统回收绑定和套接字。
     */
    public static synchronized void start() {
        if (started) return;
        started = true;
        ReceiptApplication app = ReceiptApplication.getInstance();
        if (session == null) session = new HuoyanReceiptSession(app);
        app.getSharedPreferences("receipt_device", Context.MODE_PRIVATE)
                .registerOnSharedPreferenceChangeListener(configurationChanged);
        app.getSharedPreferences("receipt_language", Context.MODE_PRIVATE)
                .registerOnSharedPreferenceChangeListener(configurationChanged);
        connectionWorker.scheduleWithFixedDelay(ReceiptSdk::maintainConnection, 0, 10, TimeUnit.SECONDS);
    }

    /**
     * 配置变更后交后台切换连接，不阻塞设置页，也不重发任何业务写入。
     */
    private static void refreshConnection() {
        if (!refreshQueued.compareAndSet(false, true)) return;
        connectionWorker.execute(() -> {
            refreshQueued.set(false);
            maintainConnection();
        });
    }

    /**
     * 连接故障仅重建通道；未安装的可选 SDK 不阻断应用启动。
     */
    private static void maintainConnection() {
        try {
            SdkConfig config = SPManager.getInstance().getSdkConnection();
            if (config.isAidl() || SdkConfig.isLocal(config.getEndpoint())) {
                try {
                    ReceiptApplication.getInstance().getPackageManager().getPackageInfo(SdkConfig.SDK_PACKAGE, 0);
                } catch (android.content.pm.PackageManager.NameNotFoundException absent) {
                    return;
                }
            }
            HuoyanReceiptClient client = open(config);
            if (client.connect().objectConnected) client.reportClientAppInfoIfDue();
            lastFailure = null;
        } catch (CancellationException changed) {
            // 下一次维护使用最新配置，不把设置切换记成通信异常。
        } catch (Exception failure) {
            String signature = failure.getClass().getName() + ":" + failure.getMessage();
            if (!Objects.equals(signature, lastFailure))
                Log.w("ReceiptSdk", "SDK 后台连接暂不可用", failure);
            lastFailure = signature;
        }
    }

    /**
     * 借用当前进程会话；调用方的 close 只结束借用，不关闭连接。
     */
    public static HuoyanReceiptClient open() {
        return open(SPManager.getInstance().getSdkConnection());
    }

    /**
     * 固定连接快照只能借用同配置会话，旧任务不得切回已废弃的端点。
     */
    public static HuoyanReceiptClient open(SdkConfig configuration) {
        if (Looper.myLooper() == Looper.getMainLooper())
            throw new IllegalStateException("SDK 会话获取必须在后台执行");
        // 校验与切换共用锁，等待中的旧任务不能在新连接建立后将其拆掉。
        synchronized (connectionSelection) {
            if (!sameConnection(configuration, SPManager.getInstance().getSdkConnection()))
                throw new CancellationException("SDK 连接配置已变更");
            HuoyanReceiptSession owner;
            synchronized (ReceiptSdk.class) {
                if (session == null)
                    session = new HuoyanReceiptSession(ReceiptApplication.getInstance());
                owner = session;
            }
            HuoyanReceiptClient client = owner.getClient(configuration.withWsJpeg());
            if (!sameConnection(configuration, SPManager.getInstance().getSdkConnection()))
                throw new CancellationException("SDK 连接配置已变更");
            return client;
        }
    }

    private static boolean sameConnection(SdkConfig first, SdkConfig second) {
        return first != null && second != null && first.isAidl() == second.isAidl()
                && Objects.equals(first.getEndpoint(), second.getEndpoint())
                && Objects.equals(first.getLanguage(), second.getLanguage());
    }
}
