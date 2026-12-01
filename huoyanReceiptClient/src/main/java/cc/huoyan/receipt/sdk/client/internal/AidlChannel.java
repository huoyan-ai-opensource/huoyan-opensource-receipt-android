package cc.huoyan.receipt.sdk.client.internal;

import android.annotation.TargetApi;
import android.content.Context;
import android.os.BadParcelableException;
import android.os.Build;
import android.os.DeadObjectException;
import android.os.IBinder;
import android.os.RemoteException;
import android.os.SharedMemory;
import android.system.OsConstants;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.nio.ByteBuffer;

import cc.huoyan.receipt.sdk.client.SdkException;
import cc.huoyan.receipt.sdk.client.internal.aidl.face.FaceBoxParcel;
import cc.huoyan.receipt.sdk.client.internal.aidl.face.FaceIdentityParcel;
import cc.huoyan.receipt.sdk.client.internal.aidl.face.FaceListParcel;
import cc.huoyan.receipt.sdk.client.internal.aidl.face.FrameParcel;
import cc.huoyan.receipt.sdk.client.internal.aidl.face.IFaceService;
import cc.huoyan.receipt.sdk.client.internal.aidl.face.IdentityResultParcel;
import cc.huoyan.receipt.sdk.client.internal.aidl.face.RegisterResultParcel;
import cc.huoyan.receipt.sdk.client.internal.aidl.face.UserCountParcel;
import cc.huoyan.receipt.sdk.client.internal.aidl.face.UserDetailParcel;
import cc.huoyan.receipt.sdk.client.internal.aidl.face.UserImageParcel;
import cc.huoyan.receipt.sdk.client.internal.aidl.object.BaseResultParcel;
import cc.huoyan.receipt.sdk.client.internal.aidl.object.CapabilityParcel;
import cc.huoyan.receipt.sdk.client.internal.aidl.object.DetectBoxParcel;
import cc.huoyan.receipt.sdk.client.internal.aidl.object.DetectResultParcel;
import cc.huoyan.receipt.sdk.client.internal.aidl.object.IObjectService;
import cc.huoyan.receipt.sdk.client.internal.aidl.object.ImageRequestParcel;
import cc.huoyan.receipt.sdk.client.internal.aidl.object.ItemClazzImagePageParcel;
import cc.huoyan.receipt.sdk.client.internal.aidl.object.ItemClazzImageParcel;
import cc.huoyan.receipt.sdk.client.internal.aidl.object.LearnResultParcel;
import cc.huoyan.receipt.sdk.client.internal.aidl.object.LicenseModelParcel;
import cc.huoyan.receipt.sdk.client.internal.aidl.object.LicenseModelsParcel;
import cc.huoyan.receipt.sdk.client.internal.aidl.object.RecognitionItemParcel;
import cc.huoyan.receipt.sdk.client.internal.aidl.object.RecognizeResultParcel;
import cc.huoyan.receipt.sdk.client.internal.aidl.object.StatusSnapshotParcel;

/**
 * 收菜 AIDL 调用。将各 Binder 的类型回执转换为客户端内部共用的结果字段。
 */
@TargetApi(Build.VERSION_CODES.O_MR1)
public final class AidlChannel implements AutoCloseable {
    private final LocalService object;
    private final LocalService face;

    public AidlChannel(Context context) {
        object = new LocalService(context, "cc.huoyan.app.comm.SdkCommService",
                "cc.huoyan.action.BIND_SDK", IObjectService.DESCRIPTOR);
        face = new LocalService(context, "cc.huoyan.face.app.comm.SdkCommService",
                "cc.huoyan.face.action.BIND_SDK", IFaceService.DESCRIPTOR);
    }

    public IBinder connectObject() throws Exception {
        return object.connect();
    }

