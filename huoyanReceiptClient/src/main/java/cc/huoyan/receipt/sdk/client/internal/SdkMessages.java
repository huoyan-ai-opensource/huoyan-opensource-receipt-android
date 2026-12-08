package cc.huoyan.receipt.sdk.client.internal;

import java.util.LinkedHashMap;
import java.util.Map;

import cc.huoyan.receipt.sdk.client.SdkException;

/**
 * 单个客户端的约定提示翻译。只处理错误提示，不改写业务名称、更新正文或其他返回数据。
 */
public final class SdkMessages {
    private static final Map<String, String> KNOWN = new LinkedHashMap<>();

    static {
        KNOWN.put("SDK 客户端已关闭", "The SDK client is closed.");
        KNOWN.put("SDK 操作必须在后台线程调用", "SDK operations must run on a background thread.");
        KNOWN.put("AIDL 连接需要 Application Context", "An AIDL connection requires an Application Context.");
        KNOWN.put("SDK 模型列表格式不完整", "The SDK model list is incomplete.");
        KNOWN.put("SDK 模型列表含重复编码", "The SDK model list contains duplicate codes.");
        KNOWN.put("激活码不能为空", "An activation code is required.");
        KNOWN.put("模型编码不能为空", "A model code is required.");
        KNOWN.put("SDK 领域不能为空", "An SDK domain is required.");
        KNOWN.put("未识别到物料，请人工确认", "No material was recognized. Please confirm it manually.");
        KNOWN.put("检测到多件物料，请分开称重并人工确认", "Multiple materials were detected. Weigh them separately and confirm manually.");
        KNOWN.put("SDK 未返回有效样本编号，请核对学习结果后再操作", "The SDK returned no valid sample ID. Verify the learning result before continuing.");
        KNOWN.put("人脸图像尺寸不一致", "The face image dimensions do not match.");
        KNOWN.put("RGB888 长度必须等于 width*height*3，且不超过 32MiB", "RGB888 must contain exactly width*height*3 bytes and must not exceed 32 MiB.");
        KNOWN.put("未检测到人脸，请重新拍照", "No face was detected. Please take another photo.");
        KNOWN.put("检测到多张人脸，请仅保留收菜人员", "Multiple faces were detected. Keep only the receiving staff member in view.");
        KNOWN.put("SDK 人脸结果不完整", "The SDK face result is incomplete.");
        KNOWN.put("SDK 人脸坐标无效", "The SDK face coordinates are invalid.");
        KNOWN.put("SDK 人脸框超出照片范围", "The SDK face box is outside the photo.");
        KNOWN.put("样本分页参数无效", "The sample paging parameters are invalid.");
        KNOWN.put("SDK 样本页码不一致", "The SDK sample page does not match the request.");
        KNOWN.put("SDK 样本格式无效", "The SDK sample format is invalid.");
        KNOWN.put("SDK 样本图片地址无效", "The SDK sample image address is invalid.");
        KNOWN.put("SDK 样本分页信息无效", "The SDK sample paging information is invalid.");
        KNOWN.put("样本编号无效", "The sample ID is invalid.");
        KNOWN.put("预览尺寸无效", "The preview dimensions are invalid.");
        KNOWN.put("SDK 检测框不完整", "The SDK detection box is incomplete.");
        KNOWN.put("SDK 检测框无效", "The SDK detection box is invalid.");
        KNOWN.put("SDK 检测框超出照片范围", "The SDK detection box is outside the photo.");
        KNOWN.put("SDK 图片须为非空且不超过 32MiB", "The SDK image must not be empty and must be 32 MiB or smaller.");
        KNOWN.put("物料编码须为 1 至 50 位英文字母或数字", "The material code must contain 1 to 50 letters or digits.");
        KNOWN.put("员工标识必须为正整数", "The staff ID must be a positive integer.");
        KNOWN.put("SDK 人脸注册结果缺少 uid", "The SDK face registration result has no UID.");
        KNOWN.put("SDK 人脸注册返回无效 uid", "The SDK face registration returned an invalid UID.");
        KNOWN.put("uid 必须为正整数", "The UID must be a positive integer.");
        KNOWN.put("SDK 人脸明细缺少有效样本列表", "The SDK face details have no valid sample list.");
        KNOWN.put("SDK 人脸样本条目无效", "The SDK face sample entry is invalid.");
        KNOWN.put("SDK 人脸样本 UID 无效", "The SDK face sample UID is invalid.");
        KNOWN.put("SDK 人脸原图状态无效", "The SDK face image status is invalid.");
        KNOWN.put("SDK 人脸原图地址无效", "The SDK face image address is invalid.");
        KNOWN.put("当前地址不是统一收菜 SDK 服务", "This address is not a unified receiving SDK service.");
        KNOWN.put("识物 AIDL 版本或图片载体不兼容，请安装配套 SDK", "The object AIDL version or image carrier is incompatible. Install the matching SDK.");
        KNOWN.put("人脸 AIDL 版本或图片载体不兼容，请安装配套 SDK", "The face AIDL version or image carrier is incompatible. Install the matching SDK.");
        KNOWN.put("无法设置 SDK 图像共享内存为只读", "The SDK image shared memory could not be made read-only.");
        KNOWN.put("本机 AIDL 需要 Android 8.1 或更高版本", "Local AIDL requires Android 8.1 or later.");
        KNOWN.put("无法绑定收菜 SDK，请安装 cc.huoyan", "The SDK service could not be bound. Install cc.huoyan.");
        KNOWN.put("SDK 服务接口不匹配，请安装配套收菜 SDK", "The SDK service interface does not match. Install the matching SDK.");
        KNOWN.put("SDK 服务已断开，请重新操作", "The SDK service disconnected. Please try the operation again.");
        KNOWN.put("SDK 服务已退出，请重新操作", "The SDK service exited. Please try the operation again.");
        KNOWN.put("服务绑定超时，请检查 SDK 是否能正常启动", "The service binding timed out. Check that the SDK can start normally.");
        KNOWN.put("SDK 当前未提供此 AIDL 服务，请检查 SDK 通道配置", "This AIDL service is unavailable. Check the SDK channel configuration.");
        KNOWN.put("SDK 未初始化", "The SDK has not been initialized.");
        KNOWN.put("操作要求先激活", "Activate the device before this operation.");
        KNOWN.put("证书已到期，识别、检测和学习不可用", "The certificate has expired. Recognition, detection and learning are unavailable.");
    }

