package dev.nativedesktop.gradle;

import org.gradle.api.provider.Property;

/** 应用身份与展示信息。版本号为正 Long，展示版本不用于排序。 */
public abstract class NativeApplication {
    /** 应用 ID，须为反向域名形式。 */
    public abstract Property<String> getId();

    public abstract Property<String> getDisplayName();

    public abstract Property<String> getVersionName();

    /** Optional fixed HTTPS landing page, compiled into the maintenance helper. */
    public abstract Property<String> getDownloadPage();

    /** 正 Long 构建号，用于隔离输出与排序。 */
    public abstract Property<Long> getBuildNumber();
}
