package cc.huoyan.receipt.sdk.client;

import java.net.URI;
import java.util.Objects;

/**
 * 不读取宿主配置；物料、人脸及公共授权使用同一种连接方式。
 */
public final class SdkConfig {
    public static final String SDK_PACKAGE = "cc.huoyan";
    public static final int PORT = 18086;
    public static final String ENDPOINT = "ws://127.0.0.1:" + PORT + "/ws";
    public static final String OBJECT_ENDPOINT = ENDPOINT;
    public static final String FACE_ENDPOINT = ENDPOINT;
    private final URI endpoint;
    private final String language;
    private final boolean wsJpeg;
    private final boolean wsImageSendingEnabled;

    private SdkConfig(String value) {
        this(endpoint(value), "zh");
    }

    private SdkConfig() {
        this(null, "zh");
    }

    private SdkConfig(URI endpoint, String language) {
        this(endpoint, language, false);
    }

    private SdkConfig(URI endpoint, String language, boolean wsJpeg) {
        this(endpoint, language, wsJpeg, true);
    }

    private SdkConfig(URI endpoint, String language, boolean wsJpeg, boolean wsImageSendingEnabled) {
        this.endpoint = endpoint;
        this.language = language;
        this.wsJpeg = wsJpeg;
        this.wsImageSendingEnabled = wsImageSendingEnabled;
    }

    /**
     * 返回独立语言配置，不修改当前配置或其他客户端；宿主负责传入实际界面语言。
     */
    public SdkConfig withLanguage(String language) {
        if (!"zh".equals(language) && !"en".equals(language))
            throw new IllegalArgumentException("SDK 语言只支持 zh 或 en");
        return new SdkConfig(endpoint, language, wsJpeg, wsImageSendingEnabled);
    }

    /** 为宿主的 WS RGB888 调用选择 JPEG 传输。AIDL 仍使用原始 RGB888。 */
    public SdkConfig withWsJpeg() {
        return isAidl() ? this : new SdkConfig(endpoint, language, true, wsImageSendingEnabled);
    }

    boolean usesWsJpeg() {
        return wsJpeg;
    }

    /** WS 控制命令仍可用；禁用后图像请求会在本地拒绝且不会发送任何帧。 */
    public SdkConfig withoutWsImageSending() {
        return isAidl() ? this : new SdkConfig(endpoint, language, wsJpeg, false);
    }

    boolean isWsImageSendingEnabled() {
        return wsImageSendingEnabled;
    }

    /**
     * 未显式指定时保留中文兼容行为。
     */
    public String getLanguage() {
        return language;
    }

    /**
     * 兼容原来的本机 WS 地址。
     */
    public static SdkConfig local() {
        return localWs();
    }

    /**
     * 连接已经运行的本机 WS 服务。
     */
    public static SdkConfig localWs() {
        return websocket(ENDPOINT);
    }

    /**
     * 通过 AIDL 连接本机 SDK，需要 Application Context 和 Android 8.1 或更高版本。
     */
    public static SdkConfig aidl() {
        return new SdkConfig();
    }

    public static SdkConfig localAidl() {
        return aidl();
    }

    /**
     * 局域网与本机使用相同端口。
     */
    public static SdkConfig lan(String ip) {
        String host = SdkDiscovery.normalizeIp(ip);
        return websocket("ws://" + host + ":" + PORT + "/ws");
    }

    /**
     * 兼容旧调用形式，只允许配置同一个地址。
     */
    public static SdkConfig websocket(String objectEndpoint, String faceEndpoint) {
        if (!endpoint(objectEndpoint).equals(endpoint(faceEndpoint)))
            throw new IllegalArgumentException("收菜 SDK 的物料和人脸必须使用同一个地址");
        return websocket(objectEndpoint);
    }

    public static SdkConfig websocket(String endpoint) {
        return new SdkConfig(endpoint);
    }

    public boolean isAidl() {
        return endpoint == null;
    }

    /**
     * WS 地址；本机 AIDL 返回 null。
     */
    public URI getEndpoint() {
        return endpoint;
    }

    public URI getObjectEndpoint() {
        return endpoint;
    }

    public URI getFaceEndpoint() {
        return endpoint;
    }

    /**
     * 只识别数值回环地址及 localhost，不执行主线程 DNS。
     */
    public static boolean isLocal(URI endpoint) {
        if (endpoint == null) return false;
        String host = endpoint.getHost();
        return "localhost".equalsIgnoreCase(host) || "127.0.0.1".equals(host)
                || "[::1]".equals(host) || "::1".equals(host);
    }

    private static URI endpoint(String value) {
        URI uri;
        try {
            uri = URI.create(Objects.requireNonNull(value, "WS 地址不能为空"));
        } catch (RuntimeException error) {
            throw new IllegalArgumentException("WS 地址无效", error);
        }
        if (!("ws".equals(uri.getScheme()) || "wss".equals(uri.getScheme()))
                || uri.getHost() == null || uri.getPort() < 1 || uri.getPort() > 65535
                || uri.getRawUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null) {
            throw new IllegalArgumentException("WS 地址须包含主机和端口，例如 " + ENDPOINT);
        }
        return uri;
    }
}
