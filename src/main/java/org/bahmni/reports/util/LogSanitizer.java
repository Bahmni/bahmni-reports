package org.bahmni.reports.util;

import java.util.regex.Pattern;

/**
 * Makes request-derived or stored values safe to write to a log line. Control characters and the
 * Unicode line separators are replaced with "_", so a value cannot start a new log entry.
 */
public final class LogSanitizer {

    private static final Pattern CONTROL_OR_LINE_SEPARATOR = Pattern.compile("[\\p{Cntrl}\\u2028\\u2029]");

    private LogSanitizer() {
    }

    public static String sanitize(String value) {
        if (value == null) {
            return null;
        }
        return CONTROL_OR_LINE_SEPARATOR.matcher(value).replaceAll("_");
    }
}
