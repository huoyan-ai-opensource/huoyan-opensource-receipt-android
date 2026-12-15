package cc.huoyan.receipt.sdk.client;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Looper;
import android.os.SystemClock;

import com.google.gson.*;

import cc.huoyan.receipt.sdk.client.internal.AidlChannel;
import cc.huoyan.receipt.sdk.client.internal.FeedbackWire;
import cc.huoyan.receipt.sdk.client.internal.WsChannel;
import cc.huoyan.receipt.sdk.client.internal.SdkMessages;
import cc.huoyan.receipt.sdk.client.internal.BundledAccount;

import java.util.concurrent.TimeUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 收菜 SDK 的单一业务入口。业务方法在后台调用，同一实例的整次高层请求串行执行。
 * 不持有 Activity、不操作 UI；宿主负责把结果投递给仍在前台的页面。不会自动重发写请求。
 */
public final class HuoyanReceiptClient implements AutoCloseable {
    public static final int MAX_FEEDBACK_PHOTO_BYTES = 32 * 1024 * 1024;
    private static final int MAX_IMAGE_DIMENSION = 4096;
    private static final long MAX_RGB_PIXELS = 8L * 1024 * 1024;
    private static final long CLIENT_INFO_INTERVAL_MS = TimeUnit.MINUTES.toMillis(3);
    private final Context context;
    private final AidlChannel aidl;
    private final WsChannel websocket;
    private final Domain object;
    private final Domain face;
    private final String language;
    private final SdkMessages messages;
    private final boolean processOwned;
    private volatile boolean closed;
    private Object clientInfoConnection;
    private long nextClientInfoAt;

    /**
     * 连接已运行的 WS 服务，不自动启动本机 SDK，适合远端或独立协议测试。
     */
    public HuoyanReceiptClient(SdkConfig config) {
        this(null, config);
    }

    /**
     * 按配置选择 AIDL 或 WS。选择 AIDL 时须传入 Application Context。
     */
    public HuoyanReceiptClient(Context context, SdkConfig config) {
        this(context, config, false);
    }

    static HuoyanReceiptClient processOwned(Context context, SdkConfig config) {
        return new HuoyanReceiptClient(context, config, true);
    }

    private HuoyanReceiptClient(Context context, SdkConfig config, boolean processOwned) {
        if (config == null) throw new IllegalArgumentException("SDK 配置不能为空");
        this.processOwned = processOwned;
        language = config.getLanguage();
        messages = new SdkMessages(language);
        this.context = context == null ? null : context.getApplicationContext();
        if (config.isAidl() && this.context == null)
            throw argument("AIDL 连接需要 Application Context");
        aidl = config.isAidl() ? new AidlChannel(this.context, language) : null;
        websocket = config.isAidl() ? null : new WsChannel(config.getEndpoint(), language,
                config.usesWsJpeg(), config.isWsImageSendingEnabled());
        object = new Domain(false);
        face = config.isAidl() ? new Domain(true) : object;
    }

    /**
     * 通过所选连接读取物料及人脸状态和能力。
     */
    public synchronized SdkSnapshot inspect() throws Exception {
        requireWorker();
        SdkSnapshot.Domain snapshot = object.inspect();
        return new SdkSnapshot(snapshot, face == object ? snapshot : face.inspect());
    }

    /** 后台同步清理 SDK 物料与人脸学习数据，返回即表示两域清理和校验已完成。 */
    public synchronized SdkLearnedDataClearResult clearLearnedData() throws SdkException {
        requireWorker();
        if (Looper.getMainLooper() != null && Looper.myLooper() == Looper.getMainLooper())
            throw state("SDK 操作必须在后台线程调用");
        JsonObject result;
        try {
            result = object.call("clearLearnedData", new JsonObject(), null);
        } catch (SdkException failure) {
            throw failure;
        } catch (Exception failure) {
            throw new SdkException("SDK 学习数据清理失败，操作结果需核对", null, true, failure);
        }
        boolean complete = Boolean.TRUE.equals(bool(result, "complete"));
        if (!complete)
            throw new SdkException("SDK 学习数据清理未完整完成", null, true, null);
        return new SdkLearnedDataClearResult(true);
    }

    /**
     * 只读公共授权详情，不初始化、不激活，也不切换当前配置的 AIDL/WS 通道。
     */
    public synchronized SdkCertificateInfo certificateInfo() throws Exception {
        requireWorker();
        try {
            return SdkCertificateInfo.parse(object.call("getCertInfo", new JsonObject(), null));
        } catch (IllegalStateException invalid) {
            throw state(invalid.getMessage(), invalid);
        }
    }

    /**
     * 由 SDK 使用设备签名查询指定应用的更新；不初始化、不下载、不触发 SDK 自更新。
     */
    public synchronized SdkAppUpdateInfo checkAppUpdate(String appChannel, int versionCode) throws Exception {
        requireWorker();
        try {
            SdkAppUpdateInfo.validateRequest(appChannel, versionCode);
        } catch (IllegalArgumentException invalid) {
            if (!"en".equals(language)) throw invalid;
            throw argument(versionCode < 1 ? "The app version code must be a positive integer"
                    : "The app channel must contain 1 to 50 lowercase letters, digits or underscores and start with a letter", invalid);
        }
        JsonObject params = new JsonObject();
        params.addProperty("app_channel", appChannel);
        params.addProperty("version_code", versionCode);
        try {
            return SdkAppUpdateInfo.parse(object.call("checkAppUpdate", params, null), appChannel, versionCode);
        } catch (SdkException failure) {
            // 只读查询也不自动重发；旧 SDK 的明确“不支持”错误保留给调用方。
            if (!failure.isResultUnknown()) throw failure;
            throw new SdkException("en".equals(language)
                    ? "The SDK update query did not return a result. Please check again later."
                    : "SDK 应用更新查询未取得结果，请稍后重新查询", failure.getCode(), false, failure);
        } catch (IllegalStateException invalid) {
            throw new SdkException("en".equals(language) ? "Invalid SDK update response. Please retry."
                    : invalid.getMessage(), null, false, invalid);
        }
    }

