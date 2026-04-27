package kr.co.mate.mate_api.global.exception;

import kr.co.mate.mate_api.global.common.CommonResponse;
import kr.co.mate.mate_api.global.logging.AppLog;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.http.ResponseEntity;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.resource.NoResourceFoundException;

@Slf4j
@RestControllerAdvice
@RequiredArgsConstructor
public class GlobalExceptionHandler {

    private final MessageSource messageSource;

    @ExceptionHandler(MateException.class)
    public ResponseEntity<CommonResponse<Void>> handleMateException(MateException ex) {
        ErrorCode errorCode = ex.getErrorCode();
        String traceId = MDC.get("traceId");

        String i18nMessage = messageSource.getMessage(
                errorCode.getMessageKey(),
                null,
                errorCode.getMessage(),
                LocaleContextHolder.getLocale());

        AppLog.businessException(log, errorCode.getCode(), errorCode.getMessage(), errorCode.getHttpStatus().value(), ex);

        return ResponseEntity
                .status(errorCode.getHttpStatus())
                .body(CommonResponse.fail(errorCode.getCode(), i18nMessage, traceId));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<CommonResponse<Void>> handleValidationException(MethodArgumentNotValidException ex) {
        String traceId = MDC.get("traceId");
        ErrorCode errorCode = GlobalErrorCode.INVALID_INPUT_VALUE;

        String defaultI18nMessage = messageSource.getMessage(
                errorCode.getMessageKey(),
                null,
                errorCode.getMessage(),
                LocaleContextHolder.getLocale());

        String errorMessage = ex.getBindingResult()
                .getFieldErrors()
                .stream()
                .map(fe -> fe.getField() + ": " + fe.getDefaultMessage())
                .findFirst()
                .orElse(defaultI18nMessage);

        AppLog.validationFailed(log, errorCode.getCode(), ex.getBindingResult().getErrorCount(), errorMessage);

        return ResponseEntity
                .status(errorCode.getHttpStatus())
                .body(CommonResponse.fail(errorCode.getCode(), errorMessage, traceId));
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<CommonResponse<Void>> handleMethodNotAllowed(HttpRequestMethodNotSupportedException ex) {
        String traceId = MDC.get("traceId");
        ErrorCode errorCode = GlobalErrorCode.METHOD_NOT_ALLOWED;

        String i18nMessage = messageSource.getMessage(
                errorCode.getMessageKey(),
                null,
                errorCode.getMessage(),
                LocaleContextHolder.getLocale());

        AppLog.methodNotAllowed(log, errorCode.getCode(), ex.getMethod());

        return ResponseEntity
                .status(errorCode.getHttpStatus())
                .body(CommonResponse.fail(errorCode.getCode(), i18nMessage, traceId));
    }

    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<CommonResponse<Void>> handleNoResourceFound(NoResourceFoundException ex) {
        String traceId = MDC.get("traceId");
        ErrorCode errorCode = GlobalErrorCode.RESOURCE_NOT_FOUND;

        String i18nMessage = messageSource.getMessage(
                errorCode.getMessageKey(),
                null,
                errorCode.getMessage(),
                LocaleContextHolder.getLocale());

        AppLog.resourceNotFound(log, errorCode.getCode(), ex.getResourcePath());

        return ResponseEntity
                .status(errorCode.getHttpStatus())
                .body(CommonResponse.fail(errorCode.getCode(), i18nMessage, traceId));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<CommonResponse<Void>> handleException(Exception ex) {
        String traceId = MDC.get("traceId");
        ErrorCode errorCode = GlobalErrorCode.INTERNAL_SERVER_ERROR;

        String i18nMessage = messageSource.getMessage(
                errorCode.getMessageKey(),
                null,
                errorCode.getMessage(),
                LocaleContextHolder.getLocale());

        AppLog.unhandledException(log, errorCode.getCode(), ex);

        return ResponseEntity
                .status(errorCode.getHttpStatus())
                .body(CommonResponse.fail(errorCode.getCode(), i18nMessage, traceId));
    }
}
