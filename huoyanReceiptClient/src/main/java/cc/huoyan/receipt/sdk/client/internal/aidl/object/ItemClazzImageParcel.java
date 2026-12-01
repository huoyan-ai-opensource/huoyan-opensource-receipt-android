package cc.huoyan.receipt.sdk.client.internal.aidl.object;

import android.os.Parcel;
import android.os.Parcelable;

import java.util.Objects;

/**
 * 类别下样本图片记录回执（Issue #110）：{@code getItemClazzImages} 的单个样本条目
 * ——uid + 图片可用性 + 局域网 URL + MIME。图片缺失/损坏时 imageAvailable=false、
 * imageUrl/mimeType 为空；有图片时 imageUrl 指向局域网图片服务逻辑 URL
 * （{@code /images/<uid>}）。</p>
 */
public final class ItemClazzImageParcel implements Parcelable {

    private final long uid;
    private final boolean imageAvailable;
    private final String imageUrl;
    private final String mimeType;

    public ItemClazzImageParcel(long uid, boolean imageAvailable, String imageUrl,
            String mimeType) {
        this.uid = uid;
        this.imageAvailable = imageAvailable;
        this.imageUrl = imageUrl;
        this.mimeType = mimeType;
    }

    public long getUid() {
        return uid;
    }

    public boolean isImageAvailable() {
        return imageAvailable;
    }

    public String getImageUrl() {
        return imageUrl;
    }

    public String getMimeType() {
        return mimeType;
    }

    private ItemClazzImageParcel(Parcel parcel) {
        uid = parcel.readLong();
        imageAvailable = parcel.readByte() != 0;
        imageUrl = parcel.readString();
        mimeType = parcel.readString();
    }

    @Override
    public void writeToParcel(Parcel parcel, int flags) {
        parcel.writeLong(uid);
        parcel.writeByte((byte) (imageAvailable ? 1 : 0));
        parcel.writeString(imageUrl);
        parcel.writeString(mimeType);
    }

    @Override
    public int describeContents() {
        return 0;
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof ItemClazzImageParcel)) {
            return false;
        }
        ItemClazzImageParcel that = (ItemClazzImageParcel) other;
        return uid == that.uid
                && imageAvailable == that.imageAvailable
                && Objects.equals(imageUrl, that.imageUrl)
                && Objects.equals(mimeType, that.mimeType);
    }

    @Override
    public int hashCode() {
        return Objects.hash(uid, imageAvailable, imageUrl, mimeType);
    }

    @Override
    public String toString() {
        return "ItemClazzImageParcel(uid=" + uid + ", imageAvailable=" + imageAvailable
                + ", imageUrl=" + imageUrl + ", mimeType=" + mimeType + ")";
    }

    public static final Creator<ItemClazzImageParcel> CREATOR =
            new Creator<ItemClazzImageParcel>() {
                @Override
                public ItemClazzImageParcel createFromParcel(Parcel parcel) {
                    return new ItemClazzImageParcel(parcel);
                }

                @Override
                public ItemClazzImageParcel[] newArray(int size) {
                    return new ItemClazzImageParcel[size];
                }
            };
}