    /**
     * 将外部门店或账号唯一标识绑定至发行 JAR 内置客户账号；不初始化、不激活、不自动重发。
     * 默认发行包未配置账号时在发送前失败，调用方不能通过此方法覆盖 accountId。
     */
    /**
     * 切换账套分区：把「ERP 地址 + bs_id」算出的分区键交给 SDK 壳，
     * 壳把物料库与人脸库切到该账套自己的目录（不清数据、不重学）。
     */
    public synchronized SdkScopeSwitch openScope(String scope) throws Exception {
        requireWorker();
        if (scope == null || !scope.matches("[a-z0-9-]{1,64}"))
            throw state("账套分区标识必须是 1~64 位小写字母、数字或连字符");
        JsonObject params = new JsonObject();
        params.addProperty("scope", scope);
        JsonObject result = object.call("openScope", params, null);
        if (!result.has("scope") || !result.get("scope").isJsonPrimitive()
                || !scope.equals(result.get("scope").getAsString()))
            throw new SdkException("SDK 分区切换回执与请求不一致，需核对结果", null, true, null);
        long tookMs = result.has("tookMs") && !result.get("tookMs").isJsonNull()
                ? result.get("tookMs").getAsLong() : 0L;
        return new SdkScopeSwitch(scope,
                Boolean.TRUE.equals(bool(result, "existed")),
                Boolean.TRUE.equals(bool(result, "migrated")), tookMs);
    }

    public synchronized SdkBindingResult bindDevice(String shopId) throws Exception {
        return bindDevice(shopId, null, null);
    }

    /**
     * 显式绑定一次并返回 SDK 真实回执；外部 shopId 原字符串保留，门店名称和编号均可选。
     * 非零 code 不能视为成功；结果未知或云端已完成而本地保存失败时须核对，不自动重放。
     */
    public synchronized SdkBindingResult bindDevice(String shopId, String shopName, String shopNo) throws Exception {
        return bind(0L, shopId, shopName, shopNo);
    }

    /**
     * 用调用方显式传入的客户账号绑定：账号来自宿主登录结果（如 ERP 登录返回的 accountId），
     * 不再依赖 JAR 内 {@code raw/config} 的固定账号，便于一个通用 JAR 服务多客户/多账套。
     *
     * <p>{@code accountId} 必须为正整数；其余语义与三参重载一致——非零 code 不算成功，
     * 结果未知不自动重放。</p>
     */
    public synchronized SdkBindingResult bindDevice(long accountId, String shopId, String shopName,
            String shopNo) throws Exception {
        if (accountId <= 0) throw argument("客户账号 ID 必须为正整数");
        return bind(accountId, shopId, shopName, shopNo);
    }

    private SdkBindingResult bind(long accountId, String shopId, String shopName, String shopNo)
            throws Exception {
        requireWorker();
        if (shopId == null || shopId.trim().isEmpty()) throw argument("外部门店或账号标识不能为空");
        if (accountId <= 0) accountId = BundledAccount.getAccountId();
        JsonObject params = new JsonObject();
        params.addProperty("account_id", accountId);
        params.addProperty("shop_id", shopId);
        if (shopName != null) params.addProperty("shop_name", shopName);
        if (shopNo != null) params.addProperty("shop_no", shopNo);
        JsonObject result = object.call("bindDevice", params, null);
        try {
            return SdkBindingResult.parse(result);
        } catch (RuntimeException invalid) {
            // 已取得通道回执但内容损坏时不能认定写入未发生。
            throw messages.failure(new SdkException("SDK 绑定回执无效，请核对绑定结果后再操作",
                    null, true, invalid));
        }
    }

    /**
     * 只读连接检查。AIDL 按需绑定；WS 连接配置的地址。
     */
    public synchronized SdkConnectionResult connect() throws Exception {
        requireWorker();
        SdkConnectionResult connected = object.checkConnection();
        if (face == object) return connected;
        return new SdkConnectionResult(connected.objectConnected, face.checkConnection().faceConnected);
    }

    /**
     * 后台连接维护时调用。每个连接首次上报，之后最多每三分钟更新一次；
     * SDK 将资料保存在本机，现有心跳仅使用其中的版本号。
     */
    public synchronized void reportClientAppInfoIfDue() throws Exception {
        requireWorker();
        if (context == null) throw state("上报客户端信息需要 Android Context");
        Object connection = aidl == null ? websocket.connect() : aidl.connectObject();
        long now = SystemClock.elapsedRealtime();
        if (connection.equals(clientInfoConnection) && now < nextClientInfoAt) return;
        clientInfoConnection = connection;
        nextClientInfoAt = now + CLIENT_INFO_INTERVAL_MS;

        PackageManager manager = context.getPackageManager();
        CharSequence label = manager.getApplicationLabel(context.getApplicationInfo());
        String appName = label == null ? "" : label.toString().trim();
        if (appName.isEmpty()) appName = context.getPackageName();
        String appVersion = hostVersion();
        if (appVersion == null) throw state("无法读取宿主 APK 版本");
        JsonObject params = new JsonObject();
        params.addProperty("app_package", context.getPackageName());
        params.addProperty("app_name", appName);
        params.addProperty("app_version", appVersion);
        String serial = deviceSerial();
        if (serial != null) params.addProperty("sn", serial);
        try {
            object.call("reportClientAppInfo", params, null);
        } catch (SdkException failure) {
            if (!Integer.valueOf(40002).equals(failure.getCode())) throw failure;
            // 旧 SDK 在同一连接上只探测一次，重连后重新确认能力。
            nextClientInfoAt = Long.MAX_VALUE;
        }
    }

    /**
     * 共用一次初始化；code=0 不代表已激活，须继续读取 inspect 的 modelReady。
     */
    public synchronized void initialize() throws Exception {
        requireWorker();
        object.initialize();
    }

