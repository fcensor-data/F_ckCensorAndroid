package app.fckcensor.module;

import java.util.ArrayDeque;

/** Лог модуля: в logcat с меткой FkCensor (adb logcat -s FkCensor) и последние строки — для отчёта о падении. */
final class Log {
    static final String TAG = "FkCensor";
    private static final int KEEP = 40;
    private static final ArrayDeque<String> last = new ArrayDeque<>();

    private Log() {}

    static void i(String msg) {
        android.util.Log.i(TAG, msg);
        keep(msg);
    }

    static void e(String msg, Throwable t) {
        android.util.Log.e(TAG, msg + ": " + t, t);
        keep("! " + msg + ": " + t);
    }

    private static void keep(String msg) {
        synchronized (last) {
            if (last.size() >= KEEP) last.removeFirst();
            last.addLast(msg.length() > 300 ? msg.substring(0, 300) + "…" : msg);
        }
    }

    static String recent() {
        StringBuilder sb = new StringBuilder();
        synchronized (last) {
            for (String s : last) sb.append(s).append('\n');
        }
        return sb.toString();
    }
}