    public JsonObject request(boolean faceDomain, String command, JsonObject params, byte[] image)
            throws Exception {
        LocalService binding = faceDomain ? face : object;
        IBinder binder = binding.connect();
        try {
            return faceDomain ? requestFace(IFaceService.Stub.asInterface(binder), command, params, image)
                    : requestObject(IObjectService.Stub.asInterface(binder), command, params, image);
        } catch (RemoteException | BadParcelableException error) {
            if (error instanceof DeadObjectException) binding.invalidate(binder);
            boolean unknown = isWrite(command);
            String message = unknown ? "SDK AIDL 通信中断，操作结果需核对"
                    : "SDK AIDL 读取失败，请检查服务连接";
            throw new SdkException(message, null, unknown, error);
        }
    }

    private static JsonObject requestObject(IObjectService service, String command, JsonObject params,
                                            byte[] image) throws Exception {
        switch (command) {
            case "getCapabilities":
                return objectCapabilities(requireReply(service.getCapabilities(), command));
            case "getStatus":
                StatusSnapshotParcel status = requireReply(service.getStatus(), command);
                checkCode(status.getCode(), status.getReason());
                return state(status.getDeviceId(), status.getSdkState(), status.getModelReady(),
                        status.getCertificateValid(), status.getKeyLost());
            case "init":
                return base(service.init(params.get("app_version").getAsString()), command);
            case "queryLicenseModels":
                return models(requireReply(service.queryLicenseModels(
                        params.get("activation_code").getAsString()), command));
            case "activate":
                return base(service.activate(params.get("activation_code").getAsString(),
                        params.get("model_code").getAsString()), command);
            case "detect":
                try (SharedMemory memory = copyFrame(image)) {
                    return detection(requireReply(service.detect(
                            new ImageRequestParcel(memory, image.length)), command));
                }
            case "recognize":
                try (SharedMemory memory = copyFrame(image)) {
                    return recognition(requireReply(service.recognize(
                            new ImageRequestParcel(memory, image.length), 0), command));
                }
            case "itemLearn":
                try (SharedMemory memory = copyFrame(image)) {
                    LearnResultParcel result = requireReply(service.itemLearn(
                            new ImageRequestParcel(memory, image.length),
                            params.get("clazz").getAsString()), command);
                    checkCode(result.getCode(), result.getReason());
                    return uid(result.getUid());
                }
            case "itemForget":
                return base(service.itemForget(params.get("clazz").getAsString()), command);
            case "itemForgetByUid":
                return base(service.itemForgetByUid(params.get("uid").getAsLong()), command);
            case "getItemClazzImages":
                return learningPage(requireReply(service.getItemClazzImages(params.get("clazz").getAsString(),
                        params.get("page").getAsInt(), params.get("size").getAsInt()), command));
            default:
                throw new IllegalArgumentException("识物 AIDL 不支持命令：" + command);
        }
    }

    private static JsonObject requestFace(IFaceService service, String command, JsonObject params,
                                          byte[] image) throws Exception {
        switch (command) {
            case "getCapabilities":
                return faceCapabilities(requireReply(service.getCapabilities(), command));
            case "getStatus":
                cc.huoyan.receipt.sdk.client.internal.aidl.face.StatusSnapshotParcel status =
                        requireReply(service.getStatus(), command);
                checkCode(status.getCode(), status.getReason());
                return state(status.getDeviceId(), status.getSdkState(), status.getModelReady(),
                        status.getCertificateValid(), status.getKeyLost());
            case "detectFace":
                try (SharedMemory memory = copyFrame(image)) {
                    return faces(requireReply(service.detectFace(faceFrame(memory, params),
                            params.get("max_faces").getAsInt()), command));
                }
            case "identify":
                try (SharedMemory memory = copyFrame(image)) {
                    return identity(requireReply(service.identify(faceFrame(memory, params)), command));
                }
            case "register":
                try (SharedMemory memory = copyFrame(image)) {
                    RegisterResultParcel result = requireReply(service.register(faceFrame(memory, params),
                            params.get("person_id").getAsLong()), command);
                    checkCode(result.code, result.reason);
                    return uid(result.uid);
                }
            case "forget":
                cc.huoyan.receipt.sdk.client.internal.aidl.face.BaseResultParcel forgotten =
                        requireReply(service.forget(params.get("person_id").getAsLong()), command);
                checkCode(forgotten.getCode(), forgotten.getReason());
                return new JsonObject();
            case "forgetByUid":
                cc.huoyan.receipt.sdk.client.internal.aidl.face.BaseResultParcel removed =
                        requireReply(service.forgetByUid(params.get("uid").getAsLong()), command);
                checkCode(removed.getCode(), removed.getReason());
                return new JsonObject();
            case "userCount":
                UserCountParcel users = requireReply(service.userCount(), command);
                checkCode(users.code, users.reason);
                JsonObject count = new JsonObject();
                count.addProperty("count", users.count);
                return count;
            case "userDetail":
                UserDetailParcel detail = requireReply(service.userDetail(params.get("person_id").getAsLong()), command);
                checkCode(detail.getCode(), detail.getReason());
                JsonArray items = new JsonArray();
                for (UserImageParcel item : detail.getItems()) {
                    JsonObject sample = new JsonObject();
                    sample.addProperty("uid", item.getUid());
                    sample.addProperty("image_available", !item.getImageUrl().isEmpty());
                    sample.addProperty("image_url", item.getImageUrl());
                    items.add(sample);
                }
                JsonObject samples = new JsonObject();
                samples.add("items", items);
                return samples;
            default:
                throw new IllegalArgumentException("人脸 AIDL 不支持命令：" + command);
        }
    }

