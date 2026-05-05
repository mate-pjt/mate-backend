package kr.co.mate.mate_api.global.logging

import org.slf4j.Logger

object AppLog {
    @JvmStatic
    fun businessException(
        log: Logger,
        errorCode: String,
        message: String,
        status: Int,
        ex: Exception,
    ) {
        log.warn("[Business Exception] code={}, status={}, message={}", errorCode, status, message, ex)
    }

    @JvmStatic
    fun validationFailed(
        log: Logger,
        errorCode: String,
        errorCount: Int,
        message: String,
    ) {
        log.warn("[Validation Failed] code={}, errorCount={}, message={}", errorCode, errorCount, message)
    }

    @JvmStatic
    fun methodNotAllowed(
        log: Logger,
        errorCode: String,
        method: String,
    ) {
        log.warn("[Method Not Allowed] code={}, method={}", errorCode, method)
    }

    @JvmStatic
    fun resourceNotFound(
        log: Logger,
        errorCode: String,
        resourcePath: String,
    ) {
        log.warn("[Resource Not Found] code={}, path={}", errorCode, resourcePath)
    }

    @JvmStatic
    fun unhandledException(
        log: Logger,
        errorCode: String,
        ex: Exception,
    ) {
        log.error("[Unhandled Exception] code={}", errorCode, ex)
    }

    @JvmStatic
    fun info(
        log: Logger,
        eventCode: String,
        message: String,
    ) {
        log.info("[{}] {}", eventCode, message)
    }

    @JvmStatic
    fun warn(
        log: Logger,
        eventCode: String,
        message: String,
        ex: Throwable? = null,
    ) {
        if (ex != null) {
            log.warn("[{}] {}", eventCode, message, ex)
        } else {
            log.warn("[{}] {}", eventCode, message)
        }
    }

    @JvmStatic
    fun error(
        log: Logger,
        eventCode: String,
        message: String,
        ex: Throwable? = null,
    ) {
        if (ex != null) {
            log.error("[{}] {}", eventCode, message, ex)
        } else {
            log.error("[{}] {}", eventCode, message)
        }
    }
}
