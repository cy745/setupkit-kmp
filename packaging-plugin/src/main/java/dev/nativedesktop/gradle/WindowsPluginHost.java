package dev.nativedesktop.gradle;

import org.gradle.api.tasks.Input;

/** One explicitly shared import within a private Windows plugin tree. All paths are payload-relative. */
public record WindowsPluginHost(String pluginDirectory, String hostDll, String sharedDll) {
    @Input public String getPluginDirectory() { return pluginDirectory; }
    @Input public String getHostDll() { return hostDll; }
    @Input public String getSharedDll() { return sharedDll; }
}
