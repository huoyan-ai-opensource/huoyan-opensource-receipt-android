package android.content;

import android.content.pm.PackageManager;

/**
 * JVM 版本上报测试的最小宿主替身，不验证 Android 框架行为。
 */
public abstract class Context {
    public abstract Context getApplicationContext();

    public abstract String getPackageName();

    public abstract PackageManager getPackageManager();
}
