package cc.huoyan.receipt.sdk.client;

/**
 * 保留 SDK 原始错误码；在途断线或超时不能推定写操作未执行。
 */
public final class SdkException extends Exception {
    private final Integer code;
    private final boolean resultUnknown;

    public SdkException(String message, Integer code, boolean resultUnknown, Throwable cause) {
        super(message, cause);
        this.code = code;
        this.resultUnknown = resultUnknown;
    }

    /**
     * 通信错误没有 SDK 错误码，返回 null。
     */
    public Integer getCode() {
        return code;
    }

    public boolean isResultUnknown() {
        return resultUnknown;
    }
}
