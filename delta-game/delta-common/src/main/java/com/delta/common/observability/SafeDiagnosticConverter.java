package com.delta.common.observability;

import ch.qos.logback.classic.pattern.ThrowableHandlingConverter;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;

import java.util.regex.Pattern;

/** Last line of defense at both sinks. Don't try to partially parse/redact arbitrary provider payloads. */
public final class SafeDiagnosticConverter extends ThrowableHandlingConverter {
    private static final Pattern SENSITIVE = Pattern.compile(
            "(?i)(?:open[_-]?id|union[_-]?id|touser|phone(?:number)?|mobile|手机号|authorization|cookie|"
            + "(?:access[_-]?|refresh[_-]?|id[_-]?|api[_-]?)?token|password|passwd|secret|ticket|"
            + "api[_-]?key|access[_-]?key(?:id)?|session[_-]?key|private[_-]?key|id[_-]?card|email|signature)[\"']?\\s*[:=]"
            + "|[?&](?:code|state)=|\\bbearer\\s+\\S|-----BEGIN [A-Z ]*PRIVATE KEY-----"
            + "|(?<!\\d)(?:\\+?86[ -]?)?1[3-9]\\d{9}(?!\\d)|\\beyJ[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\."
            + "|(?<![\\w-])o[A-Za-z0-9_-]{27}(?![\\w-])");

    @Override
    public String convert(ILoggingEvent event) {
        String message = event.getFormattedMessage();
        if (message == null) message = "";
        StringBuilder safe = new StringBuilder(SENSITIVE.matcher(message).find()
                ? "[sensitive details omitted]" : message.replace('\r', ' ').replace('\n', ' '));
        // SQL/SDK/parser exceptions can put an entire request or a bare credential in the
        // message (including in nested causes). Keep types and call sites, never those messages.
        IThrowableProxy cause = event.getThrowableProxy();
        for (int i = 0; cause != null && i < 6; i++, cause = cause.getCause()) {
            safe.append(i == 0 ? " | " : " <- ").append(cause.getClassName());
            var frames = cause.getStackTraceElementProxyArray();
            if (frames != null && frames.length > 0) safe.append(' ').append(frames[0].getSTEAsString());
        }
        return safe.toString();
    }
}
