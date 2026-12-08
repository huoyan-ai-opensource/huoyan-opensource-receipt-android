package cc.huoyan.app.aidl;

import android.os.Parcel;
import android.os.Parcelable;

/**
 * SDK 绑定请求的原包名载体；回执使用 Parcel.readValue，类全名属于固定跨进程协议。
 */
public final class BindDeviceParcel implements Parcelable {
    /**
     * JAR 发行配置提供的正整数客户归属。
     */
    private final long accountId;
    /**
     * 第三方门店或账号的原始字符串标识。
     */
    private final String shopId;
    /**
     * 可选门店名称，空值由 SDK 按正式契约处理。
     */
    private final String shopName;
    /**
     * 可选门店编号，未传时由后端生成。
     */
    private final String shopNo;

    /**
     * 按 SDK 固定字段顺序构造请求，不转换外部标识类型。
     */
    public BindDeviceParcel(long accountId, String shopId, String shopName, String shopNo) {
        this.accountId = accountId;
        this.shopId = shopId;
        this.shopName = shopName;
        this.shopNo = shopNo;
    }

    /**
     * 读取 SDK 原样回显的字段，顺序不得调整。
     */
    private BindDeviceParcel(Parcel parcel) {
        accountId = parcel.readLong();
        shopId = parcel.readString();
        shopName = parcel.readString();
        shopNo = parcel.readString();
    }

    /**
     * 返回客户归属。
     */
    public long getAccountId() {
        return accountId;
    }

    /**
     * 返回外部门店或账号标识。
     */
    public String getShopId() {
        return shopId;
    }

    /**
     * 返回可选门店名称。
     */
    public String getShopName() {
        return shopName;
    }

    /**
     * 返回可选门店编号。
     */
    public String getShopNo() {
        return shopNo;
    }

    /**
     * 写入 SDK 已声明的四字段布局。
     */
    @Override
    public void writeToParcel(Parcel parcel, int flags) {
        parcel.writeLong(accountId);
        parcel.writeString(shopId);
        parcel.writeString(shopName);
        parcel.writeString(shopNo);
    }

    /**
     * 请求不携带文件描述符。
     */
    @Override
    public int describeContents() {
        return 0;
    }

    /**
     * 原类名下的公开 CREATOR 供 Android 解码回执内嵌请求。
     */
    public static final Creator<BindDeviceParcel> CREATOR = new Creator<BindDeviceParcel>() {
        @Override
        public BindDeviceParcel createFromParcel(Parcel parcel) {
            return new BindDeviceParcel(parcel);
        }

        @Override
        public BindDeviceParcel[] newArray(int size) {
            return new BindDeviceParcel[size];
        }
    };
}
