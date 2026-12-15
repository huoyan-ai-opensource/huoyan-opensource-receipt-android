package cc.huoyan.receipt.sdk.client.internal.aidl.object;

import android.os.BadParcelableException;
import android.os.Parcel;
import android.os.Parcelable;

/**
 * 按识物壳已学类别列表的线序读取。缩略图只随回执传输，不参与计数。
 */
public final class ItemClazzListParcel implements Parcelable {
    public final int code;
    public final String reason;
    public final String[] clazz;
    public final long[] uidCount;
    public final long total;
    public final int current, size, pages;
    private final String[] thumbnails;

    private ItemClazzListParcel(Parcel source) {
        code = source.readInt();
        reason = source.readString();
        clazz = source.createStringArray();
        uidCount = source.createLongArray();
        total = source.readLong();
        current = source.readInt();
        size = source.readInt();
        pages = source.readInt();
        // 壳写入数组长度（-1 表示无封面）后按顺序写入每个字符串。
        thumbnails = source.createStringArray();
        if (clazz == null || uidCount == null || clazz.length != uidCount.length
                || (thumbnails != null && thumbnails.length != clazz.length))
            throw new BadParcelableException("SDK 已学类别列表字段不匹配");
    }

    @Override
    public void writeToParcel(Parcel dest, int flags) {
        dest.writeInt(code);
        dest.writeString(reason);
        dest.writeStringArray(clazz);
        dest.writeLongArray(uidCount);
        dest.writeLong(total);
        dest.writeInt(current);
        dest.writeInt(size);
        dest.writeInt(pages);
        dest.writeStringArray(thumbnails);
    }

    @Override
    public int describeContents() {
        return 0;
    }

    public static final Creator<ItemClazzListParcel> CREATOR = new Creator<ItemClazzListParcel>() {
        @Override
        public ItemClazzListParcel createFromParcel(Parcel source) {
            return new ItemClazzListParcel(source);
        }

        @Override
        public ItemClazzListParcel[] newArray(int size) {
            return new ItemClazzListParcel[size];
        }
    };
}
