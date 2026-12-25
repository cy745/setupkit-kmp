package dev.nativedesktop.gradle;

/** P1 接受的原生目标：Kotlin/Native 目标名与对应可执行标头。Linux 暂缓，不在此列。 */
public enum NativeTarget {
    WINDOWS("mingwX64", "PE x64"),
    MACOS("macosArm64", "Mach-O arm64");

    private final String kotlinTarget;
    private final String executableFormat;

    NativeTarget(String kotlinTarget, String executableFormat) {
        this.kotlinTarget = kotlinTarget;
        this.executableFormat = executableFormat;
    }

    /** 返回期望的 Kotlin/Native 目标；未知值返回 {@code null}。 */
    public static NativeTarget fromKotlinTarget(String value) {
        if (value == null) {
            return null;
        }
        for (NativeTarget target : values()) {
            if (target.kotlinTarget.equals(value)) {
                return target;
            }
        }
        return null;
    }

    public String kotlinTarget() {
        return kotlinTarget;
    }

    public String executableFormat() {
        return executableFormat;
    }

    public boolean isWindows() {
        return this == WINDOWS;
    }
}
