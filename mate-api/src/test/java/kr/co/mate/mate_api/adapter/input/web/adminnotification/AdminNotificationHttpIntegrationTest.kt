package kr.co.mate.mate_api.adapter.input.web.adminnotification

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.adapter.out.persistence.adminnotification.AdminNotificationTestClockConfiguration
import kr.co.mate.mate_api.adapter.out.persistence.adminnotification.AdminNotificationTestFixture
import kr.co.mate.mate_api.application.port.input.adminnotification.AdminNotificationDispatchUseCase
import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationCommand
import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationUseCase
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationDbBudget
import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationRecipientSnapshotPort
import kr.co.mate.mate_api.application.port.out.adminnotification.CopyAdminNotificationRecipientsCommand
import kr.co.mate.mate_api.global.exception.GlobalExceptionHandler
import org.aspectj.lang.annotation.Aspect
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.reset
import org.slf4j.MDC
import org.springframework.aop.aspectj.AbstractAspectJAdvice
import org.springframework.aop.framework.Advised
import org.springframework.aop.support.AopUtils
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.ApplicationContext
import org.springframework.context.annotation.Import
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.transaction.interceptor.TransactionInterceptor
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager
import org.springframework.web.bind.annotation.ControllerAdvice
import java.util.UUID

@SpringBootTest(
    properties = [
        "mate.internal-api.ingestion-token=mat181-synthetic-internal",
        "mate.internal-api.token-required=true",
        "logging.config=classpath:logback-spring.xml",
        // 실행 프로필은 test 하나로 두고 local과 같은 관찰 레벨에서 로그 비노출을 검증한다.
        "logging.level.root=INFO",
        "logging.level.kr.co.mate=DEBUG",
        "logging.level.org.jooq.tools.LoggerListener=INFO",
    ],
)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class, AdminNotificationTestClockConfiguration::class)
class AdminNotificationHttpIntegrationTest {
    @Autowired private lateinit var mvc: MockMvc

    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired private lateinit var controller: AdminNotificationDispatchController

    @Autowired private lateinit var context: ApplicationContext

    @Autowired private lateinit var claims: kr.co.mate.mate_api.application.service.adminnotification.AdminNotificationClaimService

    @Autowired private lateinit var delivery: kr.co.mate.mate_api.application.service.adminnotification.AdminNotificationDeliveryService

    @Autowired private lateinit var clock: kr.co.mate.mate_api.adapter.out.persistence.adminnotification.AdminNotificationTestClock

    @MockitoBean private lateinit var authentication: AccessAuthenticationUseCase

    @MockitoSpyBean private lateinit var snapshots: AdminNotificationRecipientSnapshotPort
    private lateinit var data: AdminNotificationTestFixture
    private val internal = "Bearer mat181-synthetic-internal"
    private val prefix = "/api/v1/admin"
    private val nil = "00000000-0000-0000-0000-000000000000"
    private lateinit var capturedErrors: ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent>
    private var originalMdc: Map<String, String>? = null

