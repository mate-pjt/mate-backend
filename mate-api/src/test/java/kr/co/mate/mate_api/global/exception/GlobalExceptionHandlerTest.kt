package kr.co.mate.mate_api.global.exception

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import jakarta.validation.ConstraintViolationException
import jakarta.validation.Validation
import jakarta.validation.constraints.Min
import kr.co.mate.mate_api.global.common.CommonResponse
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import org.slf4j.MDC
import org.springframework.context.annotation.Profile
import org.springframework.context.i18n.LocaleContext
import org.springframework.context.i18n.LocaleContextHolder
import org.springframework.context.support.StaticMessageSource
import org.springframework.core.MethodParameter
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpMethod
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.validation.BeanPropertyBindingResult
import org.springframework.validation.BindException
import org.springframework.validation.FieldError
import org.springframework.web.HttpRequestMethodNotSupportedException
import org.springframework.web.bind.MethodArgumentNotValidException
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.multipart.MaxUploadSizeExceededException
import org.springframework.web.multipart.MultipartException
import org.springframework.web.servlet.resource.NoResourceFoundException
import tools.jackson.databind.json.JsonMapper
import java.util.Locale

class GlobalExceptionHandlerTest {
    private val exceptionHandler: GlobalExceptionHandler
    private val logger = LoggerFactory.getLogger(GlobalExceptionHandler::class.java) as Logger
    private val captured =
        object : ListAppender<ILoggingEvent>() {
            override fun append(event: ILoggingEvent) {
                event.prepareForDeferredProcessing()
                super.append(event)
            }
        }
    private var originalMdc: Map<String, String>? = null
    private var originalLocaleContext: LocaleContext? = null

    @BeforeEach
    fun observeCommonHandler() {
        originalMdc = MDC.getCopyOfContextMap()
        originalLocaleContext = LocaleContextHolder.getLocaleContext()
        MDC.clear()
        captured.start()
        logger.addAppender(captured)
        logger.warn("synthetic-handler-observer-ready")
        assertThat(captured.list.single().formattedMessage).isEqualTo("synthetic-handler-observer-ready")
    }

    @AfterEach
    fun restoreCommonHandlerObservation() {
        logger.detachAppender(captured)
        captured.stop()
        MDC.clear()
        originalMdc?.let(MDC::setContextMap)
        LocaleContextHolder.setLocaleContext(originalLocaleContext)
    }

    init {
        val messageSource = StaticMessageSource()
        this.exceptionHandler = GlobalExceptionHandler(messageSource)
    }

    @Test
    @DisplayName("MateException 발생 시 정의된 ErrorCode 스펙으로 응답한다")
    fun handleMateException() {
        val exception = MateException(GlobalErrorCode.FORBIDDEN)

        val response: ResponseEntity<CommonResponse<Unit>> = exceptionHandler.handleMateException(exception)

        assertThat(response.statusCode).isEqualTo(HttpStatus.FORBIDDEN)
        assertThat(response.body).isNotNull()
        assertThat(response.body?.isSuccess).isFalse()
        assertThat(response.body?.code).isEqualTo(GlobalErrorCode.FORBIDDEN.code)
        assertThat(response.body?.message).isEqualTo(GlobalErrorCode.FORBIDDEN.message)
    }

