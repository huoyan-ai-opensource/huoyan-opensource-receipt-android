package cc.huoyan.receipt.sdk.client.internal.aidl.face;

import android.os.BadParcelableException;
import android.os.Parcel;
import android.os.Parcelable;

import java.util.Collections;
import java.util.List;

/** 人员样本查询回执，与 SDK 按 code、reason、typed list 顺序读写。 */
public final class UserDetailParcel implements Parcelable {
    private final int code;
    private final String reason;
    private final List<UserImageParcel> items;

    private UserDetailParcel(Parcel in) {
        code = in.readInt();
        reason = in.readString();
        List<UserImageParcel> decoded = in.createTypedArrayList(UserImageParcel.CREATOR);
        if (decoded == null || decoded.contains(null))
            throw new BadParcelableException("SDK 人脸明细缺少有效样本列表");
        items = Collections.unmodifiableList(decoded);
    }

    public int getCode() {
        return code;
    }

    public String getReason() {
        return reason;
    }

    public List<UserImageParcel> getItems() {
        return items;
    }

    @Override
    public void writeToParcel(Parcel out, int flags) {
        out.writeInt(code);
        out.writeString(reason);
        out.writeTypedList(items);
    }

    @Override
    public int describeContents() {
        return 0;
    }

    public static final Creator<UserDetailParcel> CREATOR = new Creator<UserDetailParcel>() {
        @Override
        public UserDetailParcel createFromParcel(Parcel in) {
            return new UserDetailParcel(in);
        }

        @Override
        public UserDetailParcel[] newArray(int size) {
            return new UserDetailParcel[size];
        }
    };
}
