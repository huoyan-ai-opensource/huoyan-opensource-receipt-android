package cc.huoyan.receipt.sdk.client.internal.aidl.object;

import android.os.BadParcelableException;
import android.os.Parcel;

import com.google.gson.JsonObject;

import cc.huoyan.app.aidl.BindDeviceParcel;

/**
 * 只读取 SDK 绑定回执的固定布局，外层采用手工事务，不改变已有 AIDL 方法编号。
 */
public final class BindingResultParcel {
    /**
     * 工具类只提供回执解码。
     */
    private BindingResultParcel() {
    }

    /**
     * 按 code、reason、writeValue(request)、七个后端字段的正式顺序读取。
     */
    public static JsonObject read(Parcel parcel) {
        int code = parcel.readInt();
        String reason = parcel.readString();
        Object nested = parcel.readValue(BindDeviceParcel.class.getClassLoader());
        if (nested != null && !(nested instanceof BindDeviceParcel))
            throw new BadParcelableException("SDK 绑定回执的请求载体类型无效");
        JsonObject result = new JsonObject();
        result.addProperty("code", code);
        result.addProperty("reason", reason);
        if (nested != null) {
            BindDeviceParcel request = (BindDeviceParcel) nested;
            JsonObject echo = new JsonObject();
            echo.addProperty("account_id", request.getAccountId());
            echo.addProperty("shop_id", request.getShopId());
            echo.addProperty("shop_name", request.getShopName());
            echo.addProperty("shop_no", request.getShopNo());
            result.add("request", echo);
        }
        JsonObject response = new JsonObject();
        for (String field : new String[]{"account_id", "account_name", "shop_id", "shop_name", "shop_no",
                "shop_address", "shop_phone"})
            response.addProperty(field, parcel.readString());
        if (code == 0) result.add("response", response);
        return result;
    }
}
