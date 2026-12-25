package dev.nativedesktop.gradle;

import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * 校验跨平台 zip payload 的相对文件名（正斜杠分隔）。根清单 manifest.txt 由框架写入，
 * 调用方只需传普通文件（如 {@code app.exe}），且一律不得传入根清单或同名目录（含大小写变体）。
 *
 * <p>规则：1..4096 项；路径 1..200 字符，每段 1..100 字符；字符集仅限 ASCII 字母、数字、
 * {@code _ - .} 和内部空格；段不得为空、不得以空格开头或结尾、不得以点结尾；拒绝 Windows
 * 保留设备名（含扩展名形式）；大小写不敏感地拒绝重名、目录大小写冲突（如 {@code Lib/a} 与
 * {@code lib/b}）以及文件与目录别名冲突。</p>
 */
final class PayloadNames {

    static final String MANIFEST = "manifest.txt";
    static final int MAX_ENTRIES = 4096;
    static final int MAX_PATH_LENGTH = 200;
    static final int MAX_SEGMENT_LENGTH = 100;

    private static final Set<String> DEVICE_NAMES = Set.of(
            "con", "prn", "aux", "nul",
            "com1", "com2", "com3", "com4", "com5", "com6", "com7", "com8", "com9",
            "lpt1", "lpt2", "lpt3", "lpt4", "lpt5", "lpt6", "lpt7", "lpt8", "lpt9");

    private PayloadNames() {
    }

    static void validate(Iterable<String> names) {
        if (names == null) {
            throw new IllegalArgumentException("payload 名称集合不得为 null");
        }
        // 排序键即小写变体，重复键保留首个原始写法用于诊断
        Map<String, String> originals = new TreeMap<>();
        Map<String, String> directories = new TreeMap<>();
        int count = 0;

        for (String name : names) {
            if (name == null) {
                throw new IllegalArgumentException("payload 名称不得为 null");
            }
            if (++count > MAX_ENTRIES) {
                throw new IllegalArgumentException("payload 条目数不得超过 " + MAX_ENTRIES);
            }
            String[] segments = validatePath(name);
            String key = name.toLowerCase(java.util.Locale.ROOT);
            String previous = originals.putIfAbsent(key, name);
            if (previous != null) {
                throw new IllegalArgumentException("payload 存在大小写重名: " + previous + " 与 " + name);
            }
            if (MANIFEST.equals(key)) {
                throw new IllegalArgumentException("payload 不得包含根清单，由框架写入: " + name);
            }
            StringBuilder prefix = new StringBuilder();
            for (int i = 0; i < segments.length - 1; i++) {
                prefix.append(segments[i]);
                String dirKey = prefix.toString().toLowerCase(java.util.Locale.ROOT);
                if (dirKey.equals(MANIFEST)) {
                    throw new IllegalArgumentException("payload 不得包含根清单同名目录: " + name);
                }
                String prior = directories.putIfAbsent(dirKey, prefix.toString());
                if (prior != null && !prior.contentEquals(prefix)) {
                    throw new IllegalArgumentException("payload 目录名大小写不一致: " + name);
                }
                prefix.append('/');
            }
        }
        if (count == 0) {
            throw new IllegalArgumentException("payload 条目数不得为空");
        }
        for (Map.Entry<String, String> entry : originals.entrySet()) {
            if (directories.containsKey(entry.getKey())) {
                throw new IllegalArgumentException("payload 存在文件与目录别名冲突: " + entry.getValue());
            }
        }
    }

    private static String[] validatePath(String name) {
        int length = name.length();
        if (length < 1 || length > MAX_PATH_LENGTH) {
            throw new IllegalArgumentException("payload 路径长度须为 " + MAX_PATH_LENGTH + " 字符以内: " + name);
        }
        if (name.charAt(0) == '/' || name.indexOf('\\') >= 0 || name.indexOf(':') >= 0) {
            throw new IllegalArgumentException("payload 路径不得为绝对路径或含反斜杠、冒号: " + name);
        }
        String[] segments = name.split("/", -1);
        for (String segment : segments) {
            validateSegment(segment, name);
        }
        return segments;
    }

    private static void validateSegment(String segment, String fullName) {
        if (segment.isEmpty()) {
            throw new IllegalArgumentException("payload 路径不得含空段: " + fullName);
        }
        if (segment.length() > MAX_SEGMENT_LENGTH) {
            throw new IllegalArgumentException("payload 路径段不得超过 " + MAX_SEGMENT_LENGTH + " 字符: " + fullName);
        }
        if (segment.charAt(0) == ' ' || segment.charAt(segment.length() - 1) == ' ') {
            throw new IllegalArgumentException("payload 路径段首尾不得为空格: " + fullName);
        }
        if (segment.charAt(segment.length() - 1) == '.') {
            throw new IllegalArgumentException("payload 路径段不得以点结尾: " + fullName);
        }
        for (int i = 0; i < segment.length(); i++) {
            char c = segment.charAt(i);
            boolean allowed = (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z')
                    || (c >= '0' && c <= '9') || c == '_' || c == '-' || c == '.' || c == ' ';
            if (!allowed) {
                throw new IllegalArgumentException("payload 路径含非法字符 '" + c + "': " + fullName);
            }
        }
        int dot = segment.indexOf('.');
        String stem = dot >= 0 ? segment.substring(0, dot) : segment;
        if (DEVICE_NAMES.contains(stem.stripTrailing().toLowerCase(java.util.Locale.ROOT))) {
            throw new IllegalArgumentException("payload 路径段为 Windows 设备名: " + fullName);
        }
    }
}