    @BeforeEach
    fun prepare() {
        originalMdc = MDC.getCopyOfContextMap()
        data = AdminNotificationTestFixture(jdbc)
        data.reset()
        data.account(1)
        clock.current.set(data.now.toInstant())
        doAnswer { invocation ->
            check(invocation.getArgument<AccessAuthenticationCommand>(0).accessToken == "mat181-synthetic-user")
            AccountPrincipal(1, UUID.fromString("00000000-0000-0000-0000-000000000181"))
        }.`when`(authentication).authenticate(
            any(AccessAuthenticationCommand::class.java) ?: AccessAuthenticationCommand("mat181-synthetic-user"),
        )
        capturedErrors =
            object : ListAppender<ILoggingEvent>() {
                override fun append(event: ILoggingEvent) {
                    event.prepareForDeferredProcessing()
                    super.append(event)
                }
            }
        capturedErrors.start()
        (org.slf4j.LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME) as ch.qos.logback.classic.Logger).addAppender(capturedErrors)
        org.slf4j.LoggerFactory
            .getLogger("kr.co.mate.mat181.test")
            .info("mat181-error-observer-ready")
    }

    @org.junit.jupiter.api.AfterEach
    fun releaseLogObservation() {
        (
            org.slf4j.LoggerFactory.getLogger(
                org.slf4j.Logger.ROOT_LOGGER_NAME,
            ) as ch.qos.logback.classic.Logger
        ).detachAppender(capturedErrors)
        capturedErrors.stop()
        MDC.clear()
        originalMdc?.let(MDC::setContextMap)
    }

    @Test
    fun authorization_allThirteenAdminRoutes_rejectsValidUserAndAnonymousWithoutWrites() {
        mvc
            .perform(get("/api/v1/me/notifications/unread-count").header("Authorization", "Bearer mat181-synthetic-user"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.unreadCount").value(0))
        val requests =
            listOf(
                get("$prefix/notification-templates"),
                get("$prefix/notification-templates/1"),
                post("$prefix/notification-templates").contentType("application/json").content("{}"),
                put("$prefix/notification-templates/1").contentType("application/json").content("{}"),
                delete("$prefix/notification-templates/1").queryParam("expectedRevision", "1"),
                get("$prefix/notification-targets/companies").queryParam("query", "검증"),
                get("$prefix/notification-targets/accounts").queryParam("query", "검증"),
                post("$prefix/notification-previews").contentType("application/json").content("{}"),
                post("$prefix/notification-dispatches").contentType("application/json").content("{}"),
                get("$prefix/notification-dispatches"),
                get("$prefix/notification-dispatches/1"),
                get("$prefix/notification-dispatches/1/recipients"),
                post("$prefix/notification-dispatches/1/retries").contentType("application/json").content("{}"),
            )
        for (request in requests) {
            mvc.perform(request).andExpect(status().isUnauthorized).andExpect(header().string("Cache-Control", "no-store"))
            mvc
                .perform(request.header("Authorization", "Bearer mat181-synthetic-user"))
                .andExpect(status().isUnauthorized)
                .andExpect(header().string("Cache-Control", "no-store"))
        }
        for (table in listOf(
            "admin_notification_templates",
            "admin_notification_dispatches",
            "admin_notification_recipients",
            "account_notifications",
        )) {
            assertThat(data.count(table)).isZero()
        }
    }

    @Test
    fun confirm_nilUuidAndUnknownActorFields_acceptsAndReplaysOriginalIdentity() {
        val body = confirmJson().dropLast(1) + ",\"operatorId\":999,\"principal\":\"forged\"}"
        mvc
            .perform(
                post("$prefix/notification-dispatches").header("Authorization", internal).contentType("application/json").content(body),
            ).andExpect(status().isAccepted)
            .andExpect(header().exists("Location"))
            .andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(jsonPath("$.data.status").value("ACCEPTED"))
            .andExpect(jsonPath("$.data.outstandingCount").value(1))
            .andExpect(jsonPath("$.data.createdPrincipal").value("internal-api"))
            .andExpect(jsonPath("$.data.createdOperatorId").doesNotExist())
        mvc
            .perform(
                post(
                    "$prefix/notification-dispatches",
                ).header("Authorization", internal).contentType("application/json").content(confirmJson()),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.requestKey").value(nil))
        assertThat(data.count("admin_notification_dispatches")).isEqualTo(1)
        assertThat(data.count("account_notifications")).isZero()
    }

    @Test
    fun binding_optionalReferenceBothAbsentOrNull_isDirectButPartialIsInvalid() {
        for (reference in listOf("null", "{}", "{\"templateId\":null,\"expectedRevision\":null}")) {
            val body = """{"target":{"type":"ALL_ACTIVE_ACCOUNTS"},"content":{"title":"제목","body":"본문"},"templateReference":$reference}"""
            mvc
                .perform(
                    post("$prefix/notification-previews").header("Authorization", internal).contentType("application/json").content(body),
                ).andExpect(status().isOk)
                .andExpect(jsonPath("$.data.estimatedCount").value(1))
        }
        for (reference in listOf("{\"templateId\":1}", "{\"expectedRevision\":1}", "{\"templateId\":1,\"expectedRevision\":null}")) {
            val body = """{"target":{"type":"ALL_ACTIVE_ACCOUNTS"},"content":{"title":"제목","body":"본문"},"templateReference":$reference}"""
            mvc
                .perform(
                    post("$prefix/notification-previews").header("Authorization", internal).contentType("application/json").content(body),
                ).andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.code").value("ADN001"))
        }
        assertThat(data.count("admin_notification_dispatches")).isZero()
    }

    @Test
    fun binding_requiredFieldsAndTypes_returnsC001WithoutMutation() {
        val valid = confirmJson()
        val invalid =
            listOf(
                "{}",
                "{",
                valid.replace("\"requestKey\":\"$nil\",", ""),
                valid.replace("\"$nil\"", "null"),
                valid.replace(nil, "0-0-0-0-0"),
                valid.replace(nil, " $nil "),
                valid.replace("\"content\":{\"title\":\"제목\",\"body\":\"본문\"}", "\"content\":null"),
                valid.replace("\"target\":{\"type\":\"ALL_ACTIVE_ACCOUNTS\"}", "\"target\":null"),
                valid.replace("\"target\":{\"type\":\"ALL_ACTIVE_ACCOUNTS\"},", ""),
                valid.replace("\"title\":\"제목\",", ""),
                valid.replace("\"title\":\"제목\"", "\"title\":null"),
                valid.replace("\"body\":\"본문\"", "\"body\":null"),
                valid.replace("\"제목\"", "123"),
                valid.replace("\"본문\"", "true"),
                valid.replace("\"ALL_ACTIVE_ACCOUNTS\"", "0"),
                valid.replace("\"ALL_ACTIVE_ACCOUNTS\"", "\"UNKNOWN\""),
                valid.replace("{\"title\":\"제목\",\"body\":\"본문\"}", "null"),
            )
        for (body in invalid) {
            mvc
                .perform(
                    post("$prefix/notification-dispatches").header("Authorization", internal).contentType("application/json").content(body),
                ).andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.code").value("C001"))
                .andExpect(header().string("Cache-Control", "no-store"))
        }
        for (accountId in listOf("1.5", "\"1\"", "9223372036854775808")) {
            val body = valid.replace("\"ALL_ACTIVE_ACCOUNTS\"", "\"ACCOUNT\",\"accountId\":$accountId")
            mvc
                .perform(
                    post("$prefix/notification-dispatches").header("Authorization", internal).contentType("application/json").content(body),
                ).andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.code").value("C001"))
                .andExpect(header().string("Cache-Control", "no-store"))
        }
        for (revision in listOf("", ",\"expectedRevision\":null")) {
            mvc
                .perform(
                    put("$prefix/notification-templates/1")
                        .header("Authorization", internal)
                        .contentType("application/json")
                        .content("{\"name\":\"템플릿\",\"title\":\"제목\",\"body\":\"본문\"$revision}"),
                ).andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.code").value("C001"))
                .andExpect(header().string("Cache-Control", "no-store"))
        }
        for (revision in listOf(
            "",
            ",\"expectedRevision\":null",
            ",\"expectedRevision\":1.5",
            ",\"expectedRevision\":\"1\"",
            ",\"expectedRevision\":9223372036854775808",
        )) {
            mvc
                .perform(
                    post(
                        "$prefix/notification-dispatches/1/retries",
                    ).header("Authorization", internal).contentType("application/json").content("{\"requestKey\":\"$nil\"$revision}"),
                ).andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.code").value("C001"))
        }
        mvc
            .perform(
                delete("$prefix/notification-templates/1").header("Authorization", internal),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("C001"))
        assertThat(data.count("admin_notification_dispatches")).isZero()
    }

    @Test
    fun commitResponseFailure_commonHandlerKeepsPrivacyAfterDurableAcceptance() {
        assertCommonHandlerWithoutFeatureAdvice()
        MDC.put("traceId", "synthetic-admin-commit-trace")
        var committed = false
        doAnswer { invocation ->
            val result = invocation.callRealMethod()
            TransactionSynchronizationManager.registerSynchronization(SyntheticCommitFailure { committed = true })
            result
        }.`when`(snapshots).copy(
            any(CopyAdminNotificationRecipientsCommand::class.java)
                ?: CopyAdminNotificationRecipientsCommand(1, data.command().target, data.now),
            any(AdminNotificationDbBudget::class.java) ?: AdminNotificationDbBudget(10000, 2000),
        )
        val response =
            mvc
                .perform(
                    post(
                        "$prefix/notification-dispatches",
                    ).header("Authorization", internal).contentType("application/json").content(confirmJson()),
                ).andExpect(status().isInternalServerError)
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(
                    jsonPath("$.isSuccess").value(false),
                ).andExpect(jsonPath("$.code").value("C006"))
                .andExpect(jsonPath("$.traceId").value("synthetic-admin-commit-trace"))
                .andExpect { assertThat(it.resolvedException).isExactlyInstanceOf(IllegalStateException::class.java) }
                .andReturn()
                .response.contentAsString
        assertThat(committed).isTrue()
        assertCommonUnhandledLog("java.lang.IllegalStateException", "afterCommit", "synthetic-admin-commit-trace")
        assertThat(capturedErrors.list.any { it.formattedMessage == "mat181-error-observer-ready" }).isTrue()
        assertThat(response.contains("mat181-synthetic-commit-sensitive")).isFalse()
        assertThat(
            capturedErrors.list.any { event ->
                event.formattedMessage.contains("mat181-synthetic-commit-sensitive") ||
                    (
                        event.throwableProxy
                            ?.let(
                                ch.qos.logback.classic.spi.ThrowableProxyUtil::asString,
                            )?.contains("mat181-synthetic-commit-sensitive") ==
                            true
                    )
            },
        ).isFalse()
        assertThat(data.count("admin_notification_dispatches")).isEqualTo(1)
        assertThat(data.count("admin_notification_recipients")).isEqualTo(1)
        reset(snapshots)
        mvc
            .perform(
                post(
                    "$prefix/notification-dispatches",
                ).header("Authorization", internal).contentType("application/json").content(confirmJson()),
            ).andExpect(status().isOk)
    }

    @Test
    fun privacy_localEquivalentLevels_hideQueryDtoAndExistingNotificationBody() {
        val root = org.slf4j.LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME) as ch.qos.logback.classic.Logger
        val jooq = org.slf4j.LoggerFactory.getLogger("org.jooq.tools.LoggerListener") as ch.qos.logback.classic.Logger
        val app = org.slf4j.LoggerFactory.getLogger("kr.co.mate") as ch.qos.logback.classic.Logger
        assertThat(root.effectiveLevel).isEqualTo(ch.qos.logback.classic.Level.INFO)
        assertThat(jooq.effectiveLevel).isEqualTo(ch.qos.logback.classic.Level.INFO)
        assertThat(app.effectiveLevel).isEqualTo(ch.qos.logback.classic.Level.DEBUG)
        val bodySentinel = "mat181-synthetic-private-body-g8"
        val emailSentinel = "mat181-synthetic-query-g8@example.test"
        jdbc.update("UPDATE accounts SET email=? WHERE id=1", emailSentinel)
        val captured =
            ch.qos.logback.core.read
                .ListAppender<ch.qos.logback.classic.spi.ILoggingEvent>()
        captured.start()
        root.addAppender(captured)
        try {
            app.info("mat181-g8-observer-ready")
            mvc
                .perform(get("$prefix/notification-targets/accounts").queryParam("query", emailSentinel).header("Authorization", internal))
                .andExpect(status().isOk)
                .andExpect(header().string("Cache-Control", "no-store"))
            val response =
                mvc
                    .perform(
                        post(
                            "$prefix/notification-dispatches",
                        ).header(
                            "Authorization",
                            internal,
                        ).contentType("application/json")
                            .content(confirmJson().replace("본문", bodySentinel)),
                    ).andExpect(status().isAccepted)
                    .andReturn()
                    .response.contentAsString
            assertThat(response.contains(bodySentinel)).isTrue()
            val id = jdbc.queryForObject("SELECT id FROM admin_notification_dispatches", Long::class.java)!!
            assertThat(delivery.deliver(claims.claim(id, 20000))).isEqualTo(1)
            val listing =
                mvc
                    .perform(get("/api/v1/me/notifications").header("Authorization", "Bearer mat181-synthetic-user"))
                    .andExpect(status().isOk)
                    .andReturn()
                    .response.contentAsString
            assertThat(listing.contains(bodySentinel)).isTrue()
            val logs =
                captured.list.map {
                    it.formattedMessage +
                        (it.throwableProxy?.let(ch.qos.logback.classic.spi.ThrowableProxyUtil::asString) ?: "")
                }
            assertThat(logs.any { it.contains("mat181-g8-observer-ready") }).isTrue()
            // 실패 assertion이 전체 로그나 synthetic 원문을 복제하지 않도록 boolean만 판정한다.
            assertThat(
                logs.any {
                    it.contains(bodySentinel) ||
                        it.contains(emailSentinel) ||
                        it.contains("mat181-synthetic-internal") ||
                        it.contains("mat181-synthetic-user")
                },
            ).isFalse()
        } finally {
            root.detachAppender(captured)
            captured.stop()
        }
    }

    private fun confirmJson(): String =
        """{"requestKey":"$nil","target":{"type":"ALL_ACTIVE_ACCOUNTS"},"content":{"title":"제목","body":"본문"}}"""

    // A named callback keeps the actual application frame within the approved 160-character class-name bound.
    private class SyntheticCommitFailure(
        private val committed: () -> Unit,
    ) : TransactionSynchronization {
        override fun afterCommit() {
            committed()
            throw IllegalStateException("mat181-synthetic-commit-sensitive")
        }
    }

    private fun assertCommonHandlerWithoutFeatureAdvice() {
        val featurePackage = "kr.co.mate.mate_api.adapter.input.web.adminnotification."
        assertThat(context.containsBean("adminNotificationHttpFailureBoundary")).isFalse()
        assertThat(context.getBean(GlobalExceptionHandler::class.java)).isNotNull()
        assertThat(AopUtils.getTargetClass(controller)).isEqualTo(AdminNotificationDispatchController::class.java)
        val featureAspects =
            context.getBeansWithAnnotation(Aspect::class.java).values.filter { AopUtils.getTargetClass(it).name.startsWith(featurePackage) }
        val featureAdvice =
            context.getBeansWithAnnotation(ControllerAdvice::class.java).values.filter {
                AopUtils.getTargetClass(it).name.startsWith(featurePackage)
            }
        assertThat(featureAspects).isEmpty()
        assertThat(featureAdvice).isEmpty()
        val controllerAdvice =
            (controller as? Advised)
                ?.advisors
                .orEmpty()
                .map { it.advice }
                .filterIsInstance<AbstractAspectJAdvice>()
        assertThat(controllerAdvice.any { it.aspectName == "adminNotificationHttpFailureBoundary" }).isFalse()
        // Only the feature's failure aspect is removed; the real service transaction interceptor must still own commit.
        val service = context.getBean(AdminNotificationDispatchUseCase::class.java)
        assertThat(service).isInstanceOf(Advised::class.java)
        assertThat((service as Advised).advisors.any { it.advice is TransactionInterceptor }).isTrue()
    }

    private fun assertCommonUnhandledLog(
        type: String,
        method: String,
        traceId: String,
    ) {
        val events = capturedErrors.list.filter { it.loggerName == GlobalExceptionHandler::class.java.name }
        assertThat(events).hasSize(1)
        val event = events.single()
        assertThat(event.level).isEqualTo(Level.ERROR)
        assertThat(event.formattedMessage).startsWith("[Unhandled Exception] code=C006,")
        assertThat(event.argumentArray.first()).isEqualTo("C006")
        val summary = event.argumentArray.last() as String
        assertThat(summary).contains("exception=$type", "AdminNotificationHttpIntegrationTest", method)
        assertThat(summary.contains("application=unavailable")).isFalse()
        assertThat(event.throwableProxy).isNull()
        assertThat(event.argumentArray.any { it is Throwable }).isFalse()
        assertThat(event.mdcPropertyMap["traceId"]).isEqualTo(traceId)
        assertThat(MDC.get("traceId")).isEqualTo(traceId)
    }

    @Test
    fun databaseFailure_commonHandlerRollsBackAndKeepsPrivacy() {
        assertCommonHandlerWithoutFeatureAdvice()
        MDC.put("traceId", "synthetic-admin-db-trace")
        val sentinel = "mat181-synthetic-db-error-private"
        var copiedInside = false
        doAnswer { invocation ->
            invocation.callRealMethod()
            copiedInside = data.count("admin_notification_recipients") == 1L
            jdbc.queryForObject("SELECT ?::integer", Int::class.java, sentinel)
        }.`when`(snapshots).copy(
            any(CopyAdminNotificationRecipientsCommand::class.java)
                ?: CopyAdminNotificationRecipientsCommand(1, data.command().target, data.now),
            any(AdminNotificationDbBudget::class.java) ?: AdminNotificationDbBudget(10000, 2000),
        )
        val response =
            mvc
                .perform(
                    post(
                        "$prefix/notification-dispatches",
                    ).header("Authorization", internal).contentType("application/json").content(confirmJson()),
                ).andExpect(status().isInternalServerError)
                .andExpect(jsonPath("$.code").value("C006"))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.traceId").value("synthetic-admin-db-trace"))
                .andExpect { assertThat(it.resolvedException).isExactlyInstanceOf(DataIntegrityViolationException::class.java) }
                .andReturn()
                .response.contentAsString
        assertThat(copiedInside).isTrue()
        assertCommonUnhandledLog("org.springframework.dao.DataIntegrityViolationException", "databaseFailure", "synthetic-admin-db-trace")
        assertThat(capturedErrors.list.any { it.formattedMessage == "mat181-error-observer-ready" }).isTrue()
        assertThat(response.contains(sentinel)).isFalse()
        assertThat(
            capturedErrors.list.any {
                it.formattedMessage.contains(sentinel) ||
                    (it.throwableProxy?.let(ch.qos.logback.classic.spi.ThrowableProxyUtil::asString)?.contains(sentinel) == true)
            },
        ).isFalse()
        assertThat(data.count("admin_notification_dispatches")).isZero()
        assertThat(data.count("admin_notification_recipients")).isZero()
        reset(snapshots)
        mvc
            .perform(
                post(
                    "$prefix/notification-dispatches",
                ).header("Authorization", internal).contentType("application/json").content(confirmJson()),
            ).andExpect(status().isAccepted)
    }

    @Test
    fun errors_bindingAndEveryBusinessCode_keepExactStatusAndNoStore() {
        fun error(
            request: org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder,
            code: String,
            http: Int,
        ) {
            val start = capturedErrors.list.size
            mvc
                .perform(request.header("Authorization", internal))
                .andExpect(status().`is`(http))
                .andExpect(jsonPath("$.code").value(code))
                .andExpect(header().string("Cache-Control", "no-store"))
            val events = capturedErrors.list.drop(start).filter { it.loggerName == GlobalExceptionHandler::class.java.name }
            assertThat(events).hasSize(1)
            assertThat(events.single().level).isEqualTo(Level.WARN)
            assertThat(events.single().formattedMessage).contains("code=$code")
            if (code.startsWith("ADN")) {
                assertThat(events.single().formattedMessage).startsWith("[Business Exception]")
                assertThat(events.single().throwableProxy).isNull()
                assertThat(events.single().argumentArray.any { it is Throwable }).isFalse()
            }
        }
        for (request in listOf(
            get("$prefix/notification-targets/accounts"),
            get("$prefix/notification-templates/abc"),
            get("$prefix/notification-dispatches").queryParam("status", "unknown"),
            get("$prefix/notification-templates").queryParam("activeOnly", "TRUE"),
            get("$prefix/notification-dispatches").queryParam("size", "word"),
        )) {
            error(request, "C001", 400)
        }
        error(get("$prefix/notification-dispatches").queryParam("size", "0"), "ADN001", 400)
        error(get("$prefix/notification-templates/999"), "ADN002", 404)
        mvc
            .perform(
                post(
                    "$prefix/notification-templates",
                ).header("Authorization", internal).contentType("application/json").content("""{"name":"원본","title":"제목","body":"본문"}"""),
            ).andExpect(status().isCreated)
        val templateId = jdbc.queryForObject("SELECT id FROM admin_notification_templates", Long::class.java)!!
        mvc
            .perform(
                delete("$prefix/notification-templates/$templateId").header("Authorization", internal).queryParam("expectedRevision", "1"),
            ).andExpect(status().isOk)

        fun preview(reference: String) =
            post("$prefix/notification-previews").contentType("application/json").content(
                confirmJson().dropLast(1) + ",\"templateReference\":$reference}",
            )
        error(preview("""{"templateId":$templateId,"expectedRevision":2}"""), "ADN003", 409)
        error(preview("""{"templateId":$templateId,"expectedRevision":1}"""), "ADN004", 409)
        error(
            post(
                "$prefix/notification-previews",
            ).contentType("application/json").content(confirmJson().replace("\"ALL_ACTIVE_ACCOUNTS\"", "\"ACCOUNT\",\"accountId\":999")),
            "ADN005",
            404,
        )
        jdbc.update("UPDATE accounts SET status='SUSPENDED' WHERE id=1")
        error(post("$prefix/notification-dispatches").contentType("application/json").content(confirmJson()), "ADN006", 409)
        assertThat(data.count("admin_notification_dispatches")).isZero()
        jdbc.update("UPDATE accounts SET status='ACTIVE' WHERE id=1")
        mvc
            .perform(
                post(
                    "$prefix/notification-dispatches",
                ).header("Authorization", internal).contentType("application/json").content(confirmJson()),
            ).andExpect(status().isAccepted)
        error(
            post("$prefix/notification-dispatches").contentType("application/json").content(confirmJson().replace("본문", "다른본문")),
            "ADN007",
            409,
        )
        error(get("$prefix/notification-dispatches/999"), "ADN008", 404)
        val id = jdbc.queryForObject("SELECT id FROM admin_notification_dispatches", Long::class.java)!!
        error(
            post(
                "$prefix/notification-dispatches/$id/retries",
            ).contentType("application/json").content("""{"requestKey":"$nil","expectedRevision":1}"""),
            "ADN009",
            409,
        )
    }

    @Test
    fun existingMeApi_newTypeReadOwnershipAndInactiveAccounts_remainEnforced() {
        data.account(2)
        mvc
            .perform(
                post(
                    "$prefix/notification-dispatches",
                ).header("Authorization", internal).contentType("application/json").content(confirmJson()),
            ).andExpect(status().isAccepted)
        val id = jdbc.queryForObject("SELECT id FROM admin_notification_dispatches", Long::class.java)!!
        assertThat(delivery.deliver(claims.claim(id, 20000))).isEqualTo(2)
        val own = jdbc.queryForObject("SELECT id FROM account_notifications WHERE account_id=1", Long::class.java)!!
        val other = jdbc.queryForObject("SELECT id FROM account_notifications WHERE account_id=2", Long::class.java)!!
        val user = "Bearer mat181-synthetic-user"
        mvc
            .perform(get("/api/v1/me/notifications").header("Authorization", user))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.content.length()").value(1))
            .andExpect(jsonPath("$.data.content[0].type").value("ADMIN_DIRECT_NOTIFICATION"))
            .andExpect(jsonPath("$.data.content[0].resourceId").value(id))
            .andExpect(jsonPath("$.data.content[0].body").value("본문"))
        mvc
            .perform(
                org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                    .patch(
                        "/api/v1/me/notifications/$other/read",
                    ).header("Authorization", user),
            ).andExpect(status().isNotFound)
            .andExpect(jsonPath("$.code").value("AN001"))
        mvc
            .perform(
                org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                    .patch(
                        "/api/v1/me/notifications/$own/read",
                    ).header("Authorization", user),
            ).andExpect(status().isOk)
        val firstRead =
            jdbc.queryForObject(
                "SELECT read_at FROM account_notifications WHERE id=?",
                java.time.OffsetDateTime::class.java,
                own,
            )
        clock.current.set(data.now.plusSeconds(10).toInstant())
        mvc
            .perform(
                org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                    .patch(
                        "/api/v1/me/notifications/$own/read",
                    ).header("Authorization", user),
            ).andExpect(status().isOk)
        assertThat(
            jdbc.queryForObject("SELECT read_at FROM account_notifications WHERE id=?", java.time.OffsetDateTime::class.java, own),
        ).isEqualTo(firstRead)
        mvc
            .perform(
                get("/api/v1/me/notifications/unread-count").header("Authorization", user),
            ).andExpect(jsonPath("$.data.unreadCount").value(0))
        jdbc.execute("UPDATE accounts SET status='SUSPENDED' WHERE id=1")
        mvc
            .perform(get("/api/v1/me/notifications").header("Authorization", user))
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("AC003"))
        // 인증 대역 이후의 기존 서비스 경계: soft-delete는 AccountPort 조회에서 제외된다.
        jdbc.execute("UPDATE accounts SET status='ACTIVE',deleted_at=CURRENT_TIMESTAMP WHERE id=1")
        mvc
            .perform(get("/api/v1/me/notifications").header("Authorization", user))
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.code").value("AC002"))
        mvc
            .perform(get("$prefix/notification-dispatches/$id/recipients").header("Authorization", internal))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.content[0].email").doesNotExist())
            .andExpect(jsonPath("$.data.content[0].body").doesNotExist())
            .andExpect(jsonPath("$.data.content[0].claimToken").doesNotExist())
            .andExpect(jsonPath("$.data.content[0].requestHash").doesNotExist())
    }

    @Test
    fun internal_allRoutesAndFailedRetry_useRealHttpStatusAndNoStore() {
        data.company(1)

        fun success(
            request: org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder,
            code: Int = 200,
        ) = mvc
            .perform(request.header("Authorization", internal))
            .andExpect(
                status().`is`(code),
            ).andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(jsonPath("$.isSuccess").value(true))
        success(
            post("$prefix/notification-templates").contentType("application/json").content("""{"name":"원본","title":"제목","body":"본문"}"""),
            201,
        ).andExpect(jsonPath("$.data.revision").value(1))
        val templateId = jdbc.queryForObject("SELECT id FROM admin_notification_templates", Long::class.java)!!
        success(get("$prefix/notification-templates"))
        success(get("$prefix/notification-templates/$templateId"))
        success(
            put(
                "$prefix/notification-templates/$templateId",
            ).contentType("application/json").content("""{"name":"변경","title":"제목","body":"본문","expectedRevision":1}"""),
        ).andExpect(jsonPath("$.data.revision").value(2))
        success(delete("$prefix/notification-templates/$templateId").queryParam("expectedRevision", "2"))
        success(get("$prefix/notification-targets/companies").queryParam("query", "검증"))
        success(get("$prefix/notification-targets/accounts").queryParam("query", "user1@example.test"))
        success(post("$prefix/notification-previews").contentType("application/json").content(confirmJson()))
            .andExpect(jsonPath("$.data.estimatedCount").value(1))
        val upper = "ABCDEFAB-1234-1234-1234-ABCDEFABCDEF"
        success(post("$prefix/notification-dispatches").contentType("application/json").content(confirmJson().replace(nil, upper)), 202)
            .andExpect(header().exists("Location"))
        success(
            post("$prefix/notification-dispatches").contentType("application/json").content(confirmJson().replace(nil, upper.lowercase())),
        )
        val id = jdbc.queryForObject("SELECT id FROM admin_notification_dispatches", Long::class.java)!!
        success(get("$prefix/notification-dispatches"))
        success(get("$prefix/notification-dispatches/$id"))
        success(get("$prefix/notification-dispatches/$id/recipients"))
        var now = data.now
        repeat(5) { attempt ->
            assertThat(delivery.fail(claims.claim(id, 20000))).isEqualTo(1)
            if (attempt < 4) {
                now = now.plusSeconds(listOf(30L, 60L, 120L, 240L)[attempt])
                clock.current.set(now.toInstant())
            }
        }
        val revision = jdbc.queryForObject("SELECT revision FROM admin_notification_dispatches WHERE id=?", Long::class.java, id)!!
        val retryBody = """{"requestKey":"$nil","expectedRevision":$revision}"""
        success(post("$prefix/notification-dispatches/$id/retries").contentType("application/json").content(retryBody), 202)
            .andExpect(header().exists("Location"))
            .andExpect(jsonPath("$.data.acceptedRecipientCount").value(1))
        success(post("$prefix/notification-dispatches/$id/retries").contentType("application/json").content(retryBody))
    }
}
