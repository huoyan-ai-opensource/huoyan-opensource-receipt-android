package cc.huoyan.receipt.sdk.client.internal.aidl.face;

import cc.huoyan.receipt.sdk.client.internal.aidl.face.CapabilityParcel;
import cc.huoyan.receipt.sdk.client.internal.aidl.face.StatusSnapshotParcel;
import cc.huoyan.receipt.sdk.client.internal.aidl.face.FaceListParcel;
import cc.huoyan.receipt.sdk.client.internal.aidl.face.FrameParcel;
import cc.huoyan.receipt.sdk.client.internal.aidl.face.IdentityResultParcel;
import cc.huoyan.receipt.sdk.client.internal.aidl.face.RegisterResultParcel;
import cc.huoyan.receipt.sdk.client.internal.aidl.face.BaseResultParcel;
import cc.huoyan.receipt.sdk.client.internal.aidl.face.UserCountParcel;
import cc.huoyan.receipt.sdk.client.internal.aidl.face.UserDetailParcel;

// 仅声明收菜用到的方法。方法编号与 SDK 壳的完整契约一致。
@Descriptor(value = "cc.huoyan.face.app.aidl.ISdkCommService")
interface IFaceService {
    CapabilityParcel getCapabilities() = 0;
    StatusSnapshotParcel getStatus() = 1;
    FaceListParcel detectFace(in FrameParcel frame, int maxFaces) = 2;
    IdentityResultParcel identify(in FrameParcel frame) = 3;
    RegisterResultParcel register(in FrameParcel frame, long personId) = 4;
    BaseResultParcel forget(long personId) = 5;
    BaseResultParcel forgetByUid(long uid) = 6;
    UserCountParcel userCount() = 7;
    UserDetailParcel userDetail(long personId) = 8;
}
