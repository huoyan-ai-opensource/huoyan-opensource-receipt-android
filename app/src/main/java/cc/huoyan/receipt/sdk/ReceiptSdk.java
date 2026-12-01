package cc.huoyan.receipt.sdk;

import cc.huoyan.receipt.ReceiptApplication;
import cc.huoyan.receipt.data.SPManager;
import cc.huoyan.receipt.sdk.client.HuoyanReceiptClient;

/**
 * 宿主只读取连接偏好，协议、服务发现与领域路由均在客户端 JAR 内。
 */
public final class ReceiptSdk {
    private ReceiptSdk() {
    }

    public static HuoyanReceiptClient open() {
        return new HuoyanReceiptClient(ReceiptApplication.getInstance(), SPManager.getInstance().getSdkConnection());
    }
}