    private static JsonObject objectCapabilities(CapabilityParcel caps) throws SdkException {
        checkCode(caps.getCode(), caps.getReason());
        if (caps.getApiVersion() < 2 || !caps.isSharedMemoryImage())
            throw new IllegalStateException("识物 AIDL 版本或图片载体不兼容，请安装配套 SDK");
        JsonObject data = new JsonObject();
        data.addProperty("sdk_version", caps.getSdkVersionName());
        data.addProperty("recognize", caps.isRecognize());
        data.addProperty("detect", caps.isDetect());
        data.addProperty("item_learn", caps.isItemLearn());
        data.addProperty("item_forget", caps.isItemForget());
        data.addProperty("item_query", caps.isItemQuery());
        return data;
    }

    private static JsonObject faceCapabilities(
            cc.huoyan.receipt.sdk.client.internal.aidl.face.CapabilityParcel caps) {
        if (caps.getApiVersion() != 1 || !caps.isSharedMemoryImage())
            throw new IllegalStateException("人脸 AIDL 版本或图片载体不兼容，请安装配套 SDK");
        JsonObject data = new JsonObject();
        data.addProperty("sdk_version", caps.getSdkVersionName());
        data.addProperty("detect_face", true);
        data.addProperty("identify", true);
        data.addProperty("register", true);
        data.addProperty("forget", true);
        data.addProperty("user_query", true);
        return data;
    }

    private static JsonObject state(String deviceId, String sdkState, Boolean modelReady,
                                    Boolean certificateValid, Boolean keyLost) {
        JsonObject data = new JsonObject();
        data.addProperty("device_id", deviceId);
        data.addProperty("sdk_state", sdkState);
        data.addProperty("model_ready", modelReady);
        data.addProperty("certificate_valid", certificateValid);
        data.addProperty("key_lost", keyLost);
        return data;
    }

    private static JsonObject models(LicenseModelsParcel result) throws SdkException {
        checkCode(result.getCode(), result.getReason());
        JsonArray items = new JsonArray();
        for (LicenseModelParcel model : result.getModels()) {
            JsonObject item = new JsonObject();
            item.addProperty("model_code", model.getModelCode());
            item.addProperty("model_name", model.getModelName());
            item.addProperty("chip", model.getChip());
            items.add(item);
        }
        JsonObject data = new JsonObject();
        data.add("models", items);
        return data;
    }

    private static JsonObject detection(DetectResultParcel result) throws SdkException {
        checkCode(result.getCode(), result.getReason());
        JsonArray boxes = new JsonArray();
        for (DetectBoxParcel box : result.getBoxes()) {
            JsonObject item = new JsonObject();
            item.addProperty("x", box.getX());
            item.addProperty("y", box.getY());
            item.addProperty("w", box.getW());
            item.addProperty("h", box.getH());
            boxes.add(item);
        }
        JsonObject data = new JsonObject();
        data.add("boxes", boxes);
        return data;
    }

