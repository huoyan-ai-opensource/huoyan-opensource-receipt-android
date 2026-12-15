package cc.huoyan.receipt.sdk.client.internal;

import android.annotation.TargetApi;
import android.content.Context;
import android.os.BadParcelableException;
import android.os.Build;
import android.os.DeadObjectException;
import android.os.IBinder;
import android.os.Parcel;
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
import cc.huoyan.receipt.sdk.client.internal.aidl.object.AppUpdateResultParcel;
import cc.huoyan.receipt.sdk.client.internal.aidl.object.BindingResultParcel;
import cc.huoyan.app.aidl.BindDeviceParcel;
import cc.huoyan.receipt.sdk.client.internal.aidl.object.CapabilityParcel;
import cc.huoyan.receipt.sdk.client.internal.aidl.object.CertInfoParcel;
import cc.huoyan.receipt.sdk.client.internal.aidl.object.DetectBoxParcel;
import cc.huoyan.receipt.sdk.client.internal.aidl.object.DetectResultParcel;
import cc.huoyan.receipt.sdk.client.internal.aidl.object.IObjectService;
import cc.huoyan.receipt.sdk.client.internal.aidl.object.ImageRequestParcel;
import cc.huoyan.receipt.sdk.client.internal.aidl.object.ItemClazzImagePageParcel;
import cc.huoyan.receipt.sdk.client.internal.aidl.object.ItemClazzImageParcel;
import cc.huoyan.receipt.sdk.client.internal.aidl.object.ItemClazzListParcel;
import cc.huoyan.receipt.sdk.client.internal.aidl.object.LearnResultParcel;
import cc.huoyan.receipt.sdk.client.internal.aidl.object.LicenseModelParcel;
import cc.huoyan.receipt.sdk.client.internal.aidl.object.LicenseModelsParcel;
import cc.huoyan.receipt.sdk.client.internal.aidl.object.RecognitionItemParcel;
import cc.huoyan.receipt.sdk.client.internal.aidl.object.RecognitionCandidateParcel;
import cc.huoyan.receipt.sdk.client.internal.aidl.object.RecognizeResultParcel;
import cc.huoyan.receipt.sdk.client.internal.aidl.object.StatusSnapshotParcel;

/**
 * 收菜 AIDL 调用。将各 Binder 的类型回执转换为客户端内部共用的结果字段。
 */
@TargetApi(Build.VERSION_CODES.O_MR1)
public final class AidlChannel implements AutoCloseable {
    private final LocalService object;
    private final LocalService face;
    private final String language;

    public AidlChannel(Context context) {
        this(context, "zh");
    }

    public AidlChannel(Context context, String language) {
        this.language = language;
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
        IBinder binder;
        try {
            binder = binding.connect();
        } catch (IllegalStateException failure) {
            if (!"en".equals(language) || !"checkAppUpdate".equals(command)) throw failure;
            throw new SdkException("Unable to connect to the SDK. Check that the SDK is installed and running.",
                    null, false, failure);
        }
        try {
            if (!faceDomain && "bindDevice".equals(command))
                return requestBinding(binder, params);
            if (!faceDomain && "checkAppUpdate".equals(command))
                return requestAppUpdate(binder, params);
            if (!faceDomain && "reportClientAppInfo".equals(command))
                return requestClientAppInfo(binder, params);
            if (!faceDomain && "clearLearnedData".equals(command))
                return requestClearLearnedData(binder);
            if (!faceDomain) {
                switch (command) {
                    case "openScope":
                        return requestLearningManagement(binder, 47, command, params);
                    case "learnMaterialBundle":
                        return requestLearningManagement(binder, 48, command, params);
                    case "learnBundleProgress":
                        return requestLearningManagement(binder, 49, command, params);
                    default:
                        break;
                }
            }
            if (!faceDomain && "configureLanguage".equals(command))
                return requestLanguage(binder);
            if (!faceDomain && ("uploadPhoto".equals(command) || "submitFeedback".equals(command)))
                return requestFeedback(binder, command, params, image);
            return faceDomain ? requestFace(IFaceService.Stub.asInterface(binder), command, params, image)
                    : requestObject(IObjectService.Stub.asInterface(binder), command, params, image);
        } catch (RemoteException | BadParcelableException error) {
            if (error instanceof DeadObjectException) binding.invalidate(binder);
            boolean unknown = isWrite(command);
            String message = unknown ? "SDK AIDL 通信中断，操作结果需核对"
                    : "SDK AIDL 读取失败，请检查服务连接";
            if ("en".equals(language)) message = unknown
                    ? "SDK AIDL communication was interrupted. Verify the operation result."
                    : "SDK AIDL read failed. Please check the service connection.";
            throw new SdkException(message, null, unknown, error);
        }
    }

