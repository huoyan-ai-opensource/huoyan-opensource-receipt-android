package cc.huoyan.receipt.sdk.client;

/**
 * 授权服务实际返回的可选模型；模型编码不能由宿主自行拼造。
 */
public final class SdkLicenseModel {
    public final String code;
    public final String name;
    public final String chip;

    public SdkLicenseModel(String code, String name, String chip) {
        this.code = code;
        this.name = name;
        this.chip = chip;
    }
}
