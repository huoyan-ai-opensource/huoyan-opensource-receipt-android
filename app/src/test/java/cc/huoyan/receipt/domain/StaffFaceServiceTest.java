package cc.huoyan.receipt.domain;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.Before;
import org.junit.Test;

/**
 * 员工人脸样本的追加、核对、删除与停用。
 */
public class StaffFaceServiceTest {

    private static final byte[] FRAME = new byte[3 * 2 * 2];

    private MemoryDirectory directory;
    private RecordingEngine engine;
    private StaffFaceService service;

    @Before
    public void setUp() {
        directory = new MemoryDirectory();
        engine = new RecordingEngine();
        service = new StaffFaceService(directory, engine);
    }

    @Test
    public void 首次注册写入底库uid() throws Exception {
        long id = directory.addStaff("张三");
        engine.nextUid = 101L;

        Staff staff = service.enroll(id, FRAME, 2, 2);

        assertEquals(101L, staff.faceUid);
        assertTrue(staff.enrolled());
        assertEquals(List.of("register:101"), engine.calls);
    }

    @Test
    public void 继续学习追加样本且不撤销旧样本() throws Exception {
        long id = directory.addStaff("张三");
        directory.updateFaceUid(id, 88L);
        engine.nextUid = 99L;

        Staff staff = service.enroll(id, FRAME, 2, 2);

        assertEquals(99L, staff.faceUid);
        assertEquals(List.of("register:99"), engine.calls);
    }

    @Test
    public void 注册失败时旧uid保持不变() {
        long id = directory.addStaff("张三");
        directory.updateFaceUid(id, 88L);
        engine.registerFails = true;

        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> service.enroll(id, FRAME, 2, 2));

        assertEquals("底库不可用", error.getMessage());
        assertEquals(88L, directory.staff(id).faceUid);
        assertTrue(engine.calls.isEmpty());
    }

    @Test
    public void 删除样本失败时保留录入状态() {
        long id = directory.addStaff("张三");
        directory.updateFaceUid(id, 88L);
        engine.sampleUids = List.of(88L);
        engine.forgetFails = true;

        assertThrows(IllegalStateException.class, () -> service.removeSample(id, 88L));

        assertEquals(88L, directory.staff(id).faceUid);
        assertEquals(List.of("samples:" + id, "forgetByUid:88"), engine.calls);
    }

    @Test
    public void 删除缓存的样本后按剩余样本更新录入状态() throws Exception {
        long id = directory.addStaff("张三");
        directory.updateFaceUid(id, 88L);
        engine.sampleUids = List.of(77L, 88L);

        List<FaceEngine.Sample> remaining = service.removeSample(id, 88L);

        assertEquals(1, remaining.size());
        assertEquals(77L, remaining.get(0).uid);
        assertEquals(77L, directory.staff(id).faceUid);
        assertEquals(List.of("samples:" + id, "forgetByUid:88"), engine.calls);
    }

    @Test
    public void 刷新按SDK实际样本恢复可能未写回的录入状态() throws Exception {
        long id = directory.addStaff("张三");
        engine.sampleUids = List.of(77L);

        service.samples(id);
        assertEquals(77L, directory.staff(id).faceUid);

        engine.sampleUids = List.of();
        service.samples(id);
        assertFalse(directory.staff(id).enrolled());
    }

    @Test
    public void 旧员工主键须核对本地UID才可清空同编号样本() {
        long id = 1L;
        directory.rows.add(new Staff(id, "旧员工", 88L, true, 0L));
        engine.sampleUids = List.of(77L);

        assertThrows(IllegalStateException.class, () -> service.clearSamples(id));

        assertEquals(List.of("samples:" + id), engine.calls);
        assertEquals(88L, directory.staff(id).faceUid);
    }

    @Test
    public void 清空样本保留在职人员档案() throws Exception {
        long id = directory.addStaff("张三");
        directory.updateFaceUid(id, 88L);

        assertTrue(service.clearSamples(id).isEmpty());
        assertFalse(directory.staff(id).enrolled());
        assertTrue(directory.staff(id).active);
        assertEquals(List.of("forget:" + id), engine.calls);
    }

    @Test
    public void 删除先撤销全部样本再停用且保留档案行() throws Exception {
        long id = directory.addStaff("张三");
        directory.updateFaceUid(id, 77L);

        service.remove(id);

        Staff staff = directory.staff(id);
        assertFalse("停用而不删行，历史单据可追溯", staff.active);
        assertEquals(0L, staff.faceUid);
        assertEquals(List.of("forget:" + id), engine.calls);
        assertEquals(1, directory.staff().size());
    }

    @Test
    public void 非在职员工不允许录脸() {
        long id = directory.addStaff("张三");
        directory.deactivateStaff(id);

        assertThrows(IllegalArgumentException.class, () -> service.enroll(id, FRAME, 2, 2));
        assertTrue(engine.calls.isEmpty());
    }

    /** 内存版员工档案，替身 SQLite。 */
    private static final class MemoryDirectory implements StaffDirectory {
        private final List<Staff> rows = new ArrayList<>();

        @Override
        public List<Staff> staff() {
            return new ArrayList<>(rows);
        }

        @Override
        public Staff staff(long id) {
            for (Staff row : rows) if (row.id == id) return row;
            return null;
        }

        @Override
        public long addStaff(String name) {
            long id = Staff.newId();
            rows.add(new Staff(id, name, 0L, true, 0L));
            return id;
        }

        @Override
        public void renameStaff(long id, String name) {
            Staff row = staff(id);
            if (row != null) row.name = name;
        }

        @Override
        public void updateFaceUid(long id, long uid) {
            Staff row = staff(id);
            if (row != null) row.faceUid = uid;
        }

        @Override
        public void deactivateStaff(long id) {
            Staff row = staff(id);
            if (row != null) {
                row.active = false;
                row.faceUid = 0L;
            }
        }
    }

    /** 记录调用顺序的底库替身。 */
    private static final class RecordingEngine implements FaceEngine {
        private final List<String> calls = new ArrayList<>();
        private long nextUid = 1L;
        private boolean registerFails;
        private boolean forgetFails;
        private List<Long> sampleUids = List.of();

        @Override
        public long register(byte[] rgb, int width, int height, long personId) throws Exception {
            if (registerFails) throw new IllegalStateException("底库不可用");
            calls.add("register:" + nextUid);
            return nextUid;
        }

        @Override
        public Identity identify(byte[] rgb, int width, int height) {
            return new Identity(0L, 0f, false);
        }

        @Override
        public List<Sample> samples(long personId) {
            calls.add("samples:" + personId);
            List<Sample> samples = new ArrayList<>();
            for (long uid : sampleUids) samples.add(new Sample(uid, false, ""));
            return samples;
        }

        @Override
        public void forget(long personId) {
            calls.add("forget:" + personId);
        }

        @Override
        public void forgetByUid(long uid) throws Exception {
            calls.add("forgetByUid:" + uid);
            if (forgetFails) throw new IllegalStateException("撤销失败");
        }
    }
}
