package cc.huoyan.receipt.sdk.client.internal.aidl.object;

import cc.huoyan.receipt.sdk.client.internal.aidl.object.CapabilityParcel;
import cc.huoyan.receipt.sdk.client.internal.aidl.object.CertInfoParcel;
import cc.huoyan.receipt.sdk.client.internal.aidl.object.AppUpdateResultParcel;
import cc.huoyan.receipt.sdk.client.internal.aidl.object.StatusSnapshotParcel;
import cc.huoyan.receipt.sdk.client.internal.aidl.object.BaseResultParcel;
import cc.huoyan.receipt.sdk.client.internal.aidl.object.DetectResultParcel;
import cc.huoyan.receipt.sdk.client.internal.aidl.object.RecognizeResultParcel;
import cc.huoyan.receipt.sdk.client.internal.aidl.object.LearnResultParcel;
import cc.huoyan.receipt.sdk.client.internal.aidl.object.ItemClazzImagePageParcel;
import cc.huoyan.receipt.sdk.client.internal.aidl.object.ItemClazzListParcel;
import cc.huoyan.receipt.sdk.client.internal.aidl.object.ImageRequestParcel;
import cc.huoyan.receipt.sdk.client.internal.aidl.object.LicenseModelsParcel;

// 仅声明收菜用到的方法。方法编号与 SDK 壳的完整契约一致。
@Descriptor(value = "cc.huoyan.app.aidl.ISdkCommService")
interface IObjectService {
    CapabilityParcel getCapabilities() = 0;
    StatusSnapshotParcel getStatus() = 1;
    CertInfoParcel getCertInfo() = 2;
    BaseResultParcel activate(String activationCode, String modelCode) = 4;
    DetectResultParcel detect(in ImageRequestParcel image) = 6;
    RecognizeResultParcel recognize(in ImageRequestParcel image, int rotate) = 7;
    LearnResultParcel itemLearn(in ImageRequestParcel image, String clazz) = 8;
    BaseResultParcel itemForget(String clazz) = 9;
    BaseResultParcel itemForgetByUid(long uid) = 10;
    ItemClazzListParcel getItemClazzList(int page, int size) = 11;
    ItemClazzImagePageParcel getItemClazzImages(String clazz, int page, int size) = 12;
    BaseResultParcel init(String appVersion) = 16;
    LicenseModelsParcel queryLicenseModels(String activationCode) = 39;
    LearnResultParcel importLearn(in ImageRequestParcel image, String clazz) = 41;
    AppUpdateResultParcel checkAppUpdate(String appChannel, int versionCode) = 42;
    AppUpdateResultParcel checkAppUpdateLocalized(String appChannel, int versionCode, String language) = 43;
    BaseResultParcel configureLanguage(String language) = 44;
    BaseResultParcel reportClientAppInfo(String appPackage, String appName,
            String appVersion, String sn) = 45;
}
