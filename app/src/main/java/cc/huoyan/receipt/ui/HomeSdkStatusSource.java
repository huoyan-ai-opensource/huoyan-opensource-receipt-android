package cc.huoyan.receipt.ui;

import cc.huoyan.receipt.sdk.ReceiptSdk;
import cc.huoyan.receipt.sdk.client.HuoyanReceiptClient;
import cc.huoyan.receipt.sdk.client.SdkDomain;
import cc.huoyan.receipt.sdk.client.SdkSnapshot;

/**
 * 仅由首页独占的串行后台线程访问，返回首页时重新读取连接配置。
 */
final class HomeSdkStatusSource implements HomeEntryPresenter.Source {
    private HuoyanReceiptClient client;

    @Override
    public SdkSnapshot read() throws Exception {
        if (client == null) client = ReceiptSdk.open();
        SdkSnapshot snapshot = client.inspect();
        boolean initialized = initializeIfNeeded(snapshot.object, SdkDomain.OBJECT);
        initialized |= initializeIfNeeded(snapshot.face, SdkDomain.FACE);
        return initialized ? client.inspect() : snapshot;
    }

    private boolean initializeIfNeeded(SdkSnapshot.Domain status, SdkDomain domain) throws Exception {
        if (status == null || !"NOT_INIT".equals(status.state)) return false;
        try {
            client.initialize(domain);
        } catch (Exception failure) {
            if (Thread.currentThread().isInterrupted()) throw failure;
            // 初始化失败仍读取两域真实状态，不把失败误报为未激活，也不阻断另一域初始化。
        }
        return true;
    }

    @Override
    public void close() {
        if (client != null) client.close();
        client = null;
    }
}
