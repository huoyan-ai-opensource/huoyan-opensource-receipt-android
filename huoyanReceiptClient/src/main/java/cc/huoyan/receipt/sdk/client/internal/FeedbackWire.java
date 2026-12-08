package cc.huoyan.receipt.sdk.client.internal;

import android.os.Parcel;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.net.URI;

/**
 * 识物反馈的 WS 参数与 AIDL FeedbackParcel 共用同一组字段。
 */
public final class FeedbackWire {
    private static final String[] GEOMETRY = {"x", "y", "width", "height"};

    private FeedbackWire() {
    }

    public static boolean validPhotoUrl(String value) {
        try {
            URI url = URI.create(value);
            return url.getHost() != null && ("https".equalsIgnoreCase(url.getScheme())
                    || "http".equalsIgnoreCase(url.getScheme()));
        } catch (IllegalArgumentException | NullPointerException invalid) {
            return false;
        }
    }

    public static JsonObject params(String requestId, String photoUrl, JsonArray items) {
        if (requestId == null || requestId.trim().isEmpty() || requestId.length() > 64
                || !validPhotoUrl(photoUrl) || items == null || items.isEmpty())
            throw new IllegalArgumentException("缺少有效的反馈请求标识、图片地址或目标");
        JsonArray snapshot = items.deepCopy();
        int feedbackType = 0;
        for (JsonElement element : snapshot) {
            if (!element.isJsonObject()) throw new IllegalArgumentException("反馈目标须为对象");
            JsonObject item = element.getAsJsonObject();
            int type = itemType(item);
            if (type != 0) feedbackType = 1;
            JsonArray candidates = item.getAsJsonArray("detect");
            if (candidates == null) throw new IllegalArgumentException("反馈缺少 detect 数组");
            for (JsonElement candidate : candidates) {
                if (!candidate.isJsonObject() || requiredCode(candidate.getAsJsonObject()).isEmpty())
                    throw new IllegalArgumentException("反馈候选缺少商品编码");
                number(candidate.getAsJsonObject(), "distance");
            }
            JsonObject result = result(item);
            if (type == 2) item.add("result", new JsonObject());
            else if (result == null || requiredCode(result).isEmpty())
                throw new IllegalArgumentException("反馈缺少最终确认商品");
            for (String field : GEOMETRY) number(item, field);
        }
        JsonObject params = new JsonObject();
        params.addProperty("request_id", requestId);
        params.addProperty("photo_file_url", photoUrl);
        params.addProperty("feedback_type", feedbackType);
        params.add("items", snapshot);
        return params;
    }

    /**
     * 顺序与 SDK 的 FeedbackParcel、FeedbackItemParcel 和候选/确认结果线序一致。
     */
    static void write(Parcel parcel, JsonObject params) {
        parcel.writeString(WsChannel.text(params, "request_id"));
        parcel.writeString(WsChannel.text(params, "photo_file_url"));
        parcel.writeInt(params.get("feedback_type").getAsInt());
        JsonArray items = params.getAsJsonArray("items");
        parcel.writeInt(items.size());
        for (JsonElement entry : items) {
            JsonObject item = entry.getAsJsonObject();
            int type = itemType(item);
            parcel.writeInt(1);
            parcel.writeInt(type);
            JsonArray candidates = item.getAsJsonArray("detect");
            parcel.writeInt(candidates.size());
            for (JsonElement candidate : candidates) {
                JsonObject detect = candidate.getAsJsonObject();
                parcel.writeInt(1);
                parcel.writeString(requiredCode(detect));
                parcel.writeString(optionalText(detect, "name"));
                writeNumber(parcel, number(detect, "distance"));
            }
            JsonObject result = result(item);
            parcel.writeByte((byte) (type == 2 ? 0 : 1));
            if (type != 2) {
                parcel.writeString(requiredCode(result));
                parcel.writeString(optionalText(result, "name"));
                parcel.writeString(optionalText(result, "source"));
            }
            for (String field : GEOMETRY) writeNumber(parcel, number(item, field));
        }
    }

    private static int itemType(JsonObject item) {
        Double type = number(item, "item_type");
        if (type == null || (type != 0 && type != 1 && type != 2))
            throw new IllegalArgumentException("反馈目标类型须为 0、1 或 2");
        return type.intValue();
    }

    private static JsonObject result(JsonObject item) {
        JsonElement value = item.get("result");
        return value != null && value.isJsonObject() ? value.getAsJsonObject() : null;
    }

    private static String requiredCode(JsonObject object) {
        String text = optionalText(object, "clazz");
        return text == null ? "" : text.trim();
    }

    private static String optionalText(JsonObject object, String field) {
        JsonElement value = object.get(field);
        if (value == null || value.isJsonNull()) return null;
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString())
            throw new IllegalArgumentException("反馈字段须为文本：" + field);
        return value.getAsString();
    }

    private static Double number(JsonObject object, String field) {
        JsonElement value = object.get(field);
        if (value == null || value.isJsonNull()) return null;
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()
                || !Double.isFinite(value.getAsDouble()))
            throw new IllegalArgumentException("反馈字段须为有限数值：" + field);
        return value.getAsDouble();
    }

    private static void writeNumber(Parcel parcel, Double value) {
        parcel.writeByte((byte) (value == null ? 0 : 1));
        if (value != null) parcel.writeDouble(value);
    }
}