    private static JsonObject recognition(RecognizeResultParcel result) throws SdkException {
        checkCode(result.getCode(), result.getReason());
        JsonArray items = new JsonArray();
        for (RecognitionItemParcel recognition : result.getItems()) {
            JsonObject item = new JsonObject();
            item.addProperty("clazz", recognition.getClazz());
            items.add(item);
        }
        JsonObject data = new JsonObject();
        data.add("items", items);
        return data;
    }

    private static JsonObject learningPage(ItemClazzImagePageParcel result) throws SdkException {
        checkCode(result.getCode(), result.getReason());
        JsonArray items = new JsonArray();
        for (ItemClazzImageParcel image : result.getItems()) {
            JsonObject item = new JsonObject();
            item.addProperty("uid", image.getUid());
            item.addProperty("image_available", image.isImageAvailable());
            item.addProperty("image_url", image.getImageUrl());
            items.add(item);
        }
        JsonObject data = new JsonObject();
        data.addProperty("total", result.getTotal());
        data.addProperty("current", result.getCurrent());
        data.addProperty("pages", result.getPages());
        data.add("items", items);
        return data;
    }

    private static JsonObject faces(FaceListParcel result) throws SdkException {
        checkCode(result.code, result.reason);
        JsonArray boxes = new JsonArray();
        for (FaceBoxParcel box : result.toItems()) {
            JsonObject item = new JsonObject();
            item.addProperty("x", box.x);
            item.addProperty("y", box.y);
            item.addProperty("w", box.w);
            item.addProperty("h", box.h);
            item.addProperty("score", box.score);
            boxes.add(item);
        }
        JsonObject data = new JsonObject();
        data.add("faces", boxes);
        return data;
    }

    private static JsonObject identity(IdentityResultParcel result) throws SdkException {
        checkCode(result.code, result.reason);
        FaceIdentityParcel identity = requireReply(result.identity, "identify");
        JsonObject data = new JsonObject();
        data.addProperty("person_id", identity.personId);
        data.addProperty("similarity", identity.similarity);
        data.addProperty("matched", identity.matched);
        return data;
    }

    private static JsonObject uid(long value) {
        JsonObject data = new JsonObject();
        data.addProperty("uid", value);
        return data;
    }

    private static FrameParcel faceFrame(SharedMemory memory, JsonObject params) {
        return FrameParcel.ofSharedMemory(memory, params.get("width").getAsInt(),
                params.get("height").getAsInt());
    }

    // Binder 只传句柄。映射在发送前解除，调用返回后发送端关闭自己的 SharedMemory。
    private static SharedMemory copyFrame(byte[] image) throws Exception {
        SharedMemory memory = SharedMemory.create("huoyan-receipt-frame", image.length);
        boolean ready = false;
        try {
            ByteBuffer mapped = memory.mapReadWrite();
            try {
                mapped.put(image);
            } finally {
                SharedMemory.unmap(mapped);
            }
            if (!memory.setProtect(OsConstants.PROT_READ))
                throw new IllegalStateException("无法设置 SDK 图像共享内存为只读");
            ready = true;
            return memory;
        } finally {
            if (!ready) memory.close();
        }
    }

    private static JsonObject base(BaseResultParcel result, String command) throws SdkException {
        requireReply(result, command);
        checkCode(result.getCode(), result.getReason());
        return new JsonObject();
    }

    private static <T> T requireReply(T result, String command) throws SdkException {
        if (result == null) throw new SdkException("SDK AIDL 回执为空：" + command, null, isWrite(command), null);
        return result;
    }

    private static void checkCode(int code, String reason) throws SdkException {
        if (code != 0) throw new SdkException("SDK " + code + "：" + (reason == null ? "" : reason), code,
                code == 40009, null);
    }

    private static boolean isWrite(String command) {
        switch (command) {
            case "init":
            case "activate":
            case "itemLearn":
            case "itemForget":
            case "itemForgetByUid":
            case "register":
            case "forget":
            case "forgetByUid":
                return true;
            default:
                return false;
        }
    }

    @Override
    public void close() {
        face.close();
        object.close();
    }
}
