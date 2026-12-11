package cc.huoyan.receipt.sdk.client;

/**
 * 账套分区切换结果：{@code openScope(scope)} 的不可变返回值。
 *
 * <p>{@code existed=true} 表示该账套在本机已有学习数据，可直接识别；
 * {@code migrated=true} 表示本次把改造前的老数据迁进了该分区。</p>
 */
public final class SdkScopeSwitch {

    private final String scope;
    private final boolean existed;
    private final boolean migrated;
    private final long tookMs;

    public SdkScopeSwitch(String scope, boolean existed, boolean migrated, long tookMs) {
        this.scope = scope == null ? "" : scope;
        this.existed = existed;
        this.migrated = migrated;
        this.tookMs = tookMs;
    }

    public String getScope() {
        return scope;
    }

    public boolean isExisted() {
        return existed;
    }

    public boolean isMigrated() {
        return migrated;
    }

    public long getTookMs() {
        return tookMs;
    }

    public boolean existed() {
        return existed;
    }

    public boolean migrated() {
        return migrated;
    }

    public long tookMs() {
        return tookMs;
    }
}
