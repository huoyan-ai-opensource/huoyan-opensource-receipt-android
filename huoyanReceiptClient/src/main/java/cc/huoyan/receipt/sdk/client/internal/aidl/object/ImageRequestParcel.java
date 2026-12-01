package cc.huoyan.receipt.sdk.client.internal.aidl.object;

import android.annotation.TargetApi;
import android.os.Build;
import android.os.Parcel;
import android.os.Parcelable;
import android.os.SharedMemory;

/**
 * 识物 SDK 的 ImageRequestParcel 线格式。收菜只发送共享内存中的 JPEG。
 */
@TargetApi(Build.VERSION_CODES.O_MR1)
public final class ImageRequestParcel implements Parcelable {
    private static final int FORMAT_JPEG = 2;

    private final String shmKey;
    private final SharedMemory sharedMemory;
    private final byte[] bytes;
    private final int size;
    private final int width;
    private final int height;
    private final int format;

    public ImageRequestParcel(SharedMemory sharedMemory, int size) {
        this.shmKey = null;
        this.sharedMemory = sharedMemory;
        this.bytes = null;
        this.size = size;
        this.width = 0;
        this.height = 0;
        this.format = FORMAT_JPEG;
    }

    private ImageRequestParcel(Parcel in) {
        shmKey = in.readString();
        sharedMemory = (SharedMemory) in.readValue(ImageRequestParcel.class.getClassLoader());
        bytes = in.createByteArray();
        size = in.readInt();
        width = in.readInt();
        height = in.readInt();
        format = in.readInt();
    }

    @Override
    public void writeToParcel(Parcel out, int flags) {
        out.writeString(shmKey);
        out.writeValue(sharedMemory);
        out.writeByteArray(bytes);
        out.writeInt(size);
        out.writeInt(width);
        out.writeInt(height);
        out.writeInt(format);
    }

    @Override
    public int describeContents() {
        return sharedMemory == null ? 0 : sharedMemory.describeContents();
    }

    public static final Creator<ImageRequestParcel> CREATOR = new Creator<ImageRequestParcel>() {
        @Override
        public ImageRequestParcel createFromParcel(Parcel in) {
            return new ImageRequestParcel(in);
        }

        @Override
        public ImageRequestParcel[] newArray(int size) {
            return new ImageRequestParcel[size];
        }
    };
}
