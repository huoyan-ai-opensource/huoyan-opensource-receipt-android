package cc.huoyan.receipt.sdk.client;

/** SDK 两域学习数据清理的不可变成功结果。 */
public final class SdkLearnedDataClearResult {
    private final boolean complete;

    public SdkLearnedDataClearResult(boolean complete) {
        this.complete = complete;
    }

    public boolean isComplete() { return complete; }
}
