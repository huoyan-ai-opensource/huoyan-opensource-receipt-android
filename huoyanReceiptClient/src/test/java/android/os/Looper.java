package android.os;

/**
 * JVM 协议测试只模拟后台调用条件，不验证 Android 线程或消息队列。
 */
public final class Looper {
    private static final Looper MAIN = new Looper();

    private Looper() {
    }

    public static Looper myLooper() {
        return null;
    }

    public static Looper getMainLooper() {
        return MAIN;
    }
}
