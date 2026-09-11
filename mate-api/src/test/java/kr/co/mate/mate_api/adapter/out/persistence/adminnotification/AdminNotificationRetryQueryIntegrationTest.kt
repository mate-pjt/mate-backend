package kr.co.mate.mate_api.adapter.out.persistence.adminnotification

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.adminnotification.AdminNotificationDispatchQueryUseCase
import kr.co.mate.mate_api.application.port.input.adminnotification.AdminNotificationDispatchUseCase
import kr.co.mate.mate_api.application.port.input.adminnotification.AdminNotificationRecipientPageQuery
import kr.co.mate.mate_api.application.port.input.adminnotification.AdminNotificationRetryUseCase
import kr.co.mate.mate_api.application.port.input.adminnotification.RetryAdminNotificationCommand
import kr.co.mate.mate_api.application.service.adminnotification.AdminNotificationClaimService
import kr.co.mate.mate_api.application.service.adminnotification.AdminNotificationDeliveryService
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationDispatchStatus
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationRecipientStatus
import kr.co.mate.mate_api.global.exception.AdminNotificationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import java.util.UUID

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class, AdminNotificationTestClockConfiguration::class)
class AdminNotificationRetryQueryIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired private lateinit var dispatches: AdminNotificationDispatchUseCase

    @Autowired private lateinit var queries: AdminNotificationDispatchQueryUseCase

    @Autowired private lateinit var retries: AdminNotificationRetryUseCase

    @Autowired private lateinit var claims: AdminNotificationClaimService

    @Autowired private lateinit var delivery: AdminNotificationDeliveryService

    @Autowired private lateinit var clock: AdminNotificationTestClock

    @Autowired private lateinit var templates: kr.co.mate.mate_api.application.port.input.adminnotification.AdminNotificationTemplateUseCase

    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean private lateinit var retryPersistence:
        kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationRetryRequestPort

    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean private lateinit var dispatchPersistence:
        kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationDispatchPort
    private lateinit var data: AdminNotificationTestFixture

    @BeforeEach
    fun reset() {
        data = AdminNotificationTestFixture(jdbc)
        data.reset()
        clock.current.set(data.now.toInstant())
    }

    @Test
    fun retry_onlyFailed_preservesReadSuccessAndOriginalSnapshot() {
        val id = partiallyFailed(withSource = true)
        jdbc.update("UPDATE account_notifications SET read_at=?", data.now)
        val before = data.rows("account_notifications")
        val snapshot = data.recipients(id)
        data.account(3)
        val source = queries.find(id).summary.sourceTemplateId!!
        val changed =
            templates.update(
                kr.co.mate.mate_api.application.port.input.adminnotification.UpdateAdminNotificationTemplateCommand(
                    source,
                    1,
                    kr.co.mate.mate_api.domain.adminnotification.AdminNotificationTemplate(
                        "다른출처",
                        kr.co.mate.mate_api.domain.adminnotification
                            .AdminNotificationContent("다른제목", "다른본문"),
                    ),
                    data.actor,
                ),
            )
        templates.disable(
            kr.co.mate.mate_api.application.port.input.adminnotification.DisableAdminNotificationTemplateCommand(
                source,
                changed.revision,
                data.actor,
            ),
        )
        jdbc.update("UPDATE company_memberships SET status='LEFT',ended_at=?,ended_by_account_id=account_id WHERE company_id=1", data.now)
        data.membership(3, 1)
        jdbc.update("UPDATE accounts SET status='SUSPENDED' WHERE id=2")
        val request = RetryAdminNotificationCommand(id, UUID.randomUUID(), queries.find(id).summary.revision, data.actor)
        val accepted = retries.retry(request)
        assertThat(accepted.newAcceptance).isTrue()
        assertThat(accepted.retry.acceptedRecipientCount).isEqualTo(1)
        assertThat(accepted.retry.recoveryRound).isEqualTo(1)
        assertThat(accepted.retry.acceptedRevision).isEqualTo(request.expectedRevision + 1)
        assertThat(data.rows("account_notifications")).isEqualTo(before)
        assertThat(data.recipients(id)).isEqualTo(snapshot)
        assertThat(
            jdbc.queryForObject("SELECT attempt_count FROM admin_notification_recipients WHERE account_id=2", Int::class.java),
        ).isZero()
        assertThat(
            jdbc.queryForObject("SELECT total_attempt_count FROM admin_notification_recipients WHERE account_id=2", Long::class.java),
        ).isEqualTo(5)
        val processing = queries.find(id).summary
        assertThat(processing.status).isEqualTo(AdminNotificationDispatchStatus.PROCESSING)
        assertThat(processing.deliveredCount).isEqualTo(1)
        assertThat(processing.failedCount).isZero()
        assertThat(processing.outstandingCount).isEqualTo(1)
        assertThat(processing.completedAt).isNull()
        val claim = claims.claim(id, 20000)
        assertThat(claim.accountIds).containsExactly(2)
        assertThat(delivery.deliver(claim)).isEqualTo(1)
        val replay = retries.retry(request)
        assertThat(replay.newAcceptance).isFalse()
        assertThat(replay.retry).isEqualTo(accepted.retry)
        assertThat(jdbc.queryForList("SELECT * FROM account_notifications WHERE account_id=1")).isEqualTo(before)
        assertThat(queries.find(id).summary.status).isEqualTo(AdminNotificationDispatchStatus.COMPLETED)
        assertThat(queries.find(id).summary.sourceTemplateName).isEqualTo("원본")
        assertThat(queries.find(id).summary.sourceTemplateRevision).isEqualTo(1)
        assertThat(queries.find(id).body).isEqualTo("검증 본문")
        error(
            AdminNotificationErrorCode.REQUEST_KEY_CONFLICT,
        ) { retries.retry(request.copy(expectedRevision = request.expectedRevision + 1)) }
    }

    @Test
    fun retry_inProgressStaleAndMissing_returnsExactErrors() {
        data.account(1)
        val accepted = dispatches.confirm(data.command()).dispatch.summary
        error(AdminNotificationErrorCode.RETRY_NOT_ALLOWED) {
            retries.retry(RetryAdminNotificationCommand(accepted.dispatchId, UUID.randomUUID(), accepted.revision, data.actor))
        }
        error(AdminNotificationErrorCode.REVISION_CONFLICT) {
            retries.retry(
                RetryAdminNotificationCommand(
                    accepted.dispatchId,
                    UUID.randomUUID(),
                    accepted.revision + 1,
                    data.actor,
                ),
            )
        }
        error(
            AdminNotificationErrorCode.DISPATCH_NOT_FOUND,
        ) { retries.retry(RetryAdminNotificationCommand(999, UUID.randomUUID(), 1, data.actor)) }
    }

    @Test
    fun retry_processingWithOwnedClaim_isRejectedWithoutMutation() {
        data.account(1)
        val id =
            dispatches
                .confirm(data.command())
                .dispatch.summary.dispatchId
        val owned = claims.claim(id, 20000)
        assertThat(owned.accountIds).containsExactly(1)
        val processing = queries.find(id).summary
        assertThat(processing.status).isEqualTo(AdminNotificationDispatchStatus.PROCESSING)
        val before = data.rows("admin_notification_dispatches")
        val recipients = data.rows("admin_notification_recipients")
        error(AdminNotificationErrorCode.RETRY_NOT_ALLOWED) {
            retries.retry(RetryAdminNotificationCommand(id, UUID.randomUUID(), processing.revision, data.actor))
        }
        assertThat(data.rows("admin_notification_dispatches")).isEqualTo(before)
        assertThat(data.rows("admin_notification_recipients")).isEqualTo(recipients)
        assertThat(data.count("admin_notification_retry_requests")).isZero()
        assertThat(data.count("account_notifications")).isZero()
    }

    @Test
    fun recipients_cursorExclusiveAndTerminalStatus_keepsSafeFields() {
        data.accounts(101)
        val id =
            dispatches
                .confirm(data.command())
                .dispatch.summary.dispatchId
        val first = queries.recipients(AdminNotificationRecipientPageQuery(id, size = 100))
        assertThat(first.content.map { it.accountId }).containsExactlyElementsOf((1L..100L).toList())
        assertThat(first.nextAfterAccountId).isEqualTo(100)
        val last = queries.recipients(AdminNotificationRecipientPageQuery(id, afterAccountId = first.nextAfterAccountId, size = 100))
        assertThat(last.content.map { it.accountId }).containsExactly(101)
        assertThat(last.nextAfterAccountId).isNull()
        assertThat(queries.recipients(AdminNotificationRecipientPageQuery(id, afterAccountId = 999)).content).isEmpty()
        assertThat(
            queries.recipients(AdminNotificationRecipientPageQuery(id, status = AdminNotificationRecipientStatus.FAILED)).content,
        ).isEmpty()
        error(AdminNotificationErrorCode.DISPATCH_NOT_FOUND) { queries.recipients(AdminNotificationRecipientPageQuery(999)) }
        val claim = claims.claim(id, 20000)
        delivery.deliver(claim.copy(accountIds = listOf(1)))
        val filtered = queries.recipients(AdminNotificationRecipientPageQuery(id, status = AdminNotificationRecipientStatus.DELIVERED))
        assertThat(filtered.content.single().accountId).isEqualTo(1)
        assertThat(filtered.content.single().failureCode).isNull()
        assertThat(queries.find(id).summary.outstandingCount).isEqualTo(100)
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = ["same", "different-key", "different-revision"])
    fun retry_concurrentRequests_reopenOnceAndRespectKeyPriority(variation: String) {
        val id = partiallyFailed()
        val request = RetryAdminNotificationCommand(id, UUID.randomUUID(), queries.find(id).summary.revision, data.actor)
        val next =
            when (variation) {
                "different-key" -> request.copy(requestKey = UUID.randomUUID())
                "different-revision" -> request.copy(expectedRevision = request.expectedRevision + 1)
                else -> request
            }
        val reopened = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        val winner =
            java.util.concurrent.atomic
                .AtomicInteger()
        val waiter =
            java.util.concurrent.atomic
                .AtomicInteger()
        org.mockito.Mockito
            .doAnswer { invocation ->
                val result = invocation.callRealMethod()
                winner.set(jdbc.queryForObject("SELECT pg_backend_pid()", Int::class.java)!!)
                reopened.countDown()
                check(release.await(5, java.util.concurrent.TimeUnit.SECONDS))
                result
            }.`when`(retryPersistence)
            .reopen(
                org.mockito.ArgumentMatchers.any(
                    kr.co.mate.mate_api.application.port.out.adminnotification.ReopenAdminNotificationRecipientsCommand::class.java,
                )
                    ?: kr.co.mate.mate_api.application.port.out.adminnotification.ReopenAdminNotificationRecipientsCommand(
                        id,
                        request.requestKey,
                        "0".repeat(64),
                        request.expectedRevision,
                        1,
                        data.actor,
                        data.now,
                    ),
                anyBudget(),
            )
        org.mockito.Mockito
            .doAnswer { invocation ->
                waiter.set(jdbc.queryForObject("SELECT pg_backend_pid()", Int::class.java)!!)
                invocation.callRealMethod()
            }.`when`(dispatchPersistence)
            .find(org.mockito.ArgumentMatchers.anyLong(), org.mockito.ArgumentMatchers.anyBoolean(), anyBudget())
        val pool =
            java.util.concurrent.Executors
                .newFixedThreadPool(2)
        try {
            val first =
                pool.submit<kr.co.mate.mate_api.application.port.input.adminnotification.AdminNotificationRetryAcceptanceResult> {
                    retries.retry(request)
                }
            assertThat(reopened.await(5, java.util.concurrent.TimeUnit.SECONDS)).isTrue()
            val second =
                pool
                    .submit<Result<kr.co.mate.mate_api.application.port.input.adminnotification.AdminNotificationRetryAcceptanceResult>> {
                        runCatching { retries.retry(next) }
                    }
            val deadline =
                System.nanoTime() +
                    java.util.concurrent.TimeUnit.MILLISECONDS
                        .toNanos(1500)
            var blocked = false
            while (System.nanoTime() < deadline) {
                blocked = jdbc.queryForObject("SELECT ?=ANY(pg_blocking_pids(?))", Boolean::class.java, winner.get(), waiter.get()) == true
                if (blocked) break
                java.util.concurrent.locks.LockSupport
                    .parkNanos(
                        java.util.concurrent.TimeUnit.MILLISECONDS
                            .toNanos(5),
                    )
            }
            assertThat(blocked).isTrue()
            release.countDown()
            val accepted = first.get(5, java.util.concurrent.TimeUnit.SECONDS)
            val result = second.get(5, java.util.concurrent.TimeUnit.SECONDS)
            assertThat(accepted.newAcceptance).isTrue()
            if (variation == "same") {
                assertThat(result.getOrThrow().newAcceptance).isFalse()
                assertThat(result.getOrThrow().retry).isEqualTo(accepted.retry)
            } else {
                val expected =
                    if (variation ==
                        "different-key"
                    ) {
                        AdminNotificationErrorCode.REVISION_CONFLICT
                    } else {
                        AdminNotificationErrorCode.REQUEST_KEY_CONFLICT
                    }
                assertThat((result.exceptionOrNull() as MateException).errorCode).isEqualTo(expected)
            }
            assertThat(data.count("admin_notification_retry_requests")).isEqualTo(1)
            assertThat(
                jdbc.queryForObject("SELECT attempt_count FROM admin_notification_recipients WHERE account_id=2", Int::class.java),
            ).isZero()
            assertThat(
                jdbc.queryForObject("SELECT total_attempt_count FROM admin_notification_recipients WHERE account_id=2", Long::class.java),
            ).isEqualTo(5)
        } finally {
            release.countDown()
            pool.shutdown()
            assertThat(pool.awaitTermination(10, java.util.concurrent.TimeUnit.SECONDS)).isTrue()
        }
    }

    private fun anyBudget(): kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationDbBudget =
        org.mockito.ArgumentMatchers.any(kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationDbBudget::class.java)
            ?: kr.co.mate.mate_api.application.port.out.adminnotification
                .AdminNotificationDbBudget(10000, 2000)

    @Test
    fun retry_requestInsertFails_reopenedRecipientAndCountersRollBack() {
        val id = partiallyFailed()
        val request = RetryAdminNotificationCommand(id, UUID.randomUUID(), queries.find(id).summary.revision, data.actor)
        val beforeRecipients = data.rows("admin_notification_recipients")
        val beforeDispatches = data.rows("admin_notification_dispatches")
        val beforeNotifications = data.rows("account_notifications")
        jdbc.execute("CREATE SEQUENCE synthetic_g7_reopen_observed")
        try {
            jdbc.execute(
                """
                CREATE FUNCTION synthetic_g7_fail_request() RETURNS trigger LANGUAGE plpgsql AS ${'$'}${'$'}
                BEGIN
                    IF (SELECT count(*) FROM admin_notification_recipients WHERE status='PENDING' AND attempt_count=0 AND total_attempt_count=5)=1 THEN
                        PERFORM nextval('synthetic_g7_reopen_observed');
                    END IF;
                    RAISE EXCEPTION 'synthetic-g7-request-insert';
                END ${'$'}${'$'}
                """.trimIndent(),
            )
            jdbc.execute(
                "CREATE TRIGGER synthetic_g7_failure BEFORE INSERT ON admin_notification_retry_requests FOR EACH ROW EXECUTE FUNCTION synthetic_g7_fail_request()",
            )
            assertThatThrownBy { retries.retry(request) }.isInstanceOf(MateException::class.java)
            assertThat(jdbc.queryForObject("SELECT is_called FROM synthetic_g7_reopen_observed", Boolean::class.java)).isTrue()
            assertThat(data.rows("admin_notification_recipients")).isEqualTo(beforeRecipients)
            assertThat(data.rows("admin_notification_dispatches")).isEqualTo(beforeDispatches)
            assertThat(data.rows("account_notifications")).isEqualTo(beforeNotifications)
            assertThat(data.count("admin_notification_retry_requests")).isZero()
        } finally {
            jdbc.execute("DROP TRIGGER IF EXISTS synthetic_g7_failure ON admin_notification_retry_requests")
            jdbc.execute("DROP FUNCTION IF EXISTS synthetic_g7_fail_request()")
            jdbc.execute("DROP SEQUENCE synthetic_g7_reopen_observed")
        }
        assertThat(retries.retry(request).newAcceptance).isTrue()
    }

    @Test
    fun history_sameTimestampStatusAndLargePage_keepsStableOrderAndCounts() {
        data.account(1)
        val ids =
            (1..3).map {
                dispatches
                    .confirm(data.command())
                    .dispatch.summary.dispatchId
            }

        fun page(
            number: Int,
            status: AdminNotificationDispatchStatus? = null,
        ) = queries.findPage(
            kr.co.mate.mate_api.application.port.input.adminnotification.AdminNotificationDispatchPageQuery(
                kr.co.mate.mate_api.application.port.input.adminnotification
                    .AdminNotificationPageQuery(number, 2),
                status,
            ),
        )
        assertThat(page(0).content.map { it.dispatchId }).containsExactly(ids[2], ids[1])
        assertThat(page(1).content.map { it.dispatchId }).containsExactly(ids[0])
        assertThat(page(0).totalElements).isEqualTo(3)
        assertThat(page(Int.MAX_VALUE).content).isEmpty()
        assertThat(page(Int.MAX_VALUE).totalElements).isEqualTo(3)
        val claim = claims.claim(ids[0], 20000)
        assertThat(queries.find(ids[0]).summary.status).isEqualTo(AdminNotificationDispatchStatus.PROCESSING)
        assertThat(queries.find(ids[0]).summary.completedAt).isNull()
        delivery.fail(claim)
        assertThat(queries.find(ids[0]).summary.status).isEqualTo(AdminNotificationDispatchStatus.PROCESSING)
        assertThat(page(0, AdminNotificationDispatchStatus.PROCESSING).content.map { it.dispatchId }).containsExactly(ids[0])
        assertThat(page(0, AdminNotificationDispatchStatus.ACCEPTED).totalElements).isEqualTo(2)
        assertThat(page(0, AdminNotificationDispatchStatus.COMPLETED).content).isEmpty()
        assertThat(queries.find(ids[0]).body).isEqualTo("검증 본문")
    }

    @Test
    fun recipients_gappedIdsAndOtherDispatch_haveExclusiveIndependentCursors() {
        listOf(1L, 10L, 100L).forEach { data.account(it) }
        val id =
            dispatches
                .confirm(data.command())
                .dispatch.summary.dispatchId
        val other =
            dispatches
                .confirm(
                    data.command(
                        kr.co.mate.mate_api.domain.adminnotification.AdminNotificationTarget(
                            kr.co.mate.mate_api.domain.adminnotification.AdminNotificationTargetType.ACCOUNT,
                            accountId = 10,
                        ),
                    ),
                ).dispatch.summary.dispatchId
        val middle = queries.recipients(AdminNotificationRecipientPageQuery(id, afterAccountId = 1, size = 1))
        assertThat(middle.content.map { it.accountId }).containsExactly(10)
        assertThat(middle.nextAfterAccountId).isEqualTo(10)
        val end = queries.recipients(AdminNotificationRecipientPageQuery(id, afterAccountId = 10, size = 1))
        assertThat(end.content.map { it.accountId }).containsExactly(100)
        assertThat(end.nextAfterAccountId).isNull()
        assertThat(queries.recipients(AdminNotificationRecipientPageQuery(other)).content.map { it.accountId }).containsExactly(10)
    }

    @Test
    fun history_allFailedReadModelAndCompletedRetryRejection_matchIndependentCounts() {
        data.account(1)
        val id =
            dispatches
                .confirm(data.command())
                .dispatch.summary.dispatchId
        var now = data.now
        repeat(5) { attempt ->
            delivery.fail(claims.claim(id, 20000))
            if (attempt < 4) {
                now = now.plusSeconds(listOf(30L, 60L, 120L, 240L)[attempt])
                clock.current.set(now.toInstant())
            }
        }
        val failed = queries.find(id).summary
        assertThat(failed.status).isEqualTo(AdminNotificationDispatchStatus.FAILED)
        assertThat(failed.recipientCount).isEqualTo(1)
        assertThat(failed.failedCount).isEqualTo(1)
        assertThat(failed.deliveredCount).isZero()
        assertThat(failed.outstandingCount).isZero()
        assertThat(failed.completedAt).isNotNull()
        assertThat(
            jdbc.queryForObject("SELECT count(*) FROM admin_notification_recipients WHERE status='FAILED'", Long::class.java),
        ).isEqualTo(failed.failedCount)
        retries.retry(RetryAdminNotificationCommand(id, UUID.randomUUID(), failed.revision, data.actor))
        delivery.deliver(claims.claim(id, 20000))
        val completed = queries.find(id).summary
        assertThat(completed.status).isEqualTo(AdminNotificationDispatchStatus.COMPLETED)
        error(AdminNotificationErrorCode.RETRY_NOT_ALLOWED) {
            retries.retry(RetryAdminNotificationCommand(id, UUID.randomUUID(), completed.revision, data.actor))
        }
    }

    private fun partiallyFailed(withSource: Boolean = false): Long {
        data.accounts(2)
        val command =
            if (withSource) {
                data.company(1)
                data.membership(1, 1)
                data.membership(2, 1)
                val source =
                    templates.create(
                        kr.co.mate.mate_api.application.port.input.adminnotification.CreateAdminNotificationTemplateCommand(
                            kr.co.mate.mate_api.domain.adminnotification.AdminNotificationTemplate(
                                "원본",
                                kr.co.mate.mate_api.domain.adminnotification
                                    .AdminNotificationContent("원제목", "원본문"),
                            ),
                            data.actor,
                        ),
                    )
                data
                    .command(
                        kr.co.mate.mate_api.domain.adminnotification.AdminNotificationTarget(
                            kr.co.mate.mate_api.domain.adminnotification.AdminNotificationTargetType.COMPANY_ACTIVE_MEMBERS,
                            companyId = 1,
                        ),
                    ).copy(
                        templateReference =
                            kr.co.mate.mate_api.domain.adminnotification
                                .AdminNotificationTemplateReference(source.templateId, 1),
                    )
            } else {
                data.command()
            }
        val id =
            dispatches
                .confirm(command)
                .dispatch.summary.dispatchId
        val first = claims.claim(id, 20000)
        delivery.deliver(first.copy(accountIds = listOf(1)))
        var failed = first.copy(accountIds = listOf(2))
        var current = data.now
        for (attempt in 1..5) {
            assertThat(delivery.fail(failed)).isEqualTo(1)
            if (attempt < 5) {
                current = current.plusSeconds(listOf(30L, 60L, 120L, 240L)[attempt - 1])
                clock.current.set(current.toInstant())
                failed = claims.claim(id, 20000)
            }
        }
        val terminal = queries.find(id).summary
        assertThat(terminal.status).isEqualTo(AdminNotificationDispatchStatus.PARTIALLY_FAILED)
        assertThat(terminal.recipientCount).isEqualTo(2)
        assertThat(terminal.deliveredCount).isEqualTo(1)
        assertThat(terminal.failedCount).isEqualTo(1)
        assertThat(terminal.outstandingCount).isZero()
        return id
    }

    private fun error(
        code: AdminNotificationErrorCode,
        action: () -> Unit,
    ) {
        assertThatThrownBy(action).isInstanceOfSatisfying(MateException::class.java) { assertThat(it.errorCode).isEqualTo(code) }
    }
}
