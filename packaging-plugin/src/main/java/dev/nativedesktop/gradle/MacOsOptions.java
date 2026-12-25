package dev.nativedesktop.gradle;

import org.gradle.api.provider.Property;

/** macOS 目标。P1 只接受 macosArm64；打包格式、签名与公证不在原型范围。 */
public abstract class MacOsOptions {
    public abstract Property<String> getTarget();

    public abstract Property<String> getBundleId();
}
