package cc.huoyan.receipt.sdk.client;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.java_websocket.client.WebSocketClient;
import org.java_websocket.handshake.ServerHandshake;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.URI;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionService;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * 独立、只读的统一收菜服务探测；不初始化 SDK，不保存或切换宿主业务连接。
 */
public final class SdkDiscovery {
    private SdkDiscovery() {
    }

    /**
     * 只接受 IPv4 数值地址，去掉前导零，不执行 DNS。
     */
    public static String normalizeIp(String input) {
        if (input == null) throw new IllegalArgumentException("IP 地址不能为空");
        String value = input.trim();
        if (!value.matches("[0-9]{1,3}(\\.[0-9]{1,3}){3}"))
            throw new IllegalArgumentException("请输入有效的 IPv4 地址");
        StringBuilder result = new StringBuilder();
        for (String part : value.split("\\.")) {
            int n = Integer.parseInt(part);
            if (n > 255) throw new IllegalArgumentException("IP 地址每段须在 0 至 255 之间");
            if (result.length() > 0) result.append('.');
            result.append(n);
        }
        return result.toString();
    }

    /**
     * 校验同一入口的物料及人脸能力。只能在后台线程调用。
     */
    public static SdkConnectionResult probe(String ip) throws InterruptedException {
        return probe(SdkConfig.lan(ip));
    }

    /**
     * 使用独立连接检查指定配置，供独立客户端接入与协议测试使用。
     */
    public static SdkConnectionResult probe(SdkConfig config) throws InterruptedException {
        if (config.isAidl())
            throw new IllegalArgumentException("AIDL 连接请通过客户端 connect() 检查");
        return probeEndpoint(config.getEndpoint(), config.getLanguage());
    }

    static SdkConnectionResult connection(JsonObject caps, JsonObject status) {
        // 复合收菜壳上报 receipt_unified；纯识物壳（develop）没有该字段，
        // 只要状态有效且具备所需能力即视为可用。
        boolean valid = isStatus(status) && (!caps.has("receipt_unified") || enabled(caps, "receipt_unified"));
        return new SdkConnectionResult(valid && enabled(caps, "recognize") && enabled(caps, "item_learn"),
                valid && enabled(caps, "detect_face"));
    }

    private static boolean enabled(JsonObject caps, String key) {
        return caps.has(key) && caps.get(key).isJsonPrimitive()
                && caps.getAsJsonPrimitive(key).isBoolean() && caps.get(key).getAsBoolean();
    }

    /**
     * 在已连接的本机调用与独立 WS 探测间共用同一个状态契约。
     */
    static boolean isStatus(JsonObject value) {
        return value.has("sdk_state") && value.get("sdk_state").isJsonPrimitive()
                && value.getAsJsonPrimitive("sdk_state").isString()
                && !value.get("sdk_state").getAsString().isEmpty()
                && value.has("device_id") && value.get("device_id").isJsonPrimitive()
                && value.getAsJsonPrimitive("device_id").isString();
    }

    private static SdkConnectionResult probeEndpoint(URI endpoint, String language) throws InterruptedException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
        String id = "sdk-discovery-" + UUID.randomUUID();
        SdkConnectionResult unavailable = new SdkConnectionResult(false, false);
        CompletableFuture<SdkConnectionResult> response = new CompletableFuture<>();
        WebSocketClient socket = new WebSocketClient(endpoint) {
            private JsonObject caps;

            private void request(String cmd, String requestId) {
                JsonObject request = new JsonObject();
                request.addProperty("requestId", requestId);
                request.addProperty("cmd", cmd);
                JsonObject params = new JsonObject();
                params.addProperty("language", language);
                request.add("params", params);
                send(request.toString());
            }

            @Override
            public void onOpen(ServerHandshake handshake) {
                request("getCapabilities", id);
            }

            @Override
            public void onMessage(String text) {
                try {
                    JsonObject value = JsonParser.parseString(text).getAsJsonObject();
                    if (!value.has("requestId") || !(caps == null ? id : id + "-status")
                            .equals(value.get("requestId").getAsString()))
                        return;
                    boolean valid = value.has("code") && value.get("code").isJsonPrimitive()
                            && value.getAsJsonPrimitive("code").isNumber()
                            && value.get("code").getAsBigDecimal().intValueExact() == 0
                            && value.has("data") && value.get("data").isJsonObject();
                    if (!valid) {
                        response.complete(unavailable);
                        return;
                    }
                    if (caps == null) {
                        caps = value.getAsJsonObject("data");
                        request("getStatus", id + "-status");
                    } else response.complete(connection(caps, value.getAsJsonObject("data")));
                } catch (RuntimeException ignored) { /* 事件及非法帧不能当作连接成功。 */ }
            }

            @Override
            public void onClose(int code, String reason, boolean remote) {
                response.complete(unavailable);
            }

            @Override
            public void onError(Exception error) {
                response.complete(unavailable);
            }
        };
        socket.setConnectionLostTimeout(0);
        try {
            return socket.connectBlocking(500, TimeUnit.MILLISECONDS)
                    ? response.get(800, TimeUnit.MILLISECONDS) : unavailable;
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw error;
        } catch (Exception error) {
            return unavailable;
        } finally {
            socket.closeConnection(1000, "探测结束");
        }
    }

    /**
     * 扫描当前 IPv4 网段，最多 20 秒；只返回两个领域均可达的设备 IP。
     */
    public static List<String> discover(String preferredIp) throws Exception {
        Set<String> addresses = new LinkedHashSet<>();
        addresses.add(normalizeIp(preferredIp));
        addresses.add("127.0.0.1");
        Enumeration<NetworkInterface> networks = NetworkInterface.getNetworkInterfaces();
        while (networks != null && networks.hasMoreElements()) {
            NetworkInterface network = networks.nextElement();
            if (!network.isUp() || network.isLoopback() || network.isVirtual()) continue;
            Enumeration<InetAddress> local = network.getInetAddresses();
            while (local.hasMoreElements()) {
                InetAddress value = local.nextElement();
                if (!(value instanceof Inet4Address) || value.isLinkLocalAddress()) continue;
                String ip = value.getHostAddress();
                String prefix = ip.substring(0, ip.lastIndexOf('.') + 1);
                for (int i = 1; i < 255; i++) addresses.add(prefix + i);
            }
        }
        ExecutorService pool = Executors.newFixedThreadPool(24);
        CompletionService<String> completions = new ExecutorCompletionService<>(pool);
        List<String> found = new ArrayList<>();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        try {
            for (String ip : addresses)
                completions.submit(() -> probe(ip).isConnected() ? ip : null);
            for (int remaining = addresses.size(); remaining > 0; remaining--) {
                long timeout = deadline - System.nanoTime();
                if (timeout <= 0) break;
                Future<String> completed = completions.poll(timeout, TimeUnit.NANOSECONDS);
                if (completed == null) break;
                try {
                    String ip = completed.get();
                    if (ip != null) found.add(ip);
                } catch (
                        java.util.concurrent.ExecutionException ignored) { /* 单个不可达设备不影响其余结果。 */ }
            }
        } finally {
            pool.shutdownNow();
        }
        Collections.sort(found);
        return Collections.unmodifiableList(found);
    }
}