    /**
     * 兼容领域参数；两个领域共用公共初始化。
     */
    public synchronized void initialize(SdkDomain domain) throws Exception {
        requireWorker();
        domain(domain).initialize();
    }

    /**
     * 按指定领域查询激活码实际可用的模型；不激活、不替用户选择模型。
     */
    public synchronized java.util.List<SdkLicenseModel> queryLicenseModels(SdkDomain domain, String activationCode) throws Exception {
        requireWorker();
        Domain target = domain(domain);
        String code = requiredText(activationCode, "激活码");
        target.initialize();
        JsonObject params = new JsonObject();
        params.addProperty("activation_code", code);
        JsonArray models = array(target.call("queryLicenseModels", params, null), "models");
        java.util.List<SdkLicenseModel> result = new java.util.ArrayList<>();
        java.util.Set<String> codes = new java.util.HashSet<>();
        for (JsonElement entry : models) {
            if (!entry.isJsonObject()) throw state("SDK 模型列表格式不完整");
            JsonObject model = entry.getAsJsonObject();
            String modelCode = requiredText(WsChannel.text(model, "model_code"), "模型编码");
            if (!codes.add(modelCode)) throw state("SDK 模型列表含重复编码");
            String name = WsChannel.text(model, "model_name");
            result.add(new SdkLicenseModel(modelCode, name.isEmpty() ? modelCode : name,
                    WsChannel.text(model, "chip")));
        }
        return java.util.Collections.unmodifiableList(result);
    }

    /**
     * 显式提交一次指定领域的激活；超时后由调用方核对，不自动重放写请求。
     */
    public synchronized void activate(SdkDomain domain, String activationCode, String modelCode) throws Exception {
        requireWorker();
        Domain target = domain(domain);
        JsonObject params = new JsonObject();
        params.addProperty("activation_code", requiredText(activationCode, "激活码"));
        params.addProperty("model_code", requiredText(modelCode, "模型编码"));
        target.initialize();
        target.call("activate", params, null);
    }

    /**
     * 兼容业务领域选择，公共授权始终提交到同一 Core。
     */
    private Domain domain(SdkDomain domain) {
        if (domain == null) throw argument("SDK 领域不能为空");
        return object;
    }

    private String requiredText(String value, String label) {
        if (value == null || value.trim().isEmpty())
            throw argument(label + "不能为空");
        return value.trim();
    }

    /**
     * JPEG 识别单件物料，返回原始 clazz 字符串；多物料或空结果由宿主人工确认。
     */
    public synchronized String recognize(byte[] jpeg) throws Exception {
        JsonObject item = recognitionItem(jpeg);
        String clazz = WsChannel.text(item, "clazz");
        validateClazz(clazz);
        return clazz;
    }

    /**
     * 识别已转正的紧凑 RGB888，不编码 JPEG；返回单框主分类。
     */
    public synchronized String recognizeRgb(byte[] rgb, int width, int height) throws Exception {
        JsonObject item = recognitionRgbItem(rgb, width, height);
        String clazz = WsChannel.text(item, "clazz");
        validateClazz(clazz);
        return clazz;
    }

    /**
     * 只调用一次 SDK，返回单框主结果和同框候选；主结果始终在首位，后续顺序与重复原样保留。
     * 多个真实检测框仍拒绝，不能把候选列表当成多个物料；旧 SDK 无 cand 时返回一条主结果。
     */
    public synchronized java.util.List<SdkRecognitionCandidate> recognizeCandidates(byte[] jpeg) throws Exception {
        return recognitionCandidates(recognitionItem(jpeg));
    }

    /**
     * RGB888 单框识别；候选排序和重复样本证据与 JPEG 入口一致。
     */
    public synchronized java.util.List<SdkRecognitionCandidate> recognizeCandidatesRgb(
            byte[] rgb, int width, int height) throws Exception {
        return recognitionCandidates(recognitionRgbItem(rgb, width, height));
    }

    private java.util.List<SdkRecognitionCandidate> recognitionCandidates(JsonObject item) {
        java.util.List<SdkRecognitionCandidate> candidates = new java.util.ArrayList<>();
        candidates.add(recognitionCandidate(item));
        JsonElement alternatives = item.get("cand");
        if (alternatives != null && !alternatives.isJsonNull()) {
            if (!alternatives.isJsonArray()) throw state("SDK 同框候选列表无效");
            for (JsonElement entry : alternatives.getAsJsonArray()) {
                if (!entry.isJsonObject()) throw state("SDK 同框候选条目无效");
                candidates.add(recognitionCandidate(entry.getAsJsonObject()));
            }
        }
        return java.util.Collections.unmodifiableList(candidates);
    }

    private JsonObject recognitionItem(byte[] jpeg) throws Exception {
        return recognitionItem(jpeg, jpegParams());
    }

    private JsonObject recognitionRgbItem(byte[] rgb, int width, int height) throws Exception {
        requireWorker();
        requireMaterialRgbFrame(rgb, width, height);
        return recognitionItem(rgb, rgbParams(width, height));
    }

    private JsonObject recognitionItem(byte[] image, JsonObject params) throws Exception {
        requireWorker();
        validateImage(image);
        object.prepare("recognize");
        JsonObject result = object.call("recognize", params, image);
        JsonArray items = array(result, "items");
        if (items.size() != 1) throw state(items.size() == 0
                ? "未识别到物料，请人工确认" : "检测到多件物料，请分开称重并人工确认");
        if (!items.get(0).isJsonObject()) throw state("SDK 识别结果条目无效");
        return items.get(0).getAsJsonObject();
    }

    private SdkRecognitionCandidate recognitionCandidate(JsonObject item) {
        String code = WsChannel.text(item, "clazz");
        validateClazz(code);
        return new SdkRecognitionCandidate(code, recognitionScore(item, "distance"),
                recognitionScore(item, "rank"), recognitionScore(item, "square"));
    }

