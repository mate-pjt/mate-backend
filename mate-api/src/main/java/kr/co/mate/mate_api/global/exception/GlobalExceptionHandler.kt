package kr.co.mate.mate_api.global.exception

import jakarta.servlet.http.HttpServletRequest
import jakarta.validation.ConstraintViolationException
import kr.co.mate.mate_api.global.common.CommonResponse
import kr.co.mate.mate_api.global.logging.AppLog
import org.slf4j.LoggerFactory
import org.slf4j.MDC
import org.springframework.context.MessageSource
import org.springframework.context.i18n.LocaleContextHolder
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.http.converter.HttpMessageNotReadableException
import org.springframework.validation.BindException
import org.springframework.web.HttpRequestMethodNotSupportedException
import org.springframework.web.bind.MethodArgumentNotValidException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException
import org.springframework.web.multipart.MaxUploadSizeExceededException
import org.springframework.web.multipart.MultipartException
import org.springframework.web.servlet.resource.NoResourceFoundException

@RestControllerAdvice
class GlobalExceptionHandler(
    private val messageSource: MessageSource,
) {
    companion object {
        private val log = LoggerFactory.getLogger(GlobalExceptionHandler::class.java)
        private val UPLOAD_SIZE_EXCEPTION_NAMES = setOf("FileSizeLimitExceededException", "SizeLimitExceededException")
        private const val PROCUREMENT_REPORT_UPLOAD_PATH = "/api/v1/admin/procurement-company-report-snapshots"
    }

    /** MateException을 공통 오류 응답으로 만들고 429의 명시적 대기시간에만 Retry-After를 설정한다. */
    @ExceptionHandler(MateException::class)
    fun handleMateException(ex: MateException): ResponseEntity<CommonResponse<Unit>> {
        val traceId = MDC.get("traceId")
        val errorCode = ex.errorCode

        val i18nMessage =
            messageSource.getMessage(
                errorCode.messageKey,
                null,
                errorCode.message,
                LocaleContextHolder.getLocale(),
            ) ?: errorCode.message

        AppLog.businessException(log, errorCode.code, errorCode.message, errorCode.httpStatus.value(), ex)

        val response =
            CommonResponse.fail<Unit>(errorCode.code, i18nMessage, traceId, ex.retryAfterSeconds)
        val builder = ResponseEntity.status(errorCode.httpStatus)
        if (errorCode.httpStatus == HttpStatus.TOO_MANY_REQUESTS && ex.retryAfterSeconds != null) {
            builder.header(HttpHeaders.RETRY_AFTER, ex.retryAfterSeconds.toString())
        }
        return builder.body(response)
    }

    /** request body Bean Validation 오류를 첫 field 정보로 기록하고 공통 입력 오류로 응답한다. */
    @ExceptionHandler(MethodArgumentNotValidException::class)
    fun handleValidationException(ex: MethodArgumentNotValidException): ResponseEntity<CommonResponse<Unit>> {
        val traceId = MDC.get("traceId")
        val errorCode = GlobalErrorCode.INVALID_INPUT_VALUE

        val defaultI18nMessage =
            messageSource.getMessage(
                errorCode.messageKey,
                null,
                errorCode.message,
                LocaleContextHolder.getLocale(),
            ) ?: errorCode.message

        val logMessage =
            ex.bindingResult
                .fieldErrors
                .firstOrNull()
                ?.let { "${it.field}: ${it.defaultMessage}" }
                ?: defaultI18nMessage

        AppLog.validationFailed(log, errorCode.code, ex.bindingResult.errorCount, logMessage)

        return ResponseEntity
            .status(errorCode.httpStatus)
            .body(CommonResponse.fail(errorCode.code, defaultI18nMessage, traceId))
    }

    /** method parameter 제약 위반을 기록하고 공통 입력 오류로 응답한다. */
    @ExceptionHandler(ConstraintViolationException::class)
    fun handleConstraintViolationException(ex: ConstraintViolationException): ResponseEntity<CommonResponse<Unit>> {
        val traceId = MDC.get("traceId")
        val errorCode = GlobalErrorCode.INVALID_INPUT_VALUE
        val i18nMessage =
            messageSource.getMessage(
                errorCode.messageKey,
                null,
                errorCode.message,
                LocaleContextHolder.getLocale(),
            ) ?: errorCode.message
        val logMessage =
            ex.constraintViolations
                .firstOrNull()
                ?.let { "${it.propertyPath}: ${it.message}" }
                ?: i18nMessage

        AppLog.validationFailed(log, errorCode.code, ex.constraintViolations.size, logMessage)

        return ResponseEntity
            .status(errorCode.httpStatus)
            .body(CommonResponse.fail(errorCode.code, i18nMessage, traceId))
    }

    /** 역직렬화할 수 없는 request body를 공통 입력 오류로 응답한다. */
    @ExceptionHandler(HttpMessageNotReadableException::class)
    fun handleHttpMessageNotReadable(ex: HttpMessageNotReadableException): ResponseEntity<CommonResponse<Unit>> {
        val traceId = MDC.get("traceId")
        val errorCode = GlobalErrorCode.INVALID_INPUT_VALUE

        AppLog.validationFailed(log, errorCode.code, 1, errorCode.message)

        return ResponseEntity
            .status(errorCode.httpStatus)
            .body(CommonResponse.fail(errorCode.code, errorCode.message, traceId))
    }

    /** query·path binding 실패를 공통 입력 오류로 응답한다. */
    @ExceptionHandler(BindException::class, MethodArgumentTypeMismatchException::class)
    fun handleQueryBindingException(ex: Exception): ResponseEntity<CommonResponse<Unit>> {
        val traceId = MDC.get("traceId")
        val errorCode = GlobalErrorCode.INVALID_INPUT_VALUE

        AppLog.validationFailed(log, errorCode.code, 1, errorCode.message)

        return ResponseEntity
            .status(errorCode.httpStatus)
            .body(CommonResponse.fail(errorCode.code, errorCode.message, traceId))
    }

    /** 조달 보고서 multipart 오류만 raw 정보 없이 400/413으로 바꾸고 다른 경로의 기존 500 계약은 유지한다. */
    @ExceptionHandler(MultipartException::class)
    fun handleMultipartException(
        ex: MultipartException,
        request: HttpServletRequest,
    ): ResponseEntity<CommonResponse<Unit>> {
        if (request.requestURI != PROCUREMENT_REPORT_UPLOAD_PATH) return handleException(ex)
        val traceId = MDC.get("traceId")
        val errorCode =
            if (ex is MaxUploadSizeExceededException || ex.hasUploadSizeCause()) {
                ProcurementCompanyReportErrorCode.LIMIT_EXCEEDED
            } else {
                ProcurementCompanyReportErrorCode.INVALID_REPORT_FORMAT
            }
        AppLog.validationFailed(log, errorCode.code, 1, errorCode.message)
        return ResponseEntity
            .status(errorCode.httpStatus)
            .body(CommonResponse.fail(errorCode.code, errorCode.message, traceId))
    }

    /** 지원하지 않는 HTTP method 요청을 공통 method 오류로 응답한다. */
    @ExceptionHandler(HttpRequestMethodNotSupportedException::class)
    fun handleMethodNotAllowed(ex: HttpRequestMethodNotSupportedException): ResponseEntity<CommonResponse<Unit>> {
        val traceId = MDC.get("traceId")
        val errorCode = GlobalErrorCode.METHOD_NOT_ALLOWED

        val i18nMessage =
            messageSource.getMessage(
                errorCode.messageKey,
                null,
                errorCode.message,
                LocaleContextHolder.getLocale(),
            ) ?: errorCode.message

        AppLog.methodNotAllowed(log, errorCode.code, ex.method ?: "UNKNOWN")

        return ResponseEntity
            .status(errorCode.httpStatus)
            .body(CommonResponse.fail(errorCode.code, i18nMessage, traceId))
    }

    /** 매핑되지 않은 resource 요청을 공통 미발견 오류로 응답한다. */
    @ExceptionHandler(NoResourceFoundException::class)
    fun handleNoResourceFound(ex: NoResourceFoundException): ResponseEntity<CommonResponse<Unit>> {
        val traceId = MDC.get("traceId")
        val errorCode = GlobalErrorCode.RESOURCE_NOT_FOUND

        val i18nMessage =
            messageSource.getMessage(
                errorCode.messageKey,
                null,
                errorCode.message,
                LocaleContextHolder.getLocale(),
            ) ?: errorCode.message

        AppLog.resourceNotFound(log, errorCode.code, ex.resourcePath)

        return ResponseEntity
            .status(errorCode.httpStatus)
            .body(CommonResponse.fail(errorCode.code, i18nMessage, traceId))
    }

    /** 구체 처리기가 다루지 못한 예외를 인증 원문이 드러나지 않는 로그와 내부 오류 응답으로 마무리한다. */
    @ExceptionHandler(Exception::class)
    fun handleException(ex: Exception): ResponseEntity<CommonResponse<Unit>> {
        val traceId = MDC.get("traceId")
        val errorCode = GlobalErrorCode.INTERNAL_SERVER_ERROR

        val i18nMessage =
            messageSource.getMessage(
                errorCode.messageKey,
                null,
                errorCode.message,
                LocaleContextHolder.getLocale(),
            ) ?: errorCode.message

        AppLog.unhandledException(log, errorCode.code, ex)

        return ResponseEntity
            .status(errorCode.httpStatus)
            .body(CommonResponse.fail(errorCode.code, i18nMessage, traceId))
    }

    private fun Throwable.hasUploadSizeCause(): Boolean {
        var current: Throwable? = this
        while (current != null) {
            if (current.javaClass.simpleName in UPLOAD_SIZE_EXCEPTION_NAMES) return true
            current = current.cause
        }
        return false
    }
}
