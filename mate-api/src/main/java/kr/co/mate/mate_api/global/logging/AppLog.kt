package kr.co.mate.mate_api.global.logging

import org.slf4j.Logger

object AppLog {
    /**
     * 분류된 업무 오류를 4xx는 WARN, 5xx는 ERROR로 기록한다. 기존 MDC의 traceId는 변경하지 않는다.
     * @param log 현재 예외 처리 경계의 로거
     * @param errorCode 신뢰한 ErrorCode의 고정 코드
     * @param message 신뢰한 ErrorCode.message 상수만 허용한다. 예외 메시지나 요청 원문을 넘기면 안 된다.
     * @param status ErrorCode가 정한 HTTP 오류 상태. 500~599만 ERROR이며 나머지는 WARN이다.
     * @param ex 종류와 제한된 발생 위치를 선별할 예외. 원문과 Throwable 객체는 로거에 넘기지 않는다.
     */
    @JvmStatic
    fun businessException(
        log: Logger,
        errorCode: String,
        message: String,
        status: Int,
        ex: Exception,
    ) {
        val summary = ExceptionLogSummary.render(ex)
        val format = "[Business Exception] code={}, status={}, message={}, exceptionSummary={}"
        if (status in 500..599) {
            log.error(format, errorCode, status, message, summary)
        } else {
            log.warn(format, errorCode, status, message, summary)
        }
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

    /**
     * 미분류 내부 오류를 원문 없이 ERROR로 기록한다. 기존 MDC의 traceId는 그대로 사용한다.
     * @param log 현재 예외 처리 경계의 로거
     * @param errorCode 신뢰한 ErrorCode의 고정 내부 오류 코드
     * @param ex 종류와 제한된 발생 위치만 남길 예외. 메시지·원인 원문·Throwable 객체는 기록하지 않는다.
     */
    @JvmStatic
    fun unhandledException(
        log: Logger,
        errorCode: String,
        ex: Exception,
    ) {
        log.error("[Unhandled Exception] code={}, exceptionSummary={}", errorCode, ExceptionLogSummary.render(ex))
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
