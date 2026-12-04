import android.content.Context;

import cc.huoyan.receipt.sdk.client.HuoyanReceiptClient;
import cc.huoyan.receipt.sdk.client.SdkConfig;
import cc.huoyan.receipt.sdk.client.SdkSnapshot;
import cc.huoyan.receipt.sdk.client.SdkConnectionResult;
import cc.huoyan.receipt.sdk.client.SdkDiscovery;
import cc.huoyan.receipt.sdk.client.SdkAppUpdateInfo;

/**
 * 宿主在自己的后台串行线程调用；结果按宿主页面生命周期投递。
 */
public final class ReceiptClientExample {
    /**
     * 通道由宿主决定，版本号使用宿主真实 versionCode；仅查询，不触发下载或安装。
     */
    public static SdkAppUpdateInfo checkUpdate(Context context, boolean useAidl, int versionCode) throws Exception {
        try (HuoyanReceiptClient client = new HuoyanReceiptClient(context,
                useAidl ? SdkConfig.localAidl() : SdkConfig.localWs())) {
            return client.checkAppUpdate("receipt_app", versionCode);
        }
    }

    /**
     * 测试不保存配置、不初始化服务，完整连接需要两个领域都可达。
     */
    public static boolean testLan(String ip) throws Exception {
        SdkConnectionResult result = SdkDiscovery.probe(ip);
        return result.isConnected();
    }

    public static String inspect(Context context, boolean useAidl) throws Exception {
        SdkConfig config = useAidl ? SdkConfig.localAidl() : SdkConfig.localWs();
        try (HuoyanReceiptClient client = new HuoyanReceiptClient(context, config)) {
            SdkSnapshot snapshot = client.inspect();
            return "物料=" + snapshot.object.state + "，人脸=" + snapshot.face.state;
        }
    }
}
