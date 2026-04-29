package kr.co.mate.mate_api.global.logging;

import org.slf4j.Logger;

public class AppLog {

    public static void businessException(Logger log, String errorCode, String message, int status, Exception ex) {
        log.warn("[Business Exception] code={}, status={}, message={}", errorCode, status, message, ex);
    }

    public static void validationFailed(Logger log, String errorCode, int errorCount, String message) {
        log.warn("[Validation Failed] code={}, errorCount={}, message={}", errorCode, errorCount, message);
    }

    public static void methodNotAllowed(Logger log, String errorCode, String method) {
        log.warn("[Method Not Allowed] code={}, method={}", errorCode, method);
    }

    public static void resourceNotFound(Logger log, String errorCode, String resourcePath) {
        log.warn("[Resource Not Found] code={}, path={}", errorCode, resourcePath);
    }

    public static void unhandledException(Logger log, String errorCode, Exception ex) {
        log.error("[Unhandled Exception] code={}", errorCode, ex);
    }

    public static void info(Logger log, String eventCode, String message) {
        log.info("[{}] {}", eventCode, message);
    }

    public static void warn(Logger log, String eventCode, String message, Throwable ex) {
        if (ex != null) {
            log.warn("[{}] {}", eventCode, message, ex);
        } else {
            log.warn("[{}] {}", eventCode, message);
        }
    }

    public static void error(Logger log, String eventCode, String message, Throwable ex) {
        if (ex != null) {
            log.error("[{}] {}", eventCode, message, ex);
        } else {
            log.error("[{}] {}", eventCode, message);
        }
    }
}
