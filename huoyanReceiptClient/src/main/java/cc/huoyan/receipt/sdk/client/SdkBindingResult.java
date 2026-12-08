package cc.huoyan.receipt.sdk.client;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * SDK 绑定真实回执；请求回显为外部标识，后端归属和门店字段保持原始字符串精度。
 */
public final class SdkBindingResult {
    /**
     * SDK 实际错误码，只有 0 表示成功。
     */
    public final int code;
    /**
     * SDK 实际错误说明；成功时可以为空。
     */
    public final String reason;
    /**
     * SDK 可得的请求回显；前置拒绝时可以为空。
     */
    public final Request request;
    /**
     * 后端实际归属账号，非成功回执为 null。
     */
    public final String accountId;
    /**
     * 后端实际归属账号名称。
     */
    public final String accountName;
    /**
     * 后端实际内部门店标识，不等于调用方传入的 shopId。
     */
    public final String shopId;
    /**
     * 后端实际门店名称。
     */
    public final String shopName;
    /**
     * 后端实际门店编号。
     */
    public final String shopNo;
    /**
     * 后端门店地址，保留服务端空值。
     */
    public final String shopAddress;
    /**
     * 后端门店电话，不使用其他手机号补造。
     */
    public final String shopPhone;

    /**
     * 仅由已校验的真实通道回执构建，不根据本地请求补造后端归属。
     */
    private SdkBindingResult(int code, String reason, Request request, JsonObject response) {
        this.code = code;
        this.reason = reason;
        this.request = request;
        accountId = nullableText(response, "account_id");
        accountName = nullableText(response, "account_name");
        shopId = nullableText(response, "shop_id");
        shopName = nullableText(response, "shop_name");
        shopNo = nullableText(response, "shop_no");
        shopAddress = nullableText(response, "shop_address");
        shopPhone = nullableText(response, "shop_phone");
    }

    /**
     * 解析 AIDL/WS 已归一的真实回执，损坏的成功数据不能成为成功绑定。
     */
    static SdkBindingResult parse(JsonObject result) {
        if (result == null || !result.has("code") || !result.get("code").isJsonPrimitive()
                || !result.getAsJsonPrimitive("code").isNumber())
            throw new IllegalStateException("SDK 绑定回执缺少有效错误码");
        int code = result.get("code").getAsBigDecimal().intValueExact();
        Request request = null;
        JsonElement echo = result.get("request");
        if (echo != null && !echo.isJsonNull()) {
            if (!echo.isJsonObject()) throw new IllegalStateException("SDK 绑定请求回显无效");
            JsonObject fields = echo.getAsJsonObject();
            JsonElement account = fields.get("account_id");
            if (account == null || !account.isJsonPrimitive() || !account.getAsJsonPrimitive().isNumber())
                throw new IllegalStateException("SDK 绑定请求回显缺少账号");
            long accountId = account.getAsBigDecimal().longValueExact();
            String shopId = nullableText(fields, "shop_id");
            if (accountId <= 0 || shopId == null || shopId.trim().isEmpty())
                throw new IllegalStateException("SDK 绑定请求回显字段无效");
            request = new Request(accountId, shopId, nullableText(fields, "shop_name"), nullableText(fields, "shop_no"));
        }
        JsonObject response = null;
        if (code == 0) {
            JsonElement payload = result.get("response");
            if (request == null || payload == null || !payload.isJsonObject())
                throw new IllegalStateException("SDK 绑定成功回执缺少真实归属");
            response = payload.getAsJsonObject();
            for (String field : new String[]{"account_id", "shop_id"}) {
                String value = nullableText(response, field);
                if (value == null || value.trim().isEmpty())
                    throw new IllegalStateException("SDK 绑定成功回执缺少真实归属标识");
            }
        }
        return new SdkBindingResult(code, nullableText(result, "reason"), request, response);
    }

    /**
     * 字符串只读原值，不将大整数 ID 经 double 转换，也不替换为空字符串。
     */
    private static String nullableText(JsonObject object, String field) {
        if (object == null) return null;
        JsonElement value = object.get(field);
        if (value == null || value.isJsonNull()) return null;
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString())
            throw new IllegalStateException("SDK 绑定回执字符串字段无效：" + field);
        return value.getAsString();
    }

    /**
     * 返回 SDK 错误码。
     */
    public int getCode() {
        return code;
    }

    /**
     * 返回 SDK 错误原因。
     */
    public String getReason() {
        return reason;
    }

    /**
     * 返回可得的实际请求回显。
     */
    public Request getRequest() {
        return request;
    }

    /**
     * 返回后端实际归属账号。
     */
    public String getAccountId() {
        return accountId;
    }

    /**
     * 返回后端实际归属账号名称。
     */
    public String getAccountName() {
        return accountName;
    }

    /**
     * 返回后端内部门店标识。
     */
    public String getShopId() {
        return shopId;
    }

    /**
     * 返回后端实际门店名称。
     */
    public String getShopName() {
        return shopName;
    }

    /**
     * 返回后端实际门店编号。
     */
    public String getShopNo() {
        return shopNo;
    }

    /**
     * 返回后端门店地址。
     */
    public String getShopAddress() {
        return shopAddress;
    }

    /**
     * 返回后端门店电话。
     */
    public String getShopPhone() {
        return shopPhone;
    }

    /**
     * 通信未知、绑定网络失败或云端成功但本地保存失败时，均须核对，不能自动重发。
     */
    public boolean isResultUnknown() {
        return code == 40009 || code == -20 || code == -1004;
    }

    /**
     * SDK 实际回显的输入，不暴露可修改请求对象。
     */
    public static final class Request {
        /**
         * 发行 JAR 提供的客户归属。
         */
        public final long accountId;
        /**
         * 外部门店或账号标识，保持完整原字符串。
         */
        public final String shopId;
        /**
         * 可选门店名称，可能由 SDK 按契约回填。
         */
        public final String shopName;
        /**
         * 可选门店编号。
         */
        public final String shopNo;

        /**
         * 只从真实回显构造只读快照。
         */
        private Request(long accountId, String shopId, String shopName, String shopNo) {
            this.accountId = accountId;
            this.shopId = shopId;
            this.shopName = shopName;
            this.shopNo = shopNo;
        }

        /**
         * 返回实际客户归属。
         */
        public long getAccountId() {
            return accountId;
        }

        /**
         * 返回实际外部标识。
         */
        public String getShopId() {
            return shopId;
        }

        /**
         * 返回实际门店名称。
         */
        public String getShopName() {
            return shopName;
        }

        /**
         * 返回实际门店编号。
         */
        public String getShopNo() {
            return shopNo;
        }
    }
}
