package cc.huoyan.receipt.sdk.client.internal;

import java.io.IOException;
import java.io.InputStream;
import java.util.Properties;

/**
 * 仅绑定时读取发行 JAR 的归属账号；未配置不影响识别、学习和其他既有客户端能力。
 */
public final class BundledAccount {
    /**
     * JAR 内固定配置资源，由发行工具设置，宿主不能通过绑定 API 覆盖。
     */
    private static final String CONFIG_PATH = "/raw/config";

    /**
     * 工具类不创建实例。
     */
    private BundledAccount() {
    }

    /**
     * 读取正整数归属账号；缺失、空白、非整数和 long 溢出均在发送绑定前拒绝。
     */
    public static long getAccountId() {
        try (InputStream input = BundledAccount.class.getResourceAsStream(CONFIG_PATH)) {
            if (input == null)
                throw new IllegalStateException("JAR 内缺少 raw/config，无法绑定设备");
            Properties config = new Properties();
            config.load(input);
            String value = config.getProperty("Account_id", "").trim();
            if (!value.matches("[0-9]{1,19}"))
                throw new IllegalStateException("JAR 尚未配置有效 Account_id，请先配置客户归属");
            try {
                long accountId = Long.parseLong(value);
                if (accountId > 0) return accountId;
            } catch (NumberFormatException invalid) {
                throw new IllegalStateException("JAR 的 Account_id 超出 long 范围", invalid);
            }
            throw new IllegalStateException("JAR 的 Account_id 必须大于 0");
        } catch (IOException failure) {
            throw new IllegalStateException("无法读取 JAR 内 raw/config", failure);
        }
    }
}
