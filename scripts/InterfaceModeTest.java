package app.fckcensor.module;

/** Автономная проверка правил. Не требует телефона, Android SDK и Xposed. */
public final class InterfaceModeTest {
    public static void main(String[] args) {
        equal(InterfaceMode.AUTO, InterfaceMode.read(null));
        equal(InterfaceMode.AUTO, InterfaceMode.read("unknown"));
        for (InterfaceMode mode : InterfaceMode.values()) {
            equal(mode, InterfaceMode.read(mode.name()));
            equal(null, mode.override(null));
            equal(null, mode.override("AndroidMainScreenNavigation"));
            equal(null, mode.override("androidNewWaveEntryPoint"));
            equal(null, mode.override("androidNewTabBar_NotReady"));
        }
        for (String key : new String[]{"androidNewTabBar", "androidNewWaveTab"}) {
            equal(null, InterfaceMode.AUTO.override(key));
            equal("default", InterfaceMode.OLD.override(key));
            equal("on", InterfaceMode.NEW.override(key));
        }
        System.out.println("InterfaceModeTest OK");
    }

    private static void equal(Object expected, Object actual) {
        if (!java.util.Objects.equals(expected, actual)) {
            throw new AssertionError("expected " + expected + ", got " + actual);
        }
    }
}