    private double recognitionScore(JsonObject item, String field) {
        JsonElement value = item.get(field);
        if (value == null || value.isJsonNull()) return Double.NaN;
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber())
            throw state("SDK 候选分数字段无效：" + field);
        double number = value.getAsDouble();
        if (!Double.isFinite(number)) throw state("SDK 候选分数必须为有限数值：" + field);
        return number;
    }

    /**
     * 学习 JPEG 样本并返回正数 UID；超时或断线可能已经执行，须核对后再提交。
     */
    public synchronized long learn(String clazz, byte[] jpeg) throws Exception {
        return learnImage("itemLearn", clazz, jpeg, jpegParams());
    }

    /** 从业务平台导入已下载的 JPEG，只保存 SDK 本地样本。 */
    public synchronized long importLearn(String clazz, byte[] jpeg) throws Exception {
        return learnImage("importLearn", clazz, jpeg, jpegParams());
    }

    /**
     * 学习同帧小图的 RGB888；写入未知时不自动重发，UID 契约保持不变。
     */
    public synchronized long learnRgb(String clazz, byte[] rgb, int width, int height) throws Exception {
        requireWorker();
        requireMaterialRgbFrame(rgb, width, height);
        return learnImage("itemLearn", clazz, rgb, rgbParams(width, height));
    }

    /**
     * 后台上传识别原图 JPEG，返回平台确认的图片 URL。传输最多 32 MiB，压缩策略由 SDK 决定。
     */
    public synchronized String uploadFeedbackPhoto(byte[] jpeg) throws Exception {
        requireWorker();
        if (jpeg == null || jpeg.length < 3 || jpeg.length > MAX_FEEDBACK_PHOTO_BYTES
                || jpeg[0] != (byte) 0xff || jpeg[1] != (byte) 0xd8 || jpeg[2] != (byte) 0xff)
            throw argument("反馈原图须为不超过 32 MiB 的 JPEG");
        object.initialize();
        String url = WsChannel.text(object.call("uploadPhoto", jpegParams(), jpeg), "photo_file_url");
        if (!FeedbackWire.validPhotoUrl(url))
            throw messages.failure(new SdkException("SDK 反馈图片上传未返回有效地址", null, true, null));
        return url;
    }

    /**
     * 后台提交一张原图的反馈目标。requestId 表示本次识别事件，结果未知时保持原标识且不自动重发。
     * 目标使用识物协议的 item_type、detect、result 及原图像素检测框。
     */
    public synchronized void submitFeedback(String requestId, String photoUrl, JsonArray items) throws Exception {
        requireWorker();
        JsonObject params = FeedbackWire.params(requestId, photoUrl, items);
        object.initialize();
        object.call("submitFeedback", params, null);
    }

    private long learnImage(String command, String clazz, byte[] image, JsonObject params) throws Exception {
        requireWorker();
        validateClazz(clazz);
        validateImage(image);
        object.prepare("item_learn");
        params.addProperty("clazz", clazz);
        JsonObject result = object.call(command, params, image);
        try {
            String text = WsChannel.text(result, "uid");
            if (!text.matches("[0-9]+")) throw new IllegalArgumentException();
            long uid = Long.parseLong(text);
            if (uid > 0) return uid;
        } catch (RuntimeException ignored) { /* 不把缺失、零、负值或溢出 UID 当成学习成功。 */ }
        throw messages.failure(new SdkException("SDK 未返回有效样本编号，请核对学习结果后再操作", null, true, null));
    }

    /**
     * 检测冻结凭证的 RGB888；只有恰好一张有效人脸时正常返回，失败不允许人工跳过。
     */
    public synchronized void detectSingleFace(byte[] rgb, int width, int height) throws Exception {
        detectSingleFaceBounds(rgb, width, height);
    }

    /**
     * 返回已校验的单人脸归一化框 x、y、w、h，边缘跨界时仅返回画内部分。
     */
    public synchronized float[] detectSingleFaceBounds(byte[] rgb, int width, int height) throws Exception {
        requireWorker();
        requireRgbFrame(rgb, width, height);
        return requireSingleFaceBounds(detectFaceImage(rgb, rgbParams(width, height)));
    }

    /** 返回人脸检测得到的全部有效归一化框，仅供预览同时展示多人脸。 */
    public synchronized List<float[]> detectFaceBounds(byte[] rgb, int width, int height) throws Exception {
        requireWorker();
        requireRgbFrame(rgb, width, height);
        return detectFaceImage(rgb, rgbParams(width, height));
    }

    /** 在 WS 上检测已编码的 JPEG，相机无需先转换为 RGB888。 */
    public synchronized float[] detectSingleFaceBoundsJpeg(byte[] jpeg) throws Exception {
        requireWorker();
        requireWsJpeg(jpeg);
        return requireSingleFaceBounds(detectFaceImage(jpeg, jpegParams()));
    }

    /** WS 预览返回 JPEG 帧中的全部有效人脸框。 */
    public synchronized List<float[]> detectFaceBoundsJpeg(byte[] jpeg) throws Exception {
        requireWorker();
        requireWsJpeg(jpeg);
        return detectFaceImage(jpeg, jpegParams());
    }

    private List<float[]> detectFaceImage(byte[] image, JsonObject params) throws Exception {
        face.prepare("detect_face");
        params.addProperty("max_faces", 8);
        JsonArray faces = array(face.call("detectFace", params, image), "faces");
        List<float[]> result = new ArrayList<>(faces.size());
        for (JsonElement entry : faces) {
            if (!entry.isJsonObject()) throw state("SDK 人脸结果不完整");
            JsonObject face = entry.getAsJsonObject();
            double x = normalizedFaceValue(face, "x");
            double y = normalizedFaceValue(face, "y");
            double boxWidth = normalizedFaceValue(face, "w");
            double boxHeight = normalizedFaceValue(face, "h");
            normalizedFaceValue(face, "score");
            if (boxWidth <= 0 || boxHeight <= 0) throw state("SDK 人脸坐标无效");

            // AIDL 和 WS 都保留 SDK 原始归一化框，框的右边或下边可能超出画面。
            float left = (float) x;
            float top = (float) y;
            float visibleWidth = Math.min((float) boxWidth, 1f - left);
            float visibleHeight = Math.min((float) boxHeight, 1f - top);
            if (visibleWidth <= 0 || visibleHeight <= 0) throw state("SDK 人脸框超出照片范围");
            result.add(new float[]{left, top, visibleWidth, visibleHeight});
        }
        return result;
    }

    private float[] requireSingleFaceBounds(List<float[]> faces) {
        if (faces.size() != 1) throw state(faces.isEmpty()
                ? "未检测到人脸，请重新拍照" : "检测到多张人脸，请仅保留收菜人员");
        return faces.get(0);
    }

    private double normalizedFaceValue(JsonObject result, String key) {
        JsonElement field = result.get(key);
        if (field == null || !field.isJsonPrimitive() || !field.getAsJsonPrimitive().isNumber())
            throw state("SDK 人脸结果不完整");
        double value = field.getAsDouble();
        if (!Double.isFinite(value) || value < 0 || value > 1)
            throw state("SDK 人脸坐标无效");
        return value;
    }

    /**
     * 分页读取本分区 VDB 的已学类别和样本数，不逐个查询图片。调用方应在各页之间让出客户端。
     */
    public synchronized SdkLearningCountPage learningCounts(int page, int size) throws Exception {
        requireWorker();
        if (page < 1 || size < 1 || size > 100) throw argument("样本分页参数无效");
        object.prepare("item_query");
        JsonObject params = new JsonObject();
        params.addProperty("page", page);
        params.addProperty("size", size);
        JsonObject data = object.call("getItemClazzList", params, null);
        long total = positiveInteger(data, "total", true);
        long pages = positiveInteger(data, "pages", true);
        JsonArray codes = array(data, "clazz"), values = array(data, "uid_count");
        long expected = Math.min(size, Math.max(0L, total - (page - 1L) * size));
        if (positiveInteger(data, "current", false) != page || positiveInteger(data, "size", false) != size
                || pages > Integer.MAX_VALUE || pages != (total == 0 ? 0 : 1 + (total - 1) / size)
                || codes.size() != expected || values.size() != expected)
            throw state("SDK 样本分页信息无效");
        Map<String, Long> counts = new LinkedHashMap<>();
        for (int i = 0; i < codes.size(); i++) {
            JsonElement key = codes.get(i), value = values.get(i);
            if (!key.isJsonPrimitive() || !key.getAsJsonPrimitive().isString()
                    || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()
                    || !value.getAsString().matches("[0-9]{1,19}"))
                throw state("SDK 样本格式无效");
            String code = key.getAsString();
            validateClazz(code);
            if (counts.put(code, Long.parseLong(value.getAsString())) != null)
                throw state("SDK 样本格式无效");
        }
        return new SdkLearningCountPage(total, page, size, (int) pages, counts);
    }

    /**
     * 读取实际 SDK 样本，页码从 1 开始。
     */
    public synchronized SdkLearningPage learningImages(String clazz, int page, int size) throws Exception {
        requireWorker();
        validateClazz(clazz);
        if (page < 1 || size < 1 || size > 100)
            throw argument("样本分页参数无效");
        object.prepare("item_query");
        JsonObject params = new JsonObject();
        params.addProperty("clazz", clazz);
        params.addProperty("page", page);
        params.addProperty("size", size);
        JsonObject data = object.call("getItemClazzImages", params, null);
        long total = positiveInteger(data, "total", true);
        int current = Math.toIntExact(positiveInteger(data, "current", false));
        int pages = Math.toIntExact(positiveInteger(data, "pages", true));
        if (current != page) throw state("SDK 样本页码不一致");
        java.util.List<SdkLearningPage.Image> images = new java.util.ArrayList<>();
        java.util.Set<Long> seen = new java.util.HashSet<>();
        for (JsonElement entry : array(data, "items")) {
            JsonObject image = entry.getAsJsonObject();
            long uid = positiveInteger(image, "uid", false);
            Boolean available = bool(image, "image_available");
            String url = WsChannel.text(image, "image_url");
            if (!seen.add(uid) || available == null)
                throw state("SDK 样本格式无效");
            if (available) {
                java.net.URI address = java.net.URI.create(url);
                if (!("http".equalsIgnoreCase(address.getScheme()) || "https".equalsIgnoreCase(address.getScheme()))
                        || address.getHost() == null)
                    throw state("SDK 样本图片地址无效");
            }
            images.add(new SdkLearningPage.Image(uid, available, url));
        }
        if (images.size() > size || images.size() > total || (total > 0 && pages < current))
            throw state("SDK 样本分页信息无效");
        return new SdkLearningPage(total, current, pages, images);
    }

    /**
     * 显式遗忘当前物料，不自动重发写请求。
     */
    public synchronized void forget(String clazz) throws Exception {
        requireWorker();
        validateClazz(clazz);
        object.prepare("item_forget");
        JsonObject params = new JsonObject();
        params.addProperty("clazz", clazz);
        object.call("itemForget", params, null);
    }

    /**
     * 仅删除指定真实样本 UID。
     */
    public synchronized void forgetImage(long uid) throws Exception {
        requireWorker();
        if (uid <= 0) throw argument("样本编号无效");
        object.prepare("item_forget");
        JsonObject params = new JsonObject();
        params.addProperty("uid", uid);
        object.call("itemForgetByUid", params, null);
    }

    /**
     * 检测预览 JPEG，返回经图像范围校验的归一化框。
     */
    public synchronized java.util.List<float[]> detect(byte[] jpeg, int width, int height) throws Exception {
        return detectImage(jpeg, width, height, jpegParams());
    }

    /**
     * 检测 RGB888 预览帧，返回原尺寸图像中的归一化框。
     */
    public synchronized java.util.List<float[]> detectRgb(byte[] rgb, int width, int height) throws Exception {
        requireWorker();
        requireMaterialRgbFrame(rgb, width, height);
        return detectImage(rgb, width, height, rgbParams(width, height));
    }

    private java.util.List<float[]> detectImage(byte[] image, int width, int height, JsonObject params) throws Exception {
        requireWorker();
        validateImage(image);
        if (width <= 0 || height <= 0 || width > MAX_IMAGE_DIMENSION || height > MAX_IMAGE_DIMENSION
                || (long) width * height > MAX_RGB_PIXELS)
            throw argument("预览图像须不超过 4096 边长和 8 Mi 像素");
        object.prepare("detect");
        java.util.List<float[]> boxes = new java.util.ArrayList<>();
        for (JsonElement entry : array(object.call("detect", params, image), "boxes")) {
            JsonObject box = entry.getAsJsonObject();
            float[] values = new float[4];
            String[] keys = {"x", "y", "w", "h"};
            for (int i = 0; i < 4; i++) {
                JsonElement value = box.get(keys[i]);
                if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber())
                    throw state("SDK 检测框不完整");
                values[i] = value.getAsFloat();
                if (!Float.isFinite(values[i]) || values[i] < 0 || (i >= 2 && values[i] == 0))
                    throw state("SDK 检测框无效");
            }
            if (values[0] + values[2] > width || values[1] + values[3] > height)
                throw state("SDK 检测框超出照片范围");
            values[0] /= width;
            values[2] /= width;
            values[1] /= height;
            values[3] /= height;
            boxes.add(values);
        }
        return boxes;
    }

    private long positiveInteger(JsonObject object, String key, boolean allowZero) {
        String text = WsChannel.text(object, key);
        if (!text.matches("[0-9]+")) throw state("SDK 样本字段无效：" + key);
        long value = Long.parseLong(text);
        if (value == 0 && !allowZero) throw state("SDK 样本字段无效：" + key);
        return value;
    }

    private static JsonObject jpegParams() {
        JsonObject params = new JsonObject();
        params.addProperty("format", "jpeg");
        return params;
    }

    private JsonArray array(JsonObject object, String key) {
        if (!object.has(key) || !object.get(key).isJsonArray())
            throw state("SDK 回执缺少 " + key);
        return object.getAsJsonArray(key);
    }

    private void validateImage(byte[] image) {
        if (image == null || image.length == 0 || image.length > 32 * 1024 * 1024)
            throw argument("SDK 图片须为非空且不超过 32MiB");
    }

    private void validateClazz(String clazz) {
        if (clazz == null || !clazz.matches("[A-Za-z0-9]{1,50}"))
            throw argument("物料编码须为 1 至 50 位英文字母或数字");
    }

    private static Boolean bool(JsonObject object, String key) {
        return object.has(key) && object.get(key).isJsonPrimitive() && object.getAsJsonPrimitive(key).isBoolean()
                ? object.get(key).getAsBoolean() : null;
    }

    private void requireWorker() {
        if (closed) throw state("SDK 客户端已关闭");
        if (context != null && Looper.myLooper() == Looper.getMainLooper())
            throw state("SDK 操作必须在后台线程调用");
    }

    /**
     * 独立客户端在后台释放连接；进程会话拥有的客户端由会话统一管理，页面 close 不断链。
     */
    @Override
    public void close() {
        // 页面可能在主线程结束；共享实例的无操作关闭不能等待在途推理锁。
        if (processOwned) return;
        closeConnection();
    }

    /**
     * 会话切换或最终释放时等待当前高层调用结束，旧实例退休后不再接受请求。
     */
    synchronized void closeConnection() {
        if (closed) return;
        closed = true;
        if (websocket != null) websocket.close();
        if (aidl != null) aidl.close();
    }

    // ---------- 员工人脸底库（#1：先识人再开单） ----------

    /**
     * 员工人脸注册：底库按 personId 建组，返回底库 uid。
     *
     * <p>uid 必须持久化——删除单条、重录回滚都按 uid 调用
     * {@link #faceForgetByUid(long)}；{@code personId} 是业务员工 ID。</p>
     */
    /**
     * 让壳按设备签名下载「物料学习包 ZIP」并静默逐张学习（幂等，重复调用抛“已在进行中”）。
     */
    public synchronized void learnMaterialBundle() throws Exception {
        requireWorker();
        object.call("learnMaterialBundle", new JsonObject(), null);
    }

    /**
     * 物料学习包进度（JSON）：type/state/total/done/failed/message。
     */
    public synchronized String learnBundleProgress() throws Exception {
        requireWorker();
        JsonObject result = object.call("learnBundleProgress", new JsonObject(), null);
        return result.has("progress") && !result.get("progress").isJsonNull()
                ? result.get("progress").getAsString() : "";
    }

    public synchronized long faceRegister(byte[] rgb, int width, int height, long personId) throws Exception {
        requireWorker();
        requireRgbFrame(rgb, width, height);
        if (personId <= 0) throw argument("员工标识必须为正整数");
        face.prepare("register");
        JsonObject params = rgbParams(width, height);
        params.addProperty("person_id", personId);
        JsonObject data = face.call("register", params, rgb);
        if (!data.has("uid") || !data.get("uid").isJsonPrimitive())
            throw state("SDK 人脸注册结果缺少 uid");
        long uid = data.get("uid").getAsLong();
        if (uid <= 0) throw state("SDK 人脸注册返回无效 uid");
        return uid;
    }

    /**
     * 员工人脸 1:N 识别：{@code matched=false}（personId 0）是正常结果，不是异常。
     */
    public synchronized SdkFaceIdentity faceIdentify(byte[] rgb, int width, int height) throws Exception {
        requireWorker();
        requireRgbFrame(rgb, width, height);
        return faceIdentifyImage(rgb, rgbParams(width, height));
    }

    /** 在 WS 上识别同一张已编码的 JPEG。 */
    public synchronized SdkFaceIdentity faceIdentifyJpeg(byte[] jpeg) throws Exception {
        requireWorker();
        requireWsJpeg(jpeg);
        return faceIdentifyImage(jpeg, jpegParams());
    }

    private void requireWsJpeg(byte[] jpeg) {
        if (usesAidl()) throw argument("AIDL 人脸接口需要 RGB888");
        validateImage(jpeg);
    }

    private SdkFaceIdentity faceIdentifyImage(byte[] image, JsonObject params) throws Exception {
        face.prepare("identify");
        JsonObject data = face.call("identify", params, image);
        boolean matched = data.has("matched") && data.get("matched").isJsonPrimitive()
                && data.get("matched").getAsBoolean();
        long personId = data.has("person_id") && data.get("person_id").isJsonPrimitive()
                ? data.get("person_id").getAsLong() : 0L;
        float similarity = data.has("similarity") && data.get("similarity").isJsonPrimitive()
                ? data.get("similarity").getAsFloat() : 0f;
        return new SdkFaceIdentity(personId, similarity, matched);
    }

    /**
     * 按员工删除整组人脸（人走/重录前先删旧组）。
     */
    public synchronized void faceForget(long personId) throws Exception {
        requireWorker();
        if (personId <= 0) throw argument("员工标识必须为正整数");
        face.prepare("forget");
        JsonObject params = new JsonObject();
        params.addProperty("person_id", personId);
        face.call("forget", params, null);
    }

    /**
     * 按 uid 删除单条人脸（注册失败回滚）。
     */
    public synchronized void faceForgetByUid(long uid) throws Exception {
        requireWorker();
        if (uid <= 0) throw argument("uid 必须为正整数");
        face.prepare("forget");
        JsonObject params = new JsonObject();
        params.addProperty("uid", uid);
        face.call("forgetByUid", params, null);
    }

    /**
     * 底库人数（管理页展示/诊断）。
     */
    public synchronized int faceUserCount() throws Exception {
        requireWorker();
        face.prepare("user_query");
        JsonObject data = face.call("userCount", new JsonObject(), null);
        return data.has("count") && data.get("count").isJsonPrimitive()
                ? data.get("count").getAsInt() : 0;
    }

    /**
     * 查询员工在当前 SDK 中的实际样本及原图；明确未找到返回空列表，查询失败不能视为无样本。
     * 返回列表按 SDK 顺序去重且不可修改，缺少原图仍保留正整数 UID。
     */
    public synchronized java.util.List<SdkLearningPage.Image> faceUserSamples(long personId) throws Exception {
        requireWorker();
        if (personId <= 0) throw argument("员工标识必须为正整数");
        face.prepare("user_query");
        JsonObject params = new JsonObject();
        params.addProperty("person_id", personId);
        final JsonObject data;
        try {
            data = face.call("userDetail", params, null);
        } catch (SdkException error) {
            if (Integer.valueOf(-7).equals(error.getCode()))
                return java.util.Collections.emptyList();
            throw error;
        }
        // 新壳以同一项中的 UID 和原图为准；items 损坏时不能退回旧投影掩盖错误。
        boolean items = data.has("items");
        JsonElement source = data.get(items ? "items" : "uids");
        if (source == null || !source.isJsonArray())
            throw state("SDK 人脸明细缺少有效样本列表");
        java.util.Map<Long, SdkLearningPage.Image> unique = new java.util.LinkedHashMap<>();
        for (JsonElement entry : source.getAsJsonArray()) {
            if (items && !entry.isJsonObject())
                throw state("SDK 人脸样本条目无效");
            JsonElement uid = items ? entry.getAsJsonObject().get("uid") : entry;
            if (uid == null || !uid.isJsonPrimitive() || !uid.getAsJsonPrimitive().isNumber())
                throw state("SDK 人脸样本 UID 无效");
            final long value;
            try {
                value = uid.getAsBigDecimal().longValueExact();
            } catch (NumberFormatException | ArithmeticException invalid) {
                throw state("SDK 人脸样本 UID 无效", invalid);
            }
            if (value <= 0) throw state("SDK 人脸样本 UID 无效");
            boolean available = false;
            String url = "";
            if (items) {
                JsonObject image = entry.getAsJsonObject();
                Boolean imageAvailable = bool(image, "image_available");
                if (image.has("image_available") && imageAvailable == null)
                    throw state("SDK 人脸原图状态无效");
                JsonElement address = image.get("image_url");
                if (Boolean.TRUE.equals(imageAvailable) && address != null && !address.isJsonNull()) {
                    if (!address.isJsonPrimitive() || !address.getAsJsonPrimitive().isString())
                        throw state("SDK 人脸原图地址无效");
                    url = address.getAsString().trim();
                    if (!url.isEmpty()) {
                        final java.net.URI parsed;
                        try {
                            parsed = java.net.URI.create(url);
                        } catch (IllegalArgumentException invalid) {
                            throw state("SDK 人脸原图地址无效", invalid);
                        }
                        if (!("http".equalsIgnoreCase(parsed.getScheme()) || "https".equalsIgnoreCase(parsed.getScheme()))
                                || parsed.getHost() == null)
                            throw state("SDK 人脸原图地址无效");
                        available = true;
                    }
                }
            }
            unique.putIfAbsent(value, new SdkLearningPage.Image(value, available, url));
        }
        return java.util.Collections.unmodifiableList(new java.util.ArrayList<>(unique.values()));
    }

    private static JsonObject rgbParams(int width, int height) {
        JsonObject params = new JsonObject();
        params.addProperty("format", "rgb");
        params.addProperty("width", width);
        params.addProperty("height", height);
        return params;
    }

    /** 当前客户端借用的连接是否通过 AIDL 传输。 */
    public boolean usesAidl() {
        return aidl != null;
    }

    private void requireRgbFrame(byte[] rgb, int width, int height) {
        long pixels = (long) width * height;
        if (width <= 0 || height <= 0 || width > MAX_IMAGE_DIMENSION || height > MAX_IMAGE_DIMENSION
                || pixels > MAX_RGB_PIXELS || rgb == null || pixels * 3 != rgb.length)
            throw argument("人脸图像尺寸或 RGB888 字节长度无效，图像须不超过 4096 边长和 8 Mi 像素");
        validateImage(rgb);
    }

    private void requireMaterialRgbFrame(byte[] rgb, int width, int height) {
        long pixels = (long) width * height;
        if (width <= 0 || height <= 0 || width > MAX_IMAGE_DIMENSION || height > MAX_IMAGE_DIMENSION
                || pixels > MAX_RGB_PIXELS
                || rgb == null || pixels * 3 != rgb.length)
            throw argument("RGB888 图像须不超过 4096 边长和 8 Mi 像素，字节长度必须等于 width*height*3");
        validateImage(rgb);
    }

    private IllegalStateException state(String original) {
        return state(original, null);
    }

    private IllegalStateException state(String original, Throwable cause) {
        String translated = messages.text(original);
        return new IllegalStateException(translated, cause == null && !java.util.Objects.equals(original, translated)
                ? new IllegalStateException(original) : cause);
    }

    private IllegalArgumentException argument(String original) {
        return argument(original, null);
    }

    private IllegalArgumentException argument(String original, Throwable cause) {
        String translated = messages.text(original);
        return new IllegalArgumentException(translated, cause == null && !java.util.Objects.equals(original, translated)
                ? new IllegalArgumentException(original) : cause);
    }

    private String hostVersion() {
        if (context == null) return null;
        try {
            String version = context.getPackageManager().getPackageInfo(context.getPackageName(), 0).versionName;
            return version == null || version.trim().isEmpty() ? null : version.trim();
        } catch (android.content.pm.PackageManager.NameNotFoundException unavailable) {
            return null;
        }
    }

    private static String deviceSerial() {
        try {
            String serial = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    ? Build.getSerial() : Build.SERIAL;
            if (serial == null) return null;
            String value = serial.trim();
            return value.isEmpty() || "unknown".equalsIgnoreCase(value) ? null : value;
        } catch (RuntimeException unavailable) {
            return null;
        }
    }

    private final class Domain {
        private final boolean faceDomain;
        private final String label;
        private Object initializedConnection;

        Domain(boolean faceDomain) {
            this.faceDomain = faceDomain;
            label = "en".equals(language) ? (faceDomain ? "Face service" : "Recognition service")
                    : (faceDomain ? "人脸服务" : "识别服务");
        }

        JsonObject call(String command, JsonObject params, byte[] image) throws Exception {
            try {
                return aidl == null ? websocket.request(command, params, image)
                        : aidl.request(faceDomain, command, params, image);
            } catch (SdkException failure) {
                throw messages.failure(failure);
            } catch (IllegalStateException failure) {
                throw state(failure.getMessage(), failure);
            } catch (IllegalArgumentException failure) {
                throw argument(failure.getMessage(), failure);
            }
        }

        SdkConnectionResult checkConnection() throws Exception {
            try {
                JsonObject caps = call("getCapabilities", null, null);
                return SdkDiscovery.connection(caps, call("getStatus", null, null));
            } catch (Exception error) {
                if (Thread.currentThread().isInterrupted()) throw error;
                return new SdkConnectionResult(false, false);
            }
        }

        void initialize() throws Exception {
            Object connection = aidl == null ? websocket.connect() : aidl.connectObject();
            if (connection.equals(initializedConnection)) return;
            requireUnified(call("getCapabilities", null, null));
            // AIDL 的既有 init 签名不能加参；尾追加配置事务后再启动，中文回切也需同步。
            if (aidl != null) call("configureLanguage", new JsonObject(), null);
            JsonObject params = new JsonObject();
            // 后端记录的是宿主 APK 版本；无包信息时缺省，不能用客户端 JAR 版本代替。
            String version = hostVersion();
            if (version != null) params.addProperty("app_version", version);
            call("init", params, null);
            initializedConnection = connection;
        }

        void prepare(String capability) throws Exception {
            JsonObject caps = call("getCapabilities", null, null);
            requireUnified(caps);
            if (!Boolean.TRUE.equals(bool(caps, capability)))
                throw state("当前 SDK 未提供" + (faceDomain ? "人脸服务" : "识别服务") + "所需能力：" + capability);
            object.initialize();
        }

        SdkSnapshot.Domain inspect() throws Exception {
            JsonObject caps = new JsonObject(), state = new JsonObject();
            String errorText = "";
            try {
                caps = call("getCapabilities", null, null);
                requireUnified(caps);
                state = call("getStatus", null, null);
            } catch (Exception error) {
                if (Thread.currentThread().isInterrupted()) throw error;
                errorText = label + ("en".equals(language) ? ": " : "：") + error.getMessage();
            }
            return new SdkSnapshot.Domain(Boolean.TRUE.equals(bool(caps, "recognize")),
                    Boolean.TRUE.equals(bool(caps, "item_learn")), Boolean.TRUE.equals(bool(caps, "detect_face")),
                    WsChannel.text(caps, "sdk_version"), WsChannel.text(state, "sdk_state"),
                    bool(state, "model_ready"), bool(state, "certificate_valid"), bool(state, "key_lost"), errorText);
        }

        private void requireUnified(JsonObject caps) {
            // 复合壳上报 receipt_unified=true；纯识物壳没有该字段，允许接入。
            if (caps.has("receipt_unified") && !Boolean.TRUE.equals(bool(caps, "receipt_unified")))
                throw state("当前地址不是统一收菜 SDK 服务");
        }
    }
}
