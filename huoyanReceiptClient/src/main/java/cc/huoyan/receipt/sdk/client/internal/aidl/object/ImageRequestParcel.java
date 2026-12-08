package cc.huoyan.receipt.sdk.client.internal.aidl.object;

import android.annotation.TargetApi;
import android.os.Build;
import android.os.Parcel;
import android.os.Parcelable;
import android.os.SharedMemory;

/**
 * 识物 SDK 的 ImageRequestParcel 线格式；共享内存按实际格式传递图片或 RGB888。
 */
@TargetApi(Build.VERSION_CODES.O_MR1)
public final class ImageRequestParcel implements Parcelable {
    private static final int FORMAT_JPEG = 2;
    private static final int FORMAT_RGB888 = 1;

    private final String shmKey;
    private final SharedMemory sharedMemory;
    private final byte[] bytes;
    private final int size;
    private final int width;
    private final int height;
    private final int format;

    public ImageRequestParcel(SharedMemory sharedMemory, int size) {
        this(sharedMemory, size, 0, 0, FORMAT_JPEG);
    }

    /**
     * RGB888 载体须携带真实宽高，沿用原有 Parcel 字段和事务编号。
     */
    public ImageRequestParcel(SharedMemory sharedMemory, int size, int width, int height) {
        this(sharedMemory, size, width, height, FORMAT_RGB888);
    }

    private ImageRequestParcel(SharedMemory sharedMemory, int size, int width, int height, int format) {
        this.shmKey = null;
        this.sharedMemory = sharedMemory;
        this.bytes = null;
        this.size = size;
        this.width = width;
        this.height = height;
        this.format = format;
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
