package android.content.pm;

/**
 * JVM 版本查询夹具，仅模拟成功查询及找不到宿主包。
 */
public abstract class PackageManager {
    public abstract PackageInfo getPackageInfo(String packageName, int flags) throws NameNotFoundException;

    public static final class NameNotFoundException extends Exception {
        public NameNotFoundException(String packageName) {
            super(packageName);
        }
    }
}
