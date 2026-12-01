package cc.huoyan.receipt.sdk.client.internal.aidl.object;

import android.os.Parcel;
import android.os.Parcelable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * 类别下样本图片分页回执（Issue #110）：{@code getItemClazzImages} 的载荷——code/
 * reason 信封（0 = 成功）+ 分页元数据（total/current/size/pages）+ 当前页样本图片
 * 记录（items，按 uid 升序）。空 clazz/翻页过头为空页（正常结果非错误）。
 */
public final class ItemClazzImagePageParcel implements Parcelable {

    private final int code;
    private final String reason;
    private final long total;
    private final int current;
    private final int size;
    private final int pages;
    private final List<ItemClazzImageParcel> items;

    public ItemClazzImagePageParcel(int code, String reason, long total, int current,
            int size, int pages, List<ItemClazzImageParcel> items) {
        this.code = code;
        this.reason = reason;
        this.total = total;
        this.current = current;
        this.size = size;
        this.pages = pages;
        this.items = items == null
                ? Collections.<ItemClazzImageParcel>emptyList()
                : Collections.unmodifiableList(new ArrayList<>(items));
    }

    public int getCode() {
        return code;
    }

    public String getReason() {
        return reason;
    }

    public long getTotal() {
        return total;
    }

    public int getCurrent() {
        return current;
    }

    public int getSize() {
        return size;
    }

    public int getPages() {
        return pages;
    }

    public List<ItemClazzImageParcel> getItems() {
        return items;
    }

    private ItemClazzImagePageParcel(Parcel parcel) {
        code = parcel.readInt();
        reason = parcel.readString();
        total = parcel.readLong();
        current = parcel.readInt();
        size = parcel.readInt();
        pages = parcel.readInt();
        items = parcel.createTypedArrayList(ItemClazzImageParcel.CREATOR);
        if (items == null) {
            throw new IllegalArgumentException("反序列化数据非法：items 为 null");
        }
    }

    @Override
    public void writeToParcel(Parcel parcel, int flags) {
        parcel.writeInt(code);
        parcel.writeString(reason);
        parcel.writeLong(total);
        parcel.writeInt(current);
        parcel.writeInt(size);
        parcel.writeInt(pages);
        parcel.writeTypedList(items);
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
        if (!(other instanceof ItemClazzImagePageParcel)) {
            return false;
        }
        ItemClazzImagePageParcel that = (ItemClazzImagePageParcel) other;
        return code == that.code
                && total == that.total
                && current == that.current
                && size == that.size
                && pages == that.pages
                && Objects.equals(reason, that.reason)
                && Objects.equals(items, that.items);
    }

    @Override
    public int hashCode() {
        return Objects.hash(code, reason, total, current, size, pages, items);
    }

    @Override
    public String toString() {
        return "ItemClazzImagePageParcel(code=" + code + ", reason=" + reason
                + ", total=" + total + ", current=" + current
                + ", size=" + size + ", pages=" + pages + ", items=" + items + ")";
    }

    public static final Creator<ItemClazzImagePageParcel> CREATOR =
            new Creator<ItemClazzImagePageParcel>() {
                @Override
                public ItemClazzImagePageParcel createFromParcel(Parcel parcel) {
                    return new ItemClazzImagePageParcel(parcel);
                }

                @Override
                public ItemClazzImagePageParcel[] newArray(int size) {
                    return new ItemClazzImagePageParcel[size];
                }
            };
}
