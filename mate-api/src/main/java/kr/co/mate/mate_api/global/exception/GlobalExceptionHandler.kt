package kr.co.mate.mate_api.global.exception

import jakarta.validation.ConstraintViolationException
import kr.co.mate.mate_api.global.common.CommonResponse
import kr.co.mate.mate_api.global.logging.AppLog
import org.slf4j.LoggerFactory
import org.slf4j.MDC
import org.springframework.context.MessageSource
import org.springframework.context.i18n.LocaleContextHolder
import org.springframework.http.ResponseEntity
import org.springframework.http.converter.HttpMessageNotReadableException
import org.springframework.validation.BindException
import org.springframework.web.HttpRequestMethodNotSupportedException
import org.springframework.web.bind.MethodArgumentNotValidException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException
import org.springframework.web.servlet.resource.NoResourceFoundException

@RestControllerAdvice
class GlobalExceptionHandler(
    private val messageSource: MessageSource,
) {
    companion object {
        private val log = LoggerFactory.getLogger(GlobalExceptionHandler::class.java)
    }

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

        return ResponseEntity
            .status(errorCode.httpStatus)
            .body(CommonResponse.fail(errorCode.code, i18nMessage, traceId))
    }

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

    @ExceptionHandler(HttpMessageNotReadableException::class)
    fun handleHttpMessageNotReadable(ex: HttpMessageNotReadableException): ResponseEntity<CommonResponse<Unit>> {
        val traceId = MDC.get("traceId")
        val errorCode = GlobalErrorCode.INVALID_INPUT_VALUE

        AppLog.validationFailed(log, errorCode.code, 1, errorCode.message)

        return ResponseEntity
            .status(errorCode.httpStatus)
            .body(CommonResponse.fail(errorCode.code, errorCode.message, traceId))
    }

    @ExceptionHandler(BindException::class, MethodArgumentTypeMismatchException::class)
    fun handleQueryBindingException(ex: Exception): ResponseEntity<CommonResponse<Unit>> {
        val traceId = MDC.get("traceId")
        val errorCode = GlobalErrorCode.INVALID_INPUT_VALUE

        AppLog.validationFailed(log, errorCode.code, 1, errorCode.message)

        return ResponseEntity
            .status(errorCode.httpStatus)
            .body(CommonResponse.fail(errorCode.code, errorCode.message, traceId))
    }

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
}
