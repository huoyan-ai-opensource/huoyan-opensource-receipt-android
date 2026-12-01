package cc.huoyan.receipt.sdk;

import java.util.ArrayList;
import java.util.List;

import cc.huoyan.receipt.domain.FaceEngine;
import cc.huoyan.receipt.sdk.client.HuoyanReceiptClient;
import cc.huoyan.receipt.sdk.client.SdkException;
import cc.huoyan.receipt.sdk.client.SdkFaceIdentity;
import cc.huoyan.receipt.sdk.client.SdkLearningPage;

/**
 * 把当前所选 SDK 通道的人脸底库命令适配成领域接口。
 */
public final class ReceiptFaceEngine implements FaceEngine {

    @Override
    public long register(byte[] rgb, int width, int height, long personId) throws Exception {
        try (HuoyanReceiptClient sdk = ReceiptSdk.open()) {
            return sdk.faceRegister(rgb, width, height, personId);
        }
    }

    @Override
    public Identity identify(byte[] rgb, int width, int height) throws Exception {
        try (HuoyanReceiptClient sdk = ReceiptSdk.open()) {
            SdkFaceIdentity identity = sdk.faceIdentify(rgb, width, height);
            if (identity == null) return new Identity(0, 0f, false);
            return new Identity(identity.getPersonId(), identity.getSimilarity(), identity.isMatched());
        }
    }

    @Override
    public List<Sample> samples(long personId) throws Exception {
        try (HuoyanReceiptClient sdk = ReceiptSdk.open()) {
            List<Sample> samples = new ArrayList<>();
            for (SdkLearningPage.Image image : sdk.faceUserSamples(personId)) {
                samples.add(new Sample(image.uid, image.available, image.url));
            }
            return samples;
        }
    }

    @Override
    public void forget(long personId) throws Exception {
        try (HuoyanReceiptClient sdk = ReceiptSdk.open()) {
            sdk.faceForget(personId);
        } catch (SdkException e) {
            if (!Integer.valueOf(-7).equals(e.getCode())) throw e;
        }
    }

    @Override
    public void forgetByUid(long uid) throws Exception {
        try (HuoyanReceiptClient sdk = ReceiptSdk.open()) {
            sdk.faceForgetByUid(uid);
        } catch (SdkException e) {
            if (!Integer.valueOf(-7).equals(e.getCode())) throw e;
        }
    }
}
