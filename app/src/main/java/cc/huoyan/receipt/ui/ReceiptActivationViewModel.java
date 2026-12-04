package cc.huoyan.receipt.ui;

import cc.huoyan.receipt.R;

import android.os.Handler;
import android.os.Looper;

import androidx.lifecycle.ViewModel;

import cc.huoyan.receipt.ReceiptApplication;
import cc.huoyan.receipt.data.SPManager;
import cc.huoyan.receipt.sdk.client.HuoyanReceiptClient;
import cc.huoyan.receipt.sdk.client.SdkConfig;
import cc.huoyan.receipt.sdk.client.SdkDomain;
import cc.huoyan.receipt.sdk.client.SdkLicenseModel;

import java.util.List;
import java.util.Objects;

/**
 * 只在内存保留当前激活会话，后台数据源不持有页面。
 */
public final class ReceiptActivationViewModel extends ViewModel {
    final ReceiptActivationSession session = new ReceiptActivationSession(
            ReceiptApplication.getInstance().worker, new Handler(Looper.getMainLooper())::post,
            new ReceiptActivationSession.Data() {
                private SdkConfig queried;

                @Override
                public List<SdkLicenseModel> query(String code) throws Exception {
                    queried = SPManager.getInstance().getSdkConnection();
                    try (HuoyanReceiptClient sdk = client(queried)) {
                        return sdk.queryLicenseModels(SdkDomain.OBJECT, code);
                    }
                }

                @Override
                public void activate(String code, String model) throws Exception {
                    SdkConfig current = SPManager.getInstance().getSdkConnection();
                    if (queried == null || queried.isAidl() != current.isAidl()
                            || !Objects.equals(queried.getEndpoint(), current.getEndpoint()))
                        throw new IllegalStateException(ReceiptText.get(R.string.receipt_runtime_the_connection_changed_select_the_model_again));
                    try (HuoyanReceiptClient sdk = client(queried.withLanguage(current.getLanguage()))) {
                        sdk.activate(SdkDomain.OBJECT, code, model);
                    }
                }

                private HuoyanReceiptClient client(SdkConfig config) {
                    return new HuoyanReceiptClient(ReceiptApplication.getInstance(), config);
                }
            });

    @Override
    protected void onCleared() {
        session.destroy();
    }
}
