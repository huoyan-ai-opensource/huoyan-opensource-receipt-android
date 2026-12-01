package cc.huoyan.receipt.sdk.client.internal.aidl.face;

import android.os.Parcel;
import android.os.Parcelable;

/** 人脸 AIDL 版本、帧传输入口及 SDK APK 版本。 */
public final class CapabilityParcel implements Parcelable {
    public static final int API_VERSION = 1;

    private final int apiVersion;
    private final boolean sharedMemoryImage;
    private final String sdkVersionName;
    private final int sdkVersionCode;

    public CapabilityParcel(String sdkVersionName, int sdkVersionCode) {
        apiVersion = API_VERSION;
        sharedMemoryImage = true;
        this.sdkVersionName = sdkVersionName == null ? "unknown" : sdkVersionName;
        this.sdkVersionCode = sdkVersionCode == 0 ? -1 : sdkVersionCode;
    }

    private CapabilityParcel(Parcel in) {
        apiVersion = in.readInt();
        sharedMemoryImage = in.readInt() != 0;
        sdkVersionName = in.readString();
        sdkVersionCode = in.readInt();
    }

    public int getApiVersion() {
        return apiVersion;
    }

    public boolean isSharedMemoryImage() {
        return sharedMemoryImage;
    }

    public String getSdkVersionName() {
        return sdkVersionName;
    }

    public int getSdkVersionCode() {
        return sdkVersionCode;
    }

    @Override
    public void writeToParcel(Parcel out, int flags) {
        out.writeInt(apiVersion);
        out.writeInt(sharedMemoryImage ? 1 : 0);
        out.writeString(sdkVersionName);
        out.writeInt(sdkVersionCode);
    }

    @Override
    public int describeContents() {
        return 0;
    }

    public static final Creator<CapabilityParcel> CREATOR = new Creator<CapabilityParcel>() {
        @Override
        public CapabilityParcel createFromParcel(Parcel in) {
            return new CapabilityParcel(in);
        }

        @Override
        public CapabilityParcel[] newArray(int size) {
            return new CapabilityParcel[size];
        }
    };
}