    private final boolean english;

    public SdkMessages(String language) {
        english = "en".equals(language);
    }

    public String text(String original) {
        if (!english || original == null) return original;
        String known = KNOWN.get(original);
        if (known != null) return known;
        String[][] prefixes = {
                {"SDK 回执缺少 ", "The SDK response is missing "},
                {"SDK 样本字段无效：", "Invalid SDK sample field: "},
                {"SDK AIDL 回执为空：", "The SDK AIDL response is empty: "},
                {"当前 SDK 未提供人脸服务所需能力：", "The SDK lacks this face-service capability: "},
                {"当前 SDK 未提供识别服务所需能力：", "The SDK lacks this recognition-service capability: "},
                {"识物 AIDL 不支持命令：", "Object AIDL does not support command: "},
                {"人脸 AIDL 不支持命令：", "Face AIDL does not support command: "}
        };
        for (String[] prefix : prefixes) {
            if (original.startsWith(prefix[0])) {
                String suffix = original.substring(prefix[0].length());
                // 这些后缀仅允许机器字段/命令，不能将任意业务或服务端文本当作已翻译内容。
                if (suffix.matches("[A-Za-z0-9_]+")) return prefix[1] + suffix;
            }
        }
        if (original.startsWith("启动收菜 SDK 失败：")) {
            String detail = KNOWN.get(original.substring("启动收菜 SDK 失败：".length()));
            return detail == null ? "The SDK could not be started. Please check the SDK service."
                    : "The SDK could not be started. " + detail;
        }
        return hasChinese(original) ? "The SDK operation failed. Please check the SDK status." : original;
    }

    public SdkException failure(SdkException original) {
        if (!english) return original;
        String message = original.getMessage();
        if (message == null || !hasChinese(message)) return original;
        String detail = message.replaceFirst("^SDK -?[0-9]+[：:]\\s*", "");
        String translated = KNOWN.get(detail);
        if (translated == null) translated = codeMessage(original.getCode());
        if (translated == null) translated = original.isResultUnknown()
                ? "The operation result is unknown. Verify the result before retrying."
                : "The SDK operation failed. Please check the SDK status.";
        if (original.getCode() != null)
            translated = "SDK " + original.getCode() + ": " + translated;
        // 原始自由错误只留在原因链，不以机器翻译成功的名义展示；错误码与写操作未知语义保持。
        return new SdkException(translated, original.getCode(), original.isResultUnknown(), original);
    }

    private static String codeMessage(Integer code) {
        if (code == null) return null;
        switch (code) {
            case -1:
                return "The SDK request parameters are invalid.";
            case -2:
                return "The SDK could not allocate memory.";
            case -3:
                return "The SDK is not ready. Check initialization and model status.";
            case -4:
                return "The SDK configuration is missing or invalid.";
            case -5:
            case -20:
                return "The SDK network connection failed. Check the network and retry later.";
            case -6:
                return "An internal SDK error occurred.";
            case -21:
                return "The SDK server rejected the HTTP request.";
            case -22:
                return "The SDK server response is invalid.";
            case -30:
                return "The SDK request signature could not be created.";
            case -31:
                return "The SDK response signature could not be verified.";
            case -40:
                return "Register the device before this operation.";
            case -41:
                return "The device is already registered with another key.";
            case -42:
                return "Activate the device before this operation.";
            case -43:
                return "The activation code was not found.";
            case -44:
                return "The activation code is bound to another device or batch.";
            case -45:
                return "The device has been disabled.";
            case -46:
                return "The activation code has already been used.";
            case -50:
                return "No valid SDK license is available.";
            case -60:
            case -61:
            case -62:
            case -63:
            case -64:
            case -65:
                return "The SDK model is unavailable. Check authorization and model downloads.";
            case -70:
                return "The SDK certificate is invalid or expired.";
            case -71:
            case -72:
            case -73:
            case -74:
            case -75:
                return "The SDK model could not be verified or loaded.";
            case 40009:
                return "The operation result is unknown. Verify the result before retrying.";
            case 40010:
                return "The SDK is busy or unavailable. Please try again later.";
            default:
                return null;
        }
    }

    private static boolean hasChinese(String value) {
        for (int i = 0; i < value.length(); i++) {
            char character = value.charAt(i);
            if (character >= '\u3400' && character <= '\u9fff') return true;
        }
        return false;
    }
}
