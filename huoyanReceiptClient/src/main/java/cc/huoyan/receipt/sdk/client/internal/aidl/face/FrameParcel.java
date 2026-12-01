package cc.huoyan.receipt.sdk.client.internal.aidl.face;

import android.annotation.TargetApi;
import android.os.Build;
import android.os.BadParcelableException;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import android.os.Parcelable;
import android.os.SharedMemory;

import java.util.Objects;

/**
 * RGB888 紧凑帧。客户端持有发送端 FD，服务关闭跨进程接收的 FD。
 */
@TargetApi(Build.VERSION_CODES.O_MR1)
public final class FrameParcel implements Parcelable {
    public static final int CARRIER_SHM = 1;
    public static final int CARRIER_BYTES = 2;
    public static final int CARRIER_SHARED_MEMORY = 3;

    public final int carrier;
    public final ParcelFileDescriptor shmKey;
    public final SharedMemory sharedMemory;
    public final byte[] bytes;
    public final int width;
    public final int height;

    private FrameParcel(int carrier, ParcelFileDescriptor shmKey, SharedMemory sharedMemory,
                        byte[] bytes, int width, int height) {
        this.carrier = carrier;
        this.shmKey = shmKey;
        this.sharedMemory = sharedMemory;
        this.bytes = bytes;
        this.width = width;
        this.height = height;
    }

    public static FrameParcel ofShmKey(ParcelFileDescriptor shmKey, int width, int height) {
        return new FrameParcel(CARRIER_SHM, Objects.requireNonNull(shmKey), null, null, width, height);
    }

    public static FrameParcel ofBytes(byte[] bytes, int width, int height) {
        return new FrameParcel(CARRIER_BYTES, null, null, Objects.requireNonNull(bytes), width, height);
    }

    public static FrameParcel ofSharedMemory(SharedMemory memory, int width, int height) {
        return new FrameParcel(CARRIER_SHARED_MEMORY, null, Objects.requireNonNull(memory), null, width, height);
    }

    private FrameParcel(Parcel in) {
        carrier = in.readInt();
        width = in.readInt();
        height = in.readInt();
        switch (carrier) {
            case CARRIER_SHM:
                shmKey = in.readFileDescriptor();
                sharedMemory = null;
                bytes = null;
                break;
            case CARRIER_BYTES:
                shmKey = null;
                sharedMemory = null;
                bytes = in.createByteArray();
                break;
            case CARRIER_SHARED_MEMORY:
                shmKey = null;
                sharedMemory = SharedMemory.CREATOR.createFromParcel(in);
                bytes = null;
                break;
            default:
                throw new BadParcelableException("人脸帧载体无效：" + carrier);
        }
    }

    @Override
    public void writeToParcel(Parcel out, int flags) {
        out.writeInt(carrier);
        out.writeInt(width);
        out.writeInt(height);
        if (carrier == CARRIER_SHM) {
            out.writeFileDescriptor(shmKey.getFileDescriptor());
        } else if (carrier == CARRIER_SHARED_MEMORY) {
            sharedMemory.writeToParcel(out, flags);
        } else {
            out.writeByteArray(bytes);
        }
    }

    @Override
    public int describeContents() {
        return carrier == CARRIER_BYTES ? 0 : CONTENTS_FILE_DESCRIPTOR;
    }

    public static final Creator<FrameParcel> CREATOR = new Creator<FrameParcel>() {
        @Override
        public FrameParcel createFromParcel(Parcel in) {
            return new FrameParcel(in);
        }

        @Override
        public FrameParcel[] newArray(int size) {
            return new FrameParcel[size];
        }
    };
}
