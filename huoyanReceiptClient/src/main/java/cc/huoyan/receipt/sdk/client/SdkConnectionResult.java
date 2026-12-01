package cc.huoyan.receipt.sdk.client;

/**
 * 只读连通性回执；连接成功不代表已激活或模型已经就绪。
 */
public final class SdkConnectionResult {
    public final boolean objectConnected;
    public final boolean faceConnected;

    public SdkConnectionResult(boolean objectConnected, boolean faceConnected) {
        this.objectConnected = objectConnected;
        this.faceConnected = faceConnected;
    }

    /**
     * 统一入口回复合法状态且同时声明物料、人脸能力，才算连接完整。
     */
    public boolean isConnected() {
        return objectConnected && faceConnected;
    }
}
