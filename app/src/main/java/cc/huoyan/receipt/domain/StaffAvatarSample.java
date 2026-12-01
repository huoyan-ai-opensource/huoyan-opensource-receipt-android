package cc.huoyan.receipt.domain;

import java.util.List;

/**
 * 员工头像固定使用最早仍保留的学习样本，不随追加学习换图。
 */
public final class StaffAvatarSample {
    private StaffAvatarSample() {
    }

    public static FaceEngine.Sample oldest(List<FaceEngine.Sample> samples) {
        FaceEngine.Sample oldest = null;
        // SDK 注册返回自增 UID，userDetail 也约定按 UID 升序返回。
        for (FaceEngine.Sample sample : samples) {
            if (sample != null && sample.uid > 0 && (oldest == null || sample.uid < oldest.uid))
                oldest = sample;
        }
        return oldest;
    }
}
