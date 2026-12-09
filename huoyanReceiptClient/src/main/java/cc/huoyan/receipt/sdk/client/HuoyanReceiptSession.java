package cc.huoyan.receipt.sdk.client;

import android.content.Context;
import android.os.Looper;

import java.util.Objects;

/**
 * 由宿主 Application 持有的进程会话；页面和普通请求结束不关闭共享连接。
 * 不自动激活、学习或重发请求，连接检查与故障后的下一次读取由宿主后台任务发起。
 */
public final class HuoyanReceiptSession implements AutoCloseable {
    private final Context context;
    private HuoyanReceiptClient client;
    private SdkConfig config;
    private boolean closed;

    public HuoyanReceiptSession(Context context) {
        Objects.requireNonNull(context, "应用 Context 不能为空");
        this.context = Objects.requireNonNull(context.getApplicationContext(), "应用 Context 不能为空");
    }

    /**
     * 仅后台调用。同通道、地址和语言返回同一实例，兼容页面原有 try-with-resources 写法。
     * 配置切换先等待旧实例在途高层调用完成再释放；持有旧引用的调用方须重新获取客户端。
     */
    public HuoyanReceiptClient getClient(SdkConfig next) {
        requireWorker();
        Objects.requireNonNull(next, "SDK 配置不能为空");
        synchronized (this) {
            if (closed) throw new IllegalStateException("SDK 进程会话已关闭");
            if (client != null && sameConfiguration(next)) return client;
            if (client != null) client.closeConnection();
            client = null;
            config = null;
            client = HuoyanReceiptClient.processOwned(context, next);
            config = next;
            return client;
        }
    }

    private boolean sameConfiguration(SdkConfig next) {
        return config != null && config.isAidl() == next.isAidl()
                && config.usesWsJpeg() == next.usesWsJpeg()
                && config.isWsImageSendingEnabled() == next.isWsImageSendingEnabled()
                && Objects.equals(config.getEndpoint(), next.getEndpoint())
                && Objects.equals(config.getLanguage(), next.getLanguage());
    }

    /**
     * 仅进程拥有者在后台最终收尾时调用；页面关闭、切后台或停止识别不应调用。
     * 真机进程直接终止时由系统回收资源，不依赖 Application.onTerminate。
     */
    @Override
    public void close() {
        requireWorker();
        synchronized (this) {
            if (closed) return;
            closed = true;
            if (client != null) client.closeConnection();
            client = null;
            config = null;
        }
    }

    private static void requireWorker() {
        // 先检查再进入会话锁，避免主线程误用时等待正在结束的推理请求。
        if (Looper.myLooper() == Looper.getMainLooper())
            throw new IllegalStateException("SDK 会话获取及释放必须在后台执行");
    }
}
