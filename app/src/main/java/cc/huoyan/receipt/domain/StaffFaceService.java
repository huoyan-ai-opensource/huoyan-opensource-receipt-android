package cc.huoyan.receipt.domain;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 人脸样本由 SDK 按员工主键维护；本地缓存一个有效 UID 供人员列表显示录入状态。
 */
public final class StaffFaceService {
    private final StaffDirectory directory;
    private final FaceEngine engine;

    public StaffFaceService(StaffDirectory directory, FaceEngine engine) {
        this.directory = directory;
        this.engine = engine;
    }

    public Staff enroll(long staffId, byte[] rgb, int width, int height) throws Exception {
        Staff staff = activeStaff(staffId);
        if (rgb == null || width <= 0 || height <= 0)
            throw new IllegalArgumentException("人脸图像无效，请重新拍摄");
        if (staff.usesLegacyId()) checkedSamples(staff);
        long uid = engine.register(rgb, width, height, staffId);
        if (uid <= 0)
            throw new IllegalStateException("人脸底库注册失败，请重新拍摄");
        try {
            directory.updateFaceUid(staffId, uid);
        } catch (RuntimeException error) {
            try {
                engine.forgetByUid(uid);
            } catch (Exception rollback) {
                error.addSuppressed(rollback);
            }
            throw error;
        }
        return directory.staff(staffId);
    }

    public List<FaceEngine.Sample> samples(long staffId) throws Exception {
        Staff staff = activeStaff(staffId);
        List<FaceEngine.Sample> samples = checkedSamples(staff);
        saveSampleState(staff, samples);
        return samples;
    }

    public List<FaceEngine.Sample> removeSample(long staffId, long uid) throws Exception {
        Staff staff = activeStaff(staffId);
        List<FaceEngine.Sample> samples = checkedSamples(staff);
        for (FaceEngine.Sample sample : samples) {
            if (sample.uid == uid) {
                engine.forgetByUid(uid);
                break;
            }
        }
        List<FaceEngine.Sample> remaining = new ArrayList<>(samples);
        remaining.removeIf(sample -> sample.uid == uid);
        saveSampleState(staff, remaining);
        return remaining;
    }

    public List<FaceEngine.Sample> clearSamples(long staffId) throws Exception {
        Staff staff = activeStaff(staffId);
        if (staff.usesLegacyId()) checkedSamples(staff);
        engine.forget(staffId);
        directory.updateFaceUid(staffId, 0);
        return Collections.emptyList();
    }

    /**
     * 停用时保留档案行，供历史单据按 staff_id 追溯收菜人。
     */
    public void remove(long staffId) throws Exception {
        Staff staff = directory.staff(staffId);
        if (staff == null || !staff.active) return;
        if (staff.enrolled()) {
            if (staff.usesLegacyId()) checkedSamples(staff);
            engine.forget(staffId);
        }
        directory.deactivateStaff(staffId);
    }

    private Staff activeStaff(long staffId) {
        Staff staff = directory.staff(staffId);
        if (staff == null || !staff.active)
            throw new IllegalArgumentException("请选择在职员工");
        return staff;
    }

    private List<FaceEngine.Sample> checkedSamples(Staff staff) throws Exception {
        List<FaceEngine.Sample> samples = engine.samples(staff.id);
        if (staff.usesLegacyId() && !samples.isEmpty()) {
            for (FaceEngine.Sample sample : samples) {
                if (sample.uid == staff.faceUid) return samples;
            }
            throw new IllegalStateException("当前 SDK 中的人脸样本与本机档案不一致，请核对 SDK 连接");
        }
        return samples;
    }

    private void saveSampleState(Staff staff, List<FaceEngine.Sample> samples) {
        long uid = 0;
        for (FaceEngine.Sample sample : samples) {
            if (sample.uid == staff.faceUid) return;
            uid = sample.uid;
        }
        if (uid != staff.faceUid) directory.updateFaceUid(staff.id, uid);
    }
}
