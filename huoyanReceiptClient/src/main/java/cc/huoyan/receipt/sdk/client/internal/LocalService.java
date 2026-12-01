package cc.huoyan.receipt.sdk.client.internal;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Build;
import android.os.IBinder;

import cc.huoyan.receipt.sdk.client.SdkConfig;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * 持有指定的本机 AIDL 服务，断开后由下一次工作线程调用重新绑定。
 */
final class LocalService implements AutoCloseable {
    private final Context context;
    private final ComponentName component;
    private final String action;
    private final String descriptor;
    private Binding connection;
    private boolean closed;

    LocalService(Context context, String serviceClass, String action, String descriptor) {
        this.context = context;
        this.component = new ComponentName(SdkConfig.SDK_PACKAGE, serviceClass);
        this.action = action;
        this.descriptor = descriptor;
    }

    /**
     * 工作线程等待绑定完成，系统在主线程交付 ServiceConnection。
     */
    IBinder connect() throws Exception {
        if (closed) throw new IllegalStateException("SDK 客户端已关闭");
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O_MR1)
            throw new IllegalStateException("本机 AIDL 需要 Android 8.1 或更高版本");
        Binding previous = connection;
        if (previous != null) {
            IBinder current = previous.binder;
            if (current != null && current == previous.verified && current.isBinderAlive()) return current;
        }
        unbind();
        Binding pending = new Binding();
        connection = pending;
        try {
            Intent intent = new Intent(action).setComponent(component);
            if (!context.bindService(intent, pending, Context.BIND_AUTO_CREATE))
                throw new IllegalStateException("无法绑定收菜 SDK，请安装 " + SdkConfig.SDK_PACKAGE);
            IBinder connected = pending.ready.get(15, TimeUnit.SECONDS);
            if (!descriptor.equals(connected.getInterfaceDescriptor()))
                throw new IllegalStateException("SDK 服务接口不匹配，请安装配套收菜 SDK");
            if (!connected.isBinderAlive() || pending.binder != connected)
                throw new IllegalStateException("SDK 服务已断开，请重新操作");
            pending.verified = connected;
            return connected;
        } catch (Exception error) {
            unbind();
            if (error instanceof InterruptedException) Thread.currentThread().interrupt();
            Throwable cause = error.getCause() == null ? error : error.getCause();
            String message = cause instanceof TimeoutException
                    ? "服务绑定超时，请检查 SDK 是否能正常启动" : cause.getMessage();
            throw new IllegalStateException("启动收菜 SDK 失败：" + message, cause);
        }
    }

    void invalidate(IBinder verifiedBinder) {
        if (connection != null && connection.verified == verifiedBinder) unbind();
    }

    private void unbind() {
        Binding current = connection;
        connection = null;
        if (current == null) return;
        try {
            context.unbindService(current);
        } catch (IllegalArgumentException ignored) { /* 未注册的绑定可直接释放。 */ }
    }

    @Override
    public void close() {
        closed = true;
        unbind();
    }

    // 系统回调只写入本轮绑定，旧回调到达时不会覆盖下一轮连接的 Binder。
    private static final class Binding implements ServiceConnection {
        private final CompletableFuture<IBinder> ready = new CompletableFuture<>();
        private volatile IBinder binder;
        private IBinder verified;

        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            binder = service;
            ready.complete(service);
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            disconnect("SDK 服务已断开，请重新操作");
        }

        @Override
        public void onBindingDied(ComponentName name) {
            disconnect("SDK 服务已退出，请重新操作");
        }

        @Override
        public void onNullBinding(ComponentName name) {
            disconnect("SDK 当前未提供此 AIDL 服务，请检查 SDK 通道配置");
        }

        private void disconnect(String reason) {
            binder = null;
            ready.completeExceptionally(new IllegalStateException(reason));
        }
    }
}
