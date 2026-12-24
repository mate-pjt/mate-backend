package kr.co.mate.mate_api.adapter.input.web.news

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.adminnotification.AdminNotificationDispatchUseCase
import kr.co.mate.mate_api.application.port.input.adminnotification.ConfirmAdminNotificationCommand
import kr.co.mate.mate_api.application.port.input.adminnotification.ProcessAdminNotificationsUseCase
import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationCommand
import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationUseCase
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.news.ProcessNewsNotificationsUseCase
import kr.co.mate.mate_api.application.port.out.news.NewsNotificationOutboxPort
import kr.co.mate.mate_api.application.port.out.news.NewsNotificationOutcome
import kr.co.mate.mate_api.application.service.news.ProcessNewsNotificationsService
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationActor
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationContent
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationTarget
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationTargetType
import kr.co.mate.mate_api.global.config.properties.InternalApiProperties
import kr.co.mate.mate_api.global.exception.AdminNotificationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.mock
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

private const val MARKDOWN_BODY = "## 이번에 달라진 점\n\n입찰 공고 검색이 더 빨라졌어요.\n\n> 알아두세요: 기존 저장 조건은 그대로 유지돼요."

@SpringBootTest(
    properties = [
        "mate.internal-api.ingestion-token=news-integration-synthetic-internal",
        "mate.internal-api.token-required=true",
        "mate.admin-notification.scheduler-enabled=false",
        "mate.news.notification.scheduler-enabled=false",
    ],
)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class, NewsArticleTestClockConfiguration::class)
class NewsHttpIntegrationTest {
    @Autowired private lateinit var mvc: MockMvc

    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired private lateinit var clock: NewsArticleTestClock

    @Autowired private lateinit var newsAlerts: ProcessNewsNotificationsUseCase

    @Autowired private lateinit var accountAlerts: ProcessAdminNotificationsUseCase

    @Autowired private lateinit var dispatch: AdminNotificationDispatchUseCase

    @Autowired private lateinit var outbox: NewsNotificationOutboxPort

    @MockitoBean private lateinit var authentication: AccessAuthenticationUseCase

    @MockitoSpyBean private lateinit var internalProperties: InternalApiProperties

    private val base = "/api/v1/news"
    private val admin = "/api/v1/admin/news"
    private val userToken = "news-integration-synthetic-user"
    private val user = "Bearer $userToken"
    private val internal = "Bearer news-integration-synthetic-internal"
    private val accountId = 981632L

    @BeforeEach
    fun prepare() {
        clock.current.set(Instant.parse("2026-11-24T00:00:00Z"))
        jdbc.execute("TRUNCATE mate_news_articles, admin_notification_dispatches, account_notifications RESTART IDENTITY CASCADE")
        jdbc.update("DELETE FROM accounts WHERE id IN (?, ?)", accountId + 1, accountId + 2)
        jdbc.update(
            "INSERT INTO accounts(id,email,name,status) VALUES (?,?,?,'ACTIVE') ON CONFLICT (id) DO UPDATE SET status='ACTIVE',deleted_at=NULL",
            accountId,
            "synthetic-news-reader@example.test",
            "테스트 전용 사용자",
        )
        doAnswer { invocation ->
            check(invocation.getArgument<AccessAuthenticationCommand>(0).accessToken == userToken)
            AccountPrincipal(accountId, UUID.fromString("00000000-0000-0000-0000-000000981632"))
        }.`when`(authentication).authenticate(
            any(AccessAuthenticationCommand::class.java) ?: AccessAuthenticationCommand(userToken),
        )
    }