    @Test
    fun `429 with retry seconds exposes header and optional response field only`() {
        val response =
            exceptionHandler.handleMateException(
                MateException(NaraApiErrorCode.API_RATE_LIMIT_EXCEEDED, 42),
            )

        assertThat(response.headers.getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("42")
        assertThat(response.body?.retryAfterSeconds).isEqualTo(42)

        val forbidden = exceptionHandler.handleMateException(MateException(GlobalErrorCode.FORBIDDEN))
        assertThat(forbidden.headers.getFirst(HttpHeaders.RETRY_AFTER)).isNull()
        assertThat(forbidden.body?.retryAfterSeconds).isNull()
    }

    @Test
    @DisplayName("지원하지 않는 HTTP 메서드 호출 시 405 상태 코드로 응답한다")
    fun handleMethodNotAllowedException() {
        val exception = HttpRequestMethodNotSupportedException("POST")

        val response: ResponseEntity<CommonResponse<Unit>> = exceptionHandler.handleMethodNotAllowed(exception)

        assertThat(response.statusCode).isEqualTo(HttpStatus.METHOD_NOT_ALLOWED)
        assertThat(response.body).isNotNull()
        assertThat(response.body?.code).isEqualTo(GlobalErrorCode.METHOD_NOT_ALLOWED.code)
    }

    @Test
    @DisplayName("존재하지 않는 URL 호출 시 404 상태 코드로 응답한다")
    fun handleNoResourceFoundException() {
        val exception = NoResourceFoundException(HttpMethod.GET, "/not-found", "/not-found")

        val response: ResponseEntity<CommonResponse<Unit>> = exceptionHandler.handleNoResourceFound(exception)

        assertThat(response.statusCode).isEqualTo(HttpStatus.NOT_FOUND)
        assertThat(response.body).isNotNull()
        assertThat(response.body?.code).isEqualTo(GlobalErrorCode.RESOURCE_NOT_FOUND.code)
    }

    @Test
    @DisplayName("처리되지 않은 예외(Exception) 발생 시 500 상태 코드로 응답한다")
    fun handleUnhandledException() {
        val exception = RuntimeException("의도되지 않은 예외")

        val response: ResponseEntity<CommonResponse<Unit>> = exceptionHandler.handleException(exception)

        assertThat(response.statusCode).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR)
        assertThat(response.body).isNotNull()
        assertThat(response.body?.code).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR.code)
    }

    @Test
    fun handleMateException_privateDetail_localizesResponseButLogsOnlyFixedMessageAtWarn() {
        val handler = localizedHandler()
        MDC.put("traceId", "synthetic-handler-trace")
        MDC.put("syntheticOther", "retained")
        val before = MDC.getCopyOfContextMap()
        val exception = MateException(GlobalErrorCode.FORBIDDEN, PRIVATE_TEXT)
        exception.initCause(IllegalStateException(PRIVATE_TEXT))
        val response = handler.handleMateException(exception)
        assertResponse(response, 403, "C005", "synthetic-localized-C005")
        assertThat(response.body?.traceId).isEqualTo("synthetic-handler-trace")
        assertThat(MDC.getCopyOfContextMap()).isEqualTo(before)
        val event = assertSafeLog(Level.WARN, "[Business Exception]", "MateException")
        assertThat(event.argumentArray[2]).isEqualTo("접근 권한이 없습니다.")
        assertThat(event.formattedMessage.contains("synthetic-localized-C005")).isFalse()
        MDC.clear()
        assertThat(event.mdcPropertyMap).isEqualTo(before)
    }

    @Test
    fun handleMateException_knownServerErrors_keepExactCodeAndErrorLevel() {
        val handler = localizedHandler()
        for ((error, http, code) in listOf(
            Triple(GlobalErrorCode.INTERNAL_SERVER_ERROR, 500, "C006"),
            Triple(NaraApiErrorCode.API_SERVER_ERROR, 503, "N001"),
        )) {
            captured.list.clear()
            val response = handler.handleMateException(MateException(error, PRIVATE_TEXT))
            assertResponse(response, http, code, "synthetic-localized-$code")
            assertThat(captured.list).hasSize(1)
            assertThat(assertSafeLog(Level.ERROR, "[Business Exception]", "MateException").argumentArray.first()).isEqualTo(code)
        }
    }

    @Test
    fun handleException_runtimeAndChecked_keepSafeLocalizedInternalError() {
        val handler = localizedHandler()
        for (exception in listOf(IllegalStateException(PRIVATE_TEXT), Exception(PRIVATE_TEXT))) {
            captured.list.clear()
            exception.initCause(IllegalArgumentException(PRIVATE_TEXT))
            val response = handler.handleException(exception)
            assertResponse(response, 500, "C006", "synthetic-localized-C006")
            assertThat(captured.list).hasSize(1)
            assertSafeLog(Level.ERROR, "[Unhandled Exception]", exception.javaClass.name)
        }
    }

    @Test
    fun handleMateException_retryHeaderAndBody_preserveDistinctExistingConditions() {
        val absent = exceptionHandler.handleMateException(MateException(NaraApiErrorCode.API_RATE_LIMIT_EXCEEDED))
        assertThat(absent.statusCode.value()).isEqualTo(429)
        assertThat(absent.body?.code).isEqualTo("N002")
        assertThat(absent.headers.getFirst(HttpHeaders.RETRY_AFTER)).isNull()
        assertThat(absent.body?.retryAfterSeconds).isNull()
        val non429 = exceptionHandler.handleMateException(MateException(GlobalErrorCode.FORBIDDEN, 42))
        assertThat(non429.statusCode.value()).isEqualTo(403)
        assertThat(non429.headers.getFirst(HttpHeaders.RETRY_AFTER)).isNull()
        assertThat(non429.body?.retryAfterSeconds).isEqualTo(42)
    }

    @Test
    fun resolution_bodyQueryPathAndBindFailures_areInputErrorsNotCatchAll() {
        val mvc = MockMvcBuilders.standaloneSetup(SyntheticController()).setControllerAdvice(localizedHandler()).build()
        val requests =
            listOf(
                post("/synthetic/body").contentType("application/json").content("{"),
                get("/synthetic/binding/not-a-long").queryParam("size", "1"),
                get("/synthetic/binding/1").queryParam("size", "not-an-int"),
                get("/synthetic/failure/bind"),
            )
        for (request in requests) {
            mvc
                .perform(request)
                .andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.code").value("C001"))
                .andExpect(jsonPath("$.message").value("잘못된 입력값입니다."))
                .andExpect(jsonPath("$.traceId").doesNotExist())
                .andExpect(jsonPath("$.retryAfterSeconds").doesNotExist())
        }
    }

    @Test
    fun handleValidation_beanAndConstraintFailures_keepLocalizedInputClassification() {
        val handler = localizedHandler()
        val binding = BeanPropertyBindingResult(mapOf("number" to 0), "synthetic")
        binding.addError(FieldError("synthetic", "number", "synthetic-validation-message"))
        val parameter = MethodParameter(SyntheticController::class.java.getDeclaredMethod("body", Map::class.java), 0)
        val bean = handler.handleValidationException(MethodArgumentNotValidException(parameter, binding))
        assertResponse(bean, 400, "C001", "synthetic-localized-C001")
        Validation.buildDefaultValidatorFactory().use { factory ->
            val violations = factory.validator.validate(ValidatedInput(0))
            assertThat(violations).hasSize(1)
            val constraint = handler.handleConstraintViolationException(ConstraintViolationException(violations))
            assertResponse(constraint, 400, "C001", "synthetic-localized-C001")
        }
    }

    @Test
    fun handleMethodAndResourceFailures_preserveLocalizedPublicClassification() {
        val handler = localizedHandler()
        val method = handler.handleMethodNotAllowed(HttpRequestMethodNotSupportedException("POST"))
        assertResponse(method, 405, "C002", "synthetic-localized-C002")
        val exception = NoResourceFoundException(HttpMethod.GET, "/synthetic/missing", "/synthetic/missing")
        assertResponse(handler.handleNoResourceFound(exception), 404, "C003", "synthetic-localized-C003")
    }

    @Test
    fun handleMultipart_exactUploadPath_preservesInvalidSizeAndFallbackClassification() {
        val upload = MockHttpServletRequest().apply { requestURI = "/api/v1/admin/procurement-company-report-snapshots" }
        val invalid = exceptionHandler.handleMultipartException(MultipartException(PRIVATE_TEXT), upload)
        assertResponse(invalid, 400, "PROCUREMENT_REPORT_INVALID_FORMAT", ProcurementCompanyReportErrorCode.INVALID_REPORT_FORMAT.message)
        for (exception in listOf(MaxUploadSizeExceededException(1), MultipartException(PRIVATE_TEXT, FileSizeLimitExceededException()))) {
            val size = exceptionHandler.handleMultipartException(exception, upload)
            assertResponse(size, 413, "PROCUREMENT_REPORT_LIMIT_EXCEEDED", ProcurementCompanyReportErrorCode.LIMIT_EXCEEDED.message)
        }
        val other = MockHttpServletRequest().apply { requestURI = "/api/v1/admin/procurement-company-report-snapshots/other" }
        val fallback = exceptionHandler.handleMultipartException(MaxUploadSizeExceededException(1), other)
        assertResponse(fallback, 500, "C006", "서버 내부 오류가 발생했습니다.")
        assertSafeLog(Level.ERROR, "[Unhandled Exception]", "MaxUploadSizeExceededException")
    }

    @Test
    fun resolution_businessAndUnhandledErrors_preserveMdcAndOmitAbsentOptionalFields() {
        val mvc = MockMvcBuilders.standaloneSetup(SyntheticController()).setControllerAdvice(exceptionHandler).build()
        for ((kind, http, code) in listOf(Triple("mate", 403, "C005"), Triple("runtime", 500, "C006"), Triple("checked", 500, "C006"))) {
            captured.list.clear()
            MDC.put("traceId", "synthetic-resolver-trace")
            val result =
                mvc
                    .perform(get("/synthetic/failure/$kind"))
                    .andExpect(status().`is`(http))
                    .andExpect(jsonPath("$.code").value(code))
                    .andExpect(jsonPath("$.traceId").value("synthetic-resolver-trace"))
                    .andExpect(jsonPath("$.retryAfterSeconds").doesNotExist())
                    .andReturn()
            assertThat(result.response.contentAsString.contains(PRIVATE_TEXT)).isFalse()
            assertThat(captured.list).hasSize(1)
            val event =
                assertSafeLog(
                    if (kind == "mate") Level.WARN else Level.ERROR,
                    if (kind == "mate") "[Business Exception]" else "[Unhandled Exception]",
                    "Exception",
                )
            assertThat(MDC.get("traceId")).isEqualTo("synthetic-resolver-trace")
            MDC.clear()
            assertThat(event.mdcPropertyMap["traceId"]).isEqualTo("synthetic-resolver-trace")
        }
        val response = exceptionHandler.handleException(Exception(PRIVATE_TEXT))
        val json = JsonMapper.builder().build().readTree(JsonMapper.builder().build().writeValueAsString(response.body))
        assertThat(json.has("traceId")).isFalse()
        assertThat(json.has("retryAfterSeconds")).isFalse()
        assertThat(assertSafeLog(Level.ERROR, "[Unhandled Exception]", "java.lang.Exception").mdcPropertyMap).doesNotContainKey("traceId")
    }

    private fun localizedHandler(): GlobalExceptionHandler {
        LocaleContextHolder.setLocale(Locale.ENGLISH)
        val source = StaticMessageSource()
        val codes = GlobalErrorCode.entries + NaraApiErrorCode.entries
        codes.forEach { source.addMessage(it.messageKey, Locale.ENGLISH, "synthetic-localized-${it.code}") }
        return GlobalExceptionHandler(source)
    }

    private fun assertResponse(
        response: ResponseEntity<CommonResponse<Unit>>,
        http: Int,
        code: String,
        message: String,
    ) {
        assertThat(response.statusCode.value()).isEqualTo(http)
        assertThat(response.body?.isSuccess).isFalse()
        assertThat(response.body?.code).isEqualTo(code)
        assertThat(response.body?.message).isEqualTo(message)
        assertThat(response.body?.message?.contains(PRIVATE_TEXT)).isFalse()
    }

    private fun assertSafeLog(
        level: Level,
        prefix: String,
        type: String,
    ): ILoggingEvent {
        val event = captured.list.last()
        assertThat(event.loggerName).isEqualTo(GlobalExceptionHandler::class.java.name)
        assertThat(event.level).isEqualTo(level)
        assertThat(event.formattedMessage).startsWith(prefix).contains(type, "exceptionSummary=")
        assertThat(event.throwableProxy).isNull()
        assertThat(event.argumentArray.any { it is Throwable }).isFalse()
        assertThat(event.formattedMessage.contains(PRIVATE_TEXT)).isFalse()
        assertThat(event.argumentArray.filterIsInstance<String>().any { it.contains(PRIVATE_TEXT) }).isFalse()
        return event
    }

    // Instantiated only by standalone MockMvc, never discovered by another SpringBootTest's component scan.
    @RestController
    @Profile("mat181-handler-standalone-fixture")
    class SyntheticController {
        @PostMapping("/synthetic/body")
        fun body(
            @RequestBody input: Map<String, Int>,
        ): Int = input.size

        @GetMapping("/synthetic/binding/{number}")
        fun binding(
            @PathVariable("number") number: Long,
            @RequestParam("size") size: Int,
        ): Long = number + size

        @GetMapping("/synthetic/failure/{kind}")
        fun failure(
            @PathVariable("kind") kind: String,
        ): Unit =
            when (kind) {
                "mate" -> throw MateException(GlobalErrorCode.FORBIDDEN, PRIVATE_TEXT)
                "bind" -> throw BindException(Any(), "synthetic")
                "checked" -> throw Exception(PRIVATE_TEXT)
                else -> throw IllegalStateException(PRIVATE_TEXT)
            }
    }

    private class ValidatedInput(
        @field:Min(1) val number: Int,
    )

    private class FileSizeLimitExceededException : RuntimeException(PRIVATE_TEXT)

    companion object {
        private const val PRIVATE_TEXT = "mat181-synthetic-handler-private"
    }
}
