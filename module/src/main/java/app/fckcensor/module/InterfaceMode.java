package app.fckcensor.module;

enum InterfaceMode {
    AUTO("Автоматически", null),
    OLD("Старый интерфейс", "default"),
    NEW("Новый интерфейс", "on");

    final String label;
    private final String group;

    InterfaceMode(String label, String group) {
        this.label = label;
        this.group = group;
    }

    static InterfaceMode read(String saved) {
        for (InterfaceMode mode : values()) {
            if (mode.name().equals(saved)) return mode;
        }
        return AUTO;
    }

    // В #178gpr новая вкладка Волны сама включает новую панель (lrm.invoke).
    String override(String experiment) {
        if ("androidNewWaveTab".equals(experiment) || "androidNewTabBar".equals(experiment)) {
            return group;
        }
        return null;
    }
}
