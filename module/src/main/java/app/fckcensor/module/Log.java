package app.fckcensor.module;

/** Лог модуля: в logcat с меткой FkCensor (adb logcat -s FkCensor). */
final class Log {
    static final String TAG = "FkCensor";

    private Log() {}

    static void i(String msg) {
        android.util.Log.i(TAG, msg);
    }

    static void e(String msg, Throwable t) {
        android.util.Log.e(TAG, msg + ": " + t, t);
    }
}