    /** 沿用识物壳的事务号和回执线序。 */
    private static JsonObject requestLearningManagement(IBinder binder, int transaction,
                                                        String command, JsonObject params)
            throws RemoteException, SdkException {
        boolean scopeSwitch = "openScope".equals(command);
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(IObjectService.DESCRIPTOR);
            if (scopeSwitch) data.writeString(params.get("scope").getAsString());
            if (!binder.transact(IBinder.FIRST_CALL_TRANSACTION + transaction, data, reply, 0))
                throw new SdkException("当前 SDK 不支持 " + command + "，请升级 SDK", 40002, false, null);
            reply.readException();
            JsonObject result = new JsonObject();
            if ("learnBundleProgress".equals(command)) {
                String progress = reply.readString();
                if (progress == null || progress.isEmpty())
                    throw new SdkException("SDK 学习进度回执为空", null, false, null);
                result.addProperty("progress", progress);
                return result;
            }
            if (reply.readInt() == 0) return base(null, command);
            if (!scopeSwitch) return base(BaseResultParcel.CREATOR.createFromParcel(reply), command);
            checkCode(reply.readInt(), reply.readString());
            result.addProperty("scope", reply.readString());
            result.addProperty("existed", reply.readInt() != 0);
            result.addProperty("migrated", reply.readInt() != 0);
            result.addProperty("tookMs", reply.readLong());
            return result;
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    private JsonObject requestClearLearnedData(IBinder binder) throws Exception {
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        boolean sent = false;
        try {
            data.writeInterfaceToken(IObjectService.DESCRIPTOR);
            if (!binder.transact(IBinder.FIRST_CALL_TRANSACTION + 46, data, reply, 0))
                throw new SdkException("当前 SDK 不支持学习数据清理，请升级 SDK", 40002, false, null);
            sent = true;
            reply.readException();
            if (reply.readInt() == 0)
                throw new SdkException("SDK 学习数据清理回执为空，请核对实际结果", null, true, null);
            int code = reply.readInt();
            String reason = reply.readString();
            boolean complete = reply.readInt() != 0;
            if (code != 0) throw new SdkException("SDK " + code + "：" + reason, code, false, null);
            JsonObject result = new JsonObject();
            result.addProperty("complete", complete);
            return result;
        } catch (SdkException failure) {
            throw failure;
        } catch (RuntimeException failure) {
            throw new SdkException("SDK 学习数据清理回执无法读取，请核对实际结果", null, sent, failure);
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    /**
     * 绑定复用 SDK 已发布的第 18 号偏移，不在客户端旧 AIDL 接口中插入或重排方法。
     */
    private JsonObject requestBinding(IBinder binder, JsonObject params) throws Exception {
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        boolean sent = false;
        try {
            data.writeInterfaceToken(IObjectService.DESCRIPTOR);
            data.writeInt(1);
            new BindDeviceParcel(params.get("account_id").getAsLong(), params.get("shop_id").getAsString(),
                    params.has("shop_name") ? params.get("shop_name").getAsString() : null,
                    params.has("shop_no") ? params.get("shop_no").getAsString() : null).writeToParcel(data, 0);
            if (!binder.transact(IBinder.FIRST_CALL_TRANSACTION + 18, data, reply, 0))
                throw new SdkException("当前 SDK 不支持设备绑定，请先升级 SDK", null, false, null);
            sent = true;
            reply.readException();
            if (reply.readInt() == 0)
                throw new SdkException("SDK 绑定回执为空，请核对实际绑定结果", null, true, null);
            return BindingResultParcel.read(reply);
        } catch (RuntimeException invalid) {
            // 手工解码发生运行时异常也不能把已发送绑定判成未执行。
            throw new SdkException("SDK 绑定回执无法读取，请核对实际绑定结果", null, sent, invalid);
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    /**
     * 初始化前配置 SDK 自身界面语言；旧 SDK 中文仍兼容，英文不得静默忽略。
     */
    private JsonObject requestLanguage(IBinder binder) throws Exception {
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(IObjectService.DESCRIPTOR);
            data.writeString(language);
            if (!binder.transact(IBinder.FIRST_CALL_TRANSACTION + 44, data, reply, 0)) {
                if ("zh".equals(language)) return new JsonObject();
                throw new SdkException("This SDK does not support language configuration. Please upgrade the SDK.",
                        null, false, null);
            }
            reply.readException();
            BaseResultParcel result = reply.readInt() == 0 ? null : BaseResultParcel.CREATOR.createFromParcel(reply);
            return base(result, "configureLanguage");
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    /** SDK 壳尾追加第 45 号事务；旧壳拒绝时保留明确的“不支持”语义。 */
    private JsonObject requestClientAppInfo(IBinder binder, JsonObject params) throws Exception {
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(IObjectService.DESCRIPTOR);
            data.writeString(params.get("app_package").getAsString());
            data.writeString(params.get("app_name").getAsString());
            data.writeString(params.get("app_version").getAsString());
            data.writeString(params.has("sn") && !params.get("sn").isJsonNull()
                    ? params.get("sn").getAsString() : null);
            if (!binder.transact(IBinder.FIRST_CALL_TRANSACTION + 45, data, reply, 0))
                throw unsupportedClientInfo();
            reply.readException();
            if (reply.readInt() == 0) throw unsupportedClientInfo();
            BaseResultParcel result = BaseResultParcel.CREATOR.createFromParcel(reply);
            checkCode(result.getCode(), result.getReason());
            return new JsonObject();
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    private SdkException unsupportedClientInfo() {
        return new SdkException("当前 SDK 不支持客户端信息上报", 40002, false, null);
    }

    /**
     * 旧版 AIDL 生成器忽略 transact=false；新增只读方法显式检测，不能把空 Parcel 当成无更新。
     */
    private JsonObject requestAppUpdate(IBinder binder, JsonObject params) throws Exception {
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(IObjectService.DESCRIPTOR);
            data.writeString(params.get("app_channel").getAsString());
            data.writeInt(params.get("version_code").getAsInt());
            boolean english = "en".equals(language);
            if (english) data.writeString(language);
            // 中文保留原事务；英文只调用尾追加方法，禁止改变其他 App 的全局语言。
            if (!binder.transact(IBinder.FIRST_CALL_TRANSACTION + (english ? 43 : 42), data, reply, 0))
                throw new SdkException(english
                        ? "This SDK does not support localized app update queries. Please upgrade the SDK."
                        : "当前 SDK 不支持应用更新查询，请先升级 SDK", null, false, null);
            reply.readException();
            AppUpdateResultParcel update = reply.readInt() == 0 ? null
                    : AppUpdateResultParcel.CREATOR.createFromParcel(reply);
            if (update == null) throw new SdkException(english ? "The SDK update response is empty."
                    : "SDK AIDL 回执为空：checkAppUpdate", null, false, null);
            if (update.getCode() != 0) throw new SdkException("SDK " + update.getCode()
                    + (english ? ": " : "：") + (update.getReason() == null ? "" : update.getReason()),
                    update.getCode(), update.getCode() == 40009, null);
            try {
                com.google.gson.JsonElement payload = com.google.gson.JsonParser.parseString(update.getDataJson());
                if (!payload.isJsonObject()) throw new IllegalStateException("更新载荷必须为对象");
                return payload.getAsJsonObject();
            } catch (RuntimeException invalid) {
                throw new SdkException(english ? "Invalid SDK update response. Please retry."
                        : "SDK 更新回执载荷无效", null, false, invalid);
            }
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    /**
     * 复用识物 SDK 已发布的反馈与图片上传事务及其 Parcel 格式。
     */
    private static JsonObject requestFeedback(IBinder binder, String command, JsonObject params, byte[] image)
            throws Exception {
        boolean upload = "uploadPhoto".equals(command);
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        boolean sent = false;
        try (SharedMemory memory = upload ? copyFrame(image) : null) {
            data.writeInterfaceToken(IObjectService.DESCRIPTOR);
            data.writeInt(1);
            if (upload) new ImageRequestParcel(memory, image.length).writeToParcel(data, 0);
            else FeedbackWire.write(data, params);
            if (!binder.transact(IBinder.FIRST_CALL_TRANSACTION + (upload ? 15 : 14), data, reply, 0))
                throw new SdkException("当前 SDK 不支持识别反馈，请先升级 SDK", null, false, null);
            sent = true;
            reply.readException();
            if (reply.readInt() == 0) return base(null, command);
            if (!upload) return base(BaseResultParcel.CREATOR.createFromParcel(reply), command);
            checkCode(reply.readInt(), reply.readString());
            JsonObject result = new JsonObject();
            result.addProperty("photo_file_url", reply.readString());
            return result;
        } catch (RuntimeException invalid) {
            throw new SdkException("SDK 反馈请求或回执无效：" + command, null, sent, invalid);
        } finally {
            reply.recycle();
            data.recycle();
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
            case "getCertInfo":
                CertInfoParcel certificate = requireReply(service.getCertInfo(), command);
                checkCode(certificate.getCode(), certificate.getReason());
                JsonObject details = new JsonObject();
                details.addProperty("activated_at", certificate.getActivatedAt());
                details.addProperty("expires_at", certificate.getExpiresAt());
                details.addProperty("license_type", certificate.getLicenseType());
                details.addProperty("sdk_version", certificate.getSdkVersionName());
                details.addProperty("activation_serial", certificate.getActivationSerial());
                return details;
            case "init":
                return base(service.init(params.has("app_version")
                        ? params.get("app_version").getAsString() : null), command);
            case "queryLicenseModels":
                return models(requireReply(service.queryLicenseModels(
                        params.get("activation_code").getAsString()), command));
            case "activate":
                return base(service.activate(params.get("activation_code").getAsString(),
                        params.get("model_code").getAsString()), command);
            case "detect":
                try (SharedMemory memory = copyFrame(image)) {
                    return detection(requireReply(service.detect(
                            objectFrame(memory, image.length, params)), command));
                }
            case "recognize":
                try (SharedMemory memory = copyFrame(image)) {
                    return recognition(requireReply(service.recognize(
                            objectFrame(memory, image.length, params), 0), command));
                }
            case "itemLearn":
            case "importLearn":
                try (SharedMemory memory = copyFrame(image)) {
                    ImageRequestParcel frame = objectFrame(memory, image.length, params);
                    String clazz = params.get("clazz").getAsString();
                    LearnResultParcel result = requireReply("importLearn".equals(command)
                            ? service.importLearn(frame, clazz) : service.itemLearn(frame, clazz), command);
                    checkCode(result.getCode(), result.getReason());
                    return uid(result.getUid());
                }
            case "itemForget":
                return base(service.itemForget(params.get("clazz").getAsString()), command);
            case "itemForgetByUid":
                return base(service.itemForgetByUid(params.get("uid").getAsLong()), command);
            case "getItemClazzList":
                return learningCounts(requireReply(service.getItemClazzList(
                        params.get("page").getAsInt(), params.get("size").getAsInt()), command));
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
            item.addProperty("distance", recognition.getDistance());
            item.addProperty("rank", recognition.getRank());
            item.addProperty("square", recognition.getSquare());
            JsonArray candidates = new JsonArray();
            for (RecognitionCandidateParcel candidate : recognition.getCandidates()) {
                JsonObject alternative = new JsonObject();
                alternative.addProperty("clazz", candidate.getClazz());
                alternative.addProperty("distance", candidate.getDistance());
                alternative.addProperty("rank", candidate.getRank());
                alternative.addProperty("square", candidate.getSquare());
                candidates.add(alternative);
            }
            item.add("cand", candidates);
            items.add(item);
        }
        JsonObject data = new JsonObject();
        data.add("items", items);
        return data;
    }

    private static JsonObject learningCounts(ItemClazzListParcel result) throws SdkException {
        checkCode(result.code, result.reason);
        JsonArray codes = new JsonArray();
        JsonArray counts = new JsonArray();
        for (int i = 0; i < result.clazz.length; i++) {
            codes.add(result.clazz[i]);
            counts.add(result.uidCount[i]);
        }
        JsonObject data = new JsonObject();
        data.addProperty("total", result.total);
        data.addProperty("current", result.current);
        data.addProperty("size", result.size);
        data.addProperty("pages", result.pages);
        data.add("clazz", codes);
        data.add("uid_count", counts);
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

    private static ImageRequestParcel objectFrame(SharedMemory memory, int size, JsonObject params) {
        if ("rgb".equals(WsChannel.text(params, "format")))
            return new ImageRequestParcel(memory, size, params.get("width").getAsInt(),
                    params.get("height").getAsInt());
        return new ImageRequestParcel(memory, size);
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
        if (result == null)
            throw new SdkException("SDK AIDL 回执为空：" + command, null, isWrite(command), null);
        return result;
    }

    private static void checkCode(int code, String reason) throws SdkException {
        if (code != 0)
            throw new SdkException("SDK " + code + "：" + (reason == null ? "" : reason), code,
                    code == 40009, null);
    }

    private static boolean isWrite(String command) {
        switch (command) {
            case "init":
            case "configureLanguage":
            case "bindDevice":
            case "clearLearnedData":
            case "openScope":
            case "learnMaterialBundle":
            case "uploadPhoto":
            case "submitFeedback":
            case "activate":
            case "itemLearn":
            case "importLearn":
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
