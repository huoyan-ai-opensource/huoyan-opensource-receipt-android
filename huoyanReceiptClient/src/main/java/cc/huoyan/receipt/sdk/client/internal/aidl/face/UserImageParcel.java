package cc.huoyan.receipt.sdk.client.internal.aidl.face;

import android.os.Parcel;
import android.os.Parcelable;

/** 人员样本的 AIDL 载荷，字段顺序与 SDK 的 UID、原图地址保持一致。 */
public final class UserImageParcel implements Parcelable {
    private final long uid;
    private final String imageUrl;

    private UserImageParcel(Parcel in) {
        uid = in.readLong();
        imageUrl = in.readString();
    }

    public long getUid() {
        return uid;
    }

    public String getImageUrl() {
        return imageUrl == null ? "" : imageUrl;
    }

    @Override
    public void writeToParcel(Parcel out, int flags) {
        out.writeLong(uid);
        out.writeString(imageUrl);
    }

    @Override
    public int describeContents() {
        return 0;
    }

    public static final Creator<UserImageParcel> CREATOR = new Creator<UserImageParcel>() {
        @Override
        public UserImageParcel createFromParcel(Parcel in) {
            return new UserImageParcel(in);
        }

        @Override
        public UserImageParcel[] newArray(int size) {
            return new UserImageParcel[size];
        }
    };
}