    @Test
    fun unpublishedContentIsHiddenAndListsFilterBeforePaginating() {
        val notice = draft("NOTICE", "첫 공지")
        val update = draft("UPDATE", "업데이트")
        val hidden = draft("NOTICE", "숨긴 제목")
        mvc.perform(get("$base/$hidden")).andExpect(status().isNotFound)
        mvc.perform(get(base)).andExpect(jsonPath("$.data.items.length()").value(0))
        mvc.perform(get("$base/98765")).andExpect(status().isNotFound)
        publish(notice)
        publish(update)
        val newest = (1..9).map { draft("UPDATE", "추가 $it").also(::publish) }.last()

        mvc
            .perform(get(base).queryParam("category", "NOTICE"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.items.length()").value(1))
            .andExpect(jsonPath("$.data.items[0].id").value(notice.toInt()))
            .andExpect(jsonPath("$.data.items[0].summary").value("요약 첫 공지"))
            .andExpect(jsonPath("$.data.items[0].body").doesNotExist())
        val cursor =
            mvc
                .perform(get(base))
                .andExpect(status().isOk)
                .andExpect(jsonPath("$.data.items.length()").value(10))
                .andExpect(jsonPath("$.data.items[0].id").value(newest.toInt()))
                .andExpect(jsonPath("$.data.nextCursor.id").value(update.toInt()))
                .andReturn()
                .response
                .contentAsString
        val nextDate =
            com.jayway.jsonpath.JsonPath
                .read<String>(cursor, "$.data.nextCursor.publishedAt")
        mvc
            .perform(get("$base/$notice"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.publishedAt").value(nextDate))
        mvc
            .perform(
                get(base).queryParam("afterPublishedAt", nextDate).queryParam("afterId", update.toString()),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.items.length()").value(1))
            .andExpect(jsonPath("$.data.items[0].id").value(notice.toInt()))

        mvc
            .perform(get("$base/$notice"))
            .andExpect(status().isOk)
            .andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(jsonPath("$.data.summary").value("요약 첫 공지"))
            .andExpect(jsonPath("$.data.body").value(MARKDOWN_BODY))
        mvc
            .perform(
                post(
                    "$admin/$notice/unpublish",
                ).header("Authorization", internal).contentType("application/json").content("""{"expectedRevision":2}"""),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.status").value("UNPUBLISHED"))
        mvc.perform(get("$base/$notice")).andExpect(status().isNotFound)
        mvc
            .perform(get(base).queryParam("category", "NOTICE"))
            .andExpect(jsonPath("$.data.items.length()").value(0))
    }

    @Test
    fun staleEditsCannotOverwriteAndRepeatedPublishDoesNotAdvanceRevision() {
        val id = draft("UPDATE", "원본 제목")
        publish(id)
        publish(id)
        mvc
            .perform(
                patch("$admin/$id")
                    .header("Authorization", internal)
                    .contentType("application/json")
                    .content("""{"expectedRevision":1,"category":"UPDATE","title":"오래된 편집","summary":"요약","body":"본문"}"""),
            ).andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("NEWS003"))
        mvc
            .perform(get("$base/$id").header("Authorization", user))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.title").value("원본 제목"))
    }

    @Test
    fun republishKeepsTheSamePublicIdentifierFirstDateAndOrder() {
        val oldest = draft("NOTICE", "오래된 글")
        publish(oldest)
        clock.current.set(clock.instant().plusSeconds(60))
        val newest = draft("NOTICE", "최근 글")
        publish(newest)
        mvc
            .perform(
                post(
                    "$admin/$oldest/unpublish",
                ).header("Authorization", internal).contentType("application/json").content("""{"expectedRevision":2}"""),
            ).andExpect(status().isOk)
        mvc.perform(get("$base/$oldest")).andExpect(status().isNotFound)
        clock.current.set(clock.instant().plusSeconds(60))
        mvc
            .perform(
                post(
                    "$admin/$oldest/publish",
                ).header("Authorization", internal).contentType("application/json").content("""{"expectedRevision":3}"""),
            ).andExpect(status().isOk)
        mvc
            .perform(get(base))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.items[0].id").value(newest.toInt()))
            .andExpect(jsonPath("$.data.items[1].id").value(oldest.toInt()))
        val detail =
            mvc
                .perform(get("$base/$oldest"))
                .andExpect(status().isOk)
                .andReturn()
                .response.contentAsString
        val firstPublishedAt =
            com.jayway.jsonpath.JsonPath
                .read<String>(detail, "$.data.publishedAt")
        assertThat(Instant.parse(firstPublishedAt)).isEqualTo(Instant.parse("2026-11-24T00:00:00Z"))
    }

    @Test
    fun userJwtCannotMutateAndAnonymousCanRead() {
        mvc.perform(get(base)).andExpect(status().isOk)
        mvc.perform(get(base).header("Authorization", user)).andExpect(status().isOk)
        for (token in listOf(null, user)) {
            val request =
                post(
                    admin,
                ).contentType("application/json").content("""{"category":"NOTICE","title":"미승인","summary":"요약","body":"본문"}""")
            if (token != null) request.header("Authorization", token)
            mvc.perform(request).andExpect(status().isUnauthorized)
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM mate_news_articles", Long::class.java)).isZero()
    }

    @Test
    fun newsAdminRejectsRequestsWhenTheElsewhereOptionalInternalTokenIsBlank() {
        doReturn(" ").`when`(internalProperties).ingestionToken
        doReturn(false).`when`(internalProperties).tokenRequired
        mvc.perform(get("$admin/1")).andExpect(status().isUnauthorized)
        mvc
            .perform(
                post(admin)
                    .contentType("application/json")
                    .content("""{"category":"NOTICE","title":"검증 전용","summary":"요약","body":"본문"}"""),
            ).andExpect(status().isUnauthorized)
        assertThat(jdbc.queryForObject("SELECT count(*) FROM mate_news_articles", Long::class.java)).isZero()
    }

    @Test
    fun firstPublicationCreatesOneFrozenNotificationAndReplayedReceiptDoesNotDeliverTwice() {
        jdbc.update(
            "INSERT INTO accounts(id,email,name,status) VALUES (?,?,?,'SUSPENDED')",
            accountId + 1,
            "synthetic-news-suspended@example.test",
            "검증 제외 계정",
        )
        jdbc.update(
            "INSERT INTO accounts(id,email,name,status,deleted_at) VALUES (?,?,?,'ACTIVE',?::timestamptz)",
            accountId + 2,
            "synthetic-news-deleted@example.test",
            "검증 삭제 계정",
            OffsetDateTime.now(clock),
        )
        val id = draft("NOTICE", "최초 발행 제목")
        assertThat(countJobs()).isZero()
        publish(id)
        publish(id)
        assertThat(countJobs()).isEqualTo(1)
        mvc
            .perform(
                patch("$admin/$id")
                    .header("Authorization", internal)
                    .contentType("application/json")
                    .content("""{"expectedRevision":2,"category":"NOTICE","title":"수정한 제목","summary":"수정 요약","body":"수정 본문"}"""),
            ).andExpect(status().isOk)

        // 실제 발송 접수는 완료됐지만 호출자가 작업 상태를 저장하기 전 끊긴 상황을 남긴다.
        val now = OffsetDateTime.now(clock)
        val claim = requireNotNull(outbox.claim(now, now.plusMinutes(2), UUID.randomUUID()))
        val saved = claim.snapshot
        assertThat(saved.title).isEqualTo("최초 발행 제목")
        val firstDispatch =
            dispatch
                .confirm(
                    ConfirmAdminNotificationCommand(
                        saved.requestKey,
                        AdminNotificationTarget(AdminNotificationTargetType.ALL_ACTIVE_ACCOUNTS),
                        AdminNotificationContent(saved.title, saved.body, saved.actionPath),
                        null,
                        AdminNotificationActor(saved.publisherPrincipal, saved.publisherOperatorId),
                    ),
                ).dispatch.summary.dispatchId
        assertThat(newsAlerts.processNext()).isFalse()
        clock.current.set(clock.instant().plusSeconds(121))
        assertThat(newsAlerts.processNext()).isTrue()
        assertThat(newsAlerts.processNext()).isFalse()
        assertThat(jdbc.queryForObject("SELECT dispatch_id FROM mate_news_notification_outbox WHERE article_id = ?", Long::class.java, id))
            .isEqualTo(firstDispatch)
        assertThat(countDispatches()).isEqualTo(1)
        assertThat(outbox.finish(claim, NewsNotificationOutcome.Accepted(firstDispatch), OffsetDateTime.now(clock))).isFalse()
        assertThat(accountAlerts.processDue().deliveredRecipients).isEqualTo(1)
        assertThat(accountAlerts.processDue().deliveredRecipients).isZero()
        assertThat(jdbc.queryForList("SELECT account_id FROM account_notifications", Long::class.java)).containsExactly(accountId)

        mvc
            .perform(get("/api/v1/me/notifications").header("Authorization", user))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.content.length()").value(1))
            .andExpect(jsonPath("$.data.content[0].type").value("ADMIN_DIRECT_NOTIFICATION"))
            .andExpect(jsonPath("$.data.content[0].title").value("최초 발행 제목"))
            .andExpect(jsonPath("$.data.content[0].actionPath").value("/news/$id"))

        mvc
            .perform(
                post(
                    "$admin/$id/unpublish",
                ).header("Authorization", internal).contentType("application/json").content("""{"expectedRevision":3}"""),
            ).andExpect(status().isOk)
        mvc.perform(get("$base/$id")).andExpect(status().isNotFound)
        mvc
            .perform(
                post(
                    "$admin/$id/publish",
                ).header("Authorization", internal).contentType("application/json").content("""{"expectedRevision":4}"""),
            ).andExpect(status().isOk)
        assertThat(countJobs()).isEqualTo(1)
        assertThat(newsAlerts.processNext()).isFalse()
        assertThat(countDispatches()).isEqualTo(1)
    }

    @Test
    fun simultaneousFirstPublicationStillQueuesOneJob() {
        val id = draft("NOTICE", "동시 발행")
        val ready = CountDownLatch(2)
        val start = CountDownLatch(1)
        Executors.newFixedThreadPool(2).use { executor ->
            val publications =
                (1..2).map {
                    executor.submit {
                        ready.countDown()
                        check(start.await(10, TimeUnit.SECONDS))
                        publish(id)
                    }
                }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue()
            start.countDown()
            publications.forEach { it.get(30, TimeUnit.SECONDS) }
        }
        assertThat(countJobs()).isEqualTo(1)
        assertThat(countDispatches()).isZero()
    }

    @Test
    fun publicationSurvivesAnEmptyRecipientSnapshot() {
        jdbc.update("DELETE FROM accounts WHERE id = ?", accountId)
        assertThat(jdbc.queryForObject("SELECT count(*) FROM accounts WHERE status = 'ACTIVE' AND deleted_at IS NULL", Long::class.java))
            .isZero()
        val id = draft("UPDATE", "수신 대상 없음")
        publish(id)
        assertThat(newsAlerts.processNext()).isTrue()
        assertThat(jdbc.queryForObject("SELECT state FROM mate_news_notification_outbox WHERE article_id = ?", String::class.java, id))
            .isEqualTo("SKIPPED_NO_RECIPIENTS")
        assertThat(countDispatches()).isZero()
        mvc.perform(get("$base/$id")).andExpect(status().isOk)
        assertThat(newsAlerts.processNext()).isFalse()
    }

    @Test
    fun publicationOlderThanOneDayIsNotAnnounced() {
        publish(draft("NOTICE", "하루 지난 소식"))
        clock.current.set(clock.instant().plusSeconds(24 * 60 * 60))
        val recent = draft("NOTICE", "방금 발행한 소식")
        publish(recent)

        assertThat(newsAlerts.processNext()).isTrue()
        assertThat(newsAlerts.processNext()).isFalse()

        assertThat(countDispatches()).isEqualTo(1)
        assertThat(jdbc.queryForObject("SELECT article_id FROM mate_news_notification_outbox WHERE state = 'ACCEPTED'", Long::class.java))
            .isEqualTo(recent)
    }

    @Test
    fun transientDispatchFailureWaitsTenSecondsAndConflictingReplayStopsProcessing() {
        val id = draft("NOTICE", "재시도 검증")
        publish(id)
        var attempts = 0
        val failingDispatch =
            mock(AdminNotificationDispatchUseCase::class.java) {
                attempts++
                if (attempts == 1) throw IllegalStateException("synthetic outage")
                throw MateException(AdminNotificationErrorCode.REQUEST_KEY_CONFLICT)
            }
        val worker = ProcessNewsNotificationsService(outbox, failingDispatch, clock)
        val stateSql = "SELECT state FROM mate_news_notification_outbox WHERE article_id = ?"

        assertThat(worker.processNext()).isTrue()
        assertThat(jdbc.queryForObject(stateSql, String::class.java, id)).isEqualTo("WAITING")
        clock.current.set(clock.instant().plusSeconds(9))
        assertThat(worker.processNext()).isFalse()
        clock.current.set(clock.instant().plusSeconds(1))
        assertThat(worker.processNext()).isTrue()
        assertThat(jdbc.queryForObject(stateSql, String::class.java, id)).isEqualTo("FAILED")
        assertThat(worker.processNext()).isFalse()
        assertThat(attempts).isEqualTo(2)
        assertThat(countDispatches()).isZero()
    }

    @Test
    fun outboxInsertFailureRollsBackFirstPublication() {
        val id = draft("NOTICE", "되돌려야 하는 게시글")
        jdbc.execute("ALTER TABLE mate_news_notification_outbox ADD CONSTRAINT reject_synthetic_publication CHECK (article_id <> $id)")
        try {
            mvc
                .perform(
                    post("$admin/$id/publish")
                        .header("Authorization", internal)
                        .contentType("application/json")
                        .content("""{"expectedRevision":1}"""),
                ).andExpect(status().isInternalServerError)
            assertThat(countJobs()).isZero()
            mvc.perform(get("$base/$id")).andExpect(status().isNotFound)
            mvc
                .perform(get("$admin/$id").header("Authorization", internal))
                .andExpect(jsonPath("$.data.status").value("DRAFT"))
                .andExpect(jsonPath("$.data.revision").value(1))
        } finally {
            jdbc.execute("ALTER TABLE mate_news_notification_outbox DROP CONSTRAINT reject_synthetic_publication")
        }
    }

    @Test
    fun openApiExposesPublicReadAndSeparateAdminActions() {
        mvc
            .perform(get("/v3/api-docs"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.paths['/api/v1/news'].get.summary").value("메이트 소식 목록 읽기"))
            .andExpect(jsonPath("$.paths['/api/v1/news'].get.security").doesNotExist())
            .andExpect(jsonPath("$.paths['/api/v1/news/{id}'].get.security").doesNotExist())
            .andExpect(jsonPath("$.paths['/api/v1/news/{id}'].get.responses['404']").exists())
            .andExpect(jsonPath("$.paths['/api/v1/admin/news'].post.responses['201']").exists())
            .andExpect(jsonPath("$.paths['/api/v1/admin/news'].post.security[0].bearerAuth").isArray)
            .andExpect(jsonPath("$.paths['/api/v1/admin/news/{id}'].patch.responses['409']").exists())
            .andExpect(jsonPath("$.paths['/api/v1/admin/news/{id}/publish'].post.responses['409']").exists())
            .andExpect(jsonPath("$.paths['/api/v1/admin/news/{id}/unpublish'].post.responses['404']").exists())
            .andExpect(jsonPath("$.components.schemas.NewsPageResponse.properties.nextCursor").exists())
            .andExpect(jsonPath("$.components.schemas.NewsItemResponse.properties.body").doesNotExist())
            .andExpect(jsonPath("$.components.schemas.NewsItemResponse.properties.summary").exists())
            .andExpect(jsonPath("$.components.schemas.NewsDetailResponse.properties.summary").exists())
            .andExpect(jsonPath("$.components.schemas.NewsDraftRequest.properties.summary").exists())
            .andExpect(jsonPath("$.components.schemas.AdminNewsResponse.properties.summary").exists())
    }

    @Test
    fun summaryIsRequiredSingleLineAndLimitedTo200CodePoints() {
        fun create(summary: String?): org.springframework.test.web.servlet.ResultActions {
            val field = summary?.let { ""","summary":${jsonString(it)}""" } ?: ""
            return mvc.perform(
                post(admin)
                    .header("Authorization", internal)
                    .contentType("application/json")
                    .content("""{"category":"NOTICE","title":"제목"$field,"body":"본문"}"""),
            )
        }
        create(null).andExpect(status().is4xxClientError)
        create("   ").andExpect(status().isBadRequest)
        create("첫 줄\n둘째 줄").andExpect(status().isBadRequest)
        create("a".repeat(201)).andExpect(status().isBadRequest)
        // 이모지는 UTF-16으로 2칸이지만 문자 1개로 센다.
        create("😀".repeat(200)).andExpect(status().isCreated)
        create("a".repeat(200)).andExpect(status().isCreated)
        assertThat(jdbc.queryForObject("SELECT count(*) FROM mate_news_articles", Long::class.java)).isEqualTo(2)
    }

    @Test
    fun adminResponsesAndEditKeepSummaryAndMarkdownBodyExactly() {
        val id = draft("UPDATE", "마크다운 글")
        mvc
            .perform(get("$admin/$id").header("Authorization", internal))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.summary").value("요약 마크다운 글"))
            .andExpect(jsonPath("$.data.body").value(MARKDOWN_BODY))
        publish(id)
        val html = "## 제목\n\n<script>alert(1)</script>\n\n- 항목"
        mvc
            .perform(
                patch("$admin/$id")
                    .header("Authorization", internal)
                    .contentType("application/json")
                    .content(
                        """{"expectedRevision":2,"category":"UPDATE","title":"수정","summary":"수정 요약","body":${jsonString(html)}}""",
                    ),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.summary").value("수정 요약"))
            .andExpect(jsonPath("$.data.body").value(html))
        // 서버는 마크다운을 HTML로 바꾸거나 태그를 지우지 않고 원문을 그대로 돌려준다.
        mvc
            .perform(get("$base/$id"))
            .andExpect(jsonPath("$.data.summary").value("수정 요약"))
            .andExpect(jsonPath("$.data.body").value(html))
        mvc
            .perform(get(base))
            .andExpect(jsonPath("$.data.items[0].summary").value("수정 요약"))
            .andExpect(jsonPath("$.data.items[0].body").doesNotExist())
    }

    private fun jsonString(value: String): String =
        com.fasterxml.jackson.databind
            .ObjectMapper()
            .writeValueAsString(value)

    private fun countJobs(): Long =
        requireNotNull(jdbc.queryForObject("SELECT count(*) FROM mate_news_notification_outbox", Long::class.java))

    private fun countDispatches(): Long =
        requireNotNull(jdbc.queryForObject("SELECT count(*) FROM admin_notification_dispatches", Long::class.java))

    private fun draft(
        category: String,
        title: String,
    ): Long =
        mvc
            .perform(
                post(admin)
                    .header("Authorization", internal)
                    .contentType("application/json")
                    .content(
                        """{"category":"$category","title":"$title","summary":"요약 $title","body":${jsonString(MARKDOWN_BODY)}}""",
                    ),
            ).andExpect(status().isCreated)
            .andExpect(jsonPath("$.data.status").value("DRAFT"))
            .andReturn()
            .response
            .getHeader("Location")!!
            .substringAfterLast('/')
            .toLong()

    private fun publish(id: Long) {
        mvc
            .perform(
                post(
                    "$admin/$id/publish",
                ).header("Authorization", internal).contentType("application/json").content("""{"expectedRevision":1}"""),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.status").value("PUBLISHED"))
            .andExpect(jsonPath("$.data.revision").value(2))
    }
}

@TestConfiguration(proxyBeanMethods = false)
class NewsArticleTestClockConfiguration {
    @Bean
    @Primary
    fun newsArticleTestClock(): NewsArticleTestClock = NewsArticleTestClock()
}

class NewsArticleTestClock : Clock() {
    val current = AtomicReference(Instant.parse("2026-11-24T00:00:00Z"))

    override fun getZone(): ZoneId = ZoneOffset.UTC

    override fun withZone(zone: ZoneId): Clock = Clock.fixed(instant(), zone)

    override fun instant(): Instant = current.get()
}
