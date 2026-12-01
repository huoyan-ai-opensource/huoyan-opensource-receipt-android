package cc.huoyan.receipt.domain;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

public final class StaffAvatarSampleTest {
    @Test
    public void appendedLearningDoesNotReplaceTheFirstAvatar() {
        FaceEngine.Sample first = new FaceEngine.Sample(7, true, "http://127.0.0.1/images/7");
        FaceEngine.Sample newer = new FaceEngine.Sample(12, true, "http://127.0.0.1/images/12");
        assertSame(first, StaffAvatarSample.oldest(Arrays.asList(newer, first)));
    }

    @Test
    public void missingFirstImageDoesNotSubstituteANewerFace() {
        FaceEngine.Sample first = new FaceEngine.Sample(7, false, "");
        FaceEngine.Sample newer = new FaceEngine.Sample(12, true, "http://127.0.0.1/images/12");
        assertSame(first, StaffAvatarSample.oldest(Arrays.asList(first, newer)));
        assertNull(StaffAvatarSample.oldest(Collections.emptyList()));
    }

    @Test
    public void deletingFirstSampleUsesTheEarliestRemainingLearning() {
        FaceEngine.Sample second = new FaceEngine.Sample(8, true, "http://127.0.0.1/images/8");
        FaceEngine.Sample newer = new FaceEngine.Sample(12, true, "http://127.0.0.1/images/12");
        assertSame(second, StaffAvatarSample.oldest(Arrays.asList(newer, second)));
    }
}
