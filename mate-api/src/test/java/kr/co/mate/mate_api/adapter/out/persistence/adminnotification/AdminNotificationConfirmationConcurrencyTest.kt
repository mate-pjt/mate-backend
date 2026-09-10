package kr.co.mate.mate_api.adapter.out.persistence.adminnotification

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.adminnotification.AdminNotificationDispatchAcceptanceResult
import kr.co.mate.mate_api.application.port.input.adminnotification.AdminNotificationDispatchUseCase
import kr.co.mate.mate_api.application.port.input.adminnotification.AdminNotificationTemplateUseCase
import kr.co.mate.mate_api.application.port.input.adminnotification.CreateAdminNotificationTemplateCommand
import kr.co.mate.mate_api.application.port.input.adminnotification.DisableAdminNotificationTemplateCommand
import kr.co.mate.mate_api.application.port.input.adminnotification.UpdateAdminNotificationTemplateCommand
import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationDbBudget
import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationDispatchPort
import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationRecipientSnapshotPort
import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationTemplatePort
import kr.co.mate.mate_api.application.port.out.adminnotification.CopyAdminNotificationRecipientsCommand
import kr.co.mate.mate_api.application.port.out.adminnotification.ReserveAdminNotificationDispatchCommand
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationContent
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationTarget
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationTargetType
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationTemplate
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationTemplateReference
import kr.co.mate.mate_api.global.exception.AdminNotificationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyBoolean
import org.mockito.ArgumentMatchers.anyLong
import org.mockito.Mockito.doAnswer
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.LockSupport

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class, AdminNotificationTestClockConfiguration::class)
class AdminNotificationConfirmationConcurrencyTest {
    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired private lateinit var dispatches: AdminNotificationDispatchUseCase

    @Autowired private lateinit var clock: AdminNotificationTestClock

    @Autowired private lateinit var templates: AdminNotificationTemplateUseCase

    @Autowired private lateinit var transactionManager: org.springframework.transaction.PlatformTransactionManager

    @MockitoSpyBean private lateinit var snapshots: AdminNotificationRecipientSnapshotPort

    @MockitoSpyBean private lateinit var persistence: AdminNotificationDispatchPort

    @MockitoSpyBean private lateinit var templatePersistence: AdminNotificationTemplatePort
    private lateinit var data: AdminNotificationTestFixture

    @BeforeEach
    fun reset() {
        data = AdminNotificationTestFixture(jdbc)
        data.reset()
        data.accounts(2)
        clock.current.set(data.now.toInstant())
    }

    @Test
    fun confirm_overlappingSameKey_commitsOneCompleteSnapshot() = race(false, false)

    @Test
    fun confirm_overlappingDifferentPayload_conflictsAfterWinner() = race(true, false)

    @Test
    fun confirm_keyOwnerRollsBack_waiterCanAccept() = race(false, true)

    @Test
    fun confirm_waitingLoserAfterSourceAndTargetChanges_rereadsOriginalSuccess() = race(false, false, true)

    private fun race(
        differentPayload: Boolean,
        rollbackWinner: Boolean,
        mutateAfterWinner: Boolean = false,
    ) {
        val copied = CountDownLatch(1)
        val release = CountDownLatch(1)
        val calls = AtomicInteger()
        val winnerPid = AtomicInteger()
        val loserPid = AtomicInteger()
        val reserveCalls = AtomicInteger()
        val loserReserved = CountDownLatch(1)
        val allowReread = CountDownLatch(if (mutateAfterWinner) 1 else 0)
        doAnswer { invocation ->
            val pid = jdbc.queryForObject("SELECT pg_backend_pid()", Int::class.java)!!
            if (reserveCalls.incrementAndGet() == 1) winnerPid.set(pid) else loserPid.set(pid)
            val result = invocation.callRealMethod()
            if (result == null && mutateAfterWinner) {
                loserReserved.countDown()
                check(allowReread.await(5, TimeUnit.SECONDS))
            }
            result
        }.`when`(persistence).reserve(
            any(ReserveAdminNotificationDispatchCommand::class.java)
                ?: ReserveAdminNotificationDispatchCommand(
                    data.command().requestKey,
                    "0".repeat(64),
                    data.command().target,
                    data.command().content,
                    data.actor,
                    data.now,
                ),
            anyBudget(),
        )
        doAnswer { invocation ->
            val result = invocation.callRealMethod()
            if (calls.incrementAndGet() == 1) {
                copied.countDown()
                check(release.await(5, TimeUnit.SECONDS))
                if (rollbackWinner) throw IllegalStateException("synthetic-owner-rollback")
            }
            result
        }.`when`(snapshots).copy(anyCommand(), anyBudget())
        val executor = Executors.newFixedThreadPool(2)
        val source =
            if (mutateAfterWinner) {
                templates.create(
                    CreateAdminNotificationTemplateCommand(
                        AdminNotificationTemplate("원본", AdminNotificationContent("원제목", "원본문")),
                        data.actor,
                    ),
                )
            } else {
                null
            }
        val command =
            if (source ==
                null
            ) {
                data.command()
            } else {
                data
                    .command(
                        AdminNotificationTarget(AdminNotificationTargetType.ACCOUNT, accountId = 1),
                    ).copy(templateReference = AdminNotificationTemplateReference(source.templateId, 1))
            }
        try {
            val first = executor.submit<Result<AdminNotificationDispatchAcceptanceResult>> { runCatching { dispatches.confirm(command) } }
            assertThat(copied.await(5, TimeUnit.SECONDS)).isTrue()
            // copy는 실행됐지만 아직 commit 전이므로 독립 연결에서 준비 행/명단은 보이지 않는다.
            assertThat(data.count("admin_notification_dispatches")).isZero()
            assertThat(data.count("admin_notification_recipients")).isZero()
            val secondCommand = if (differentPayload) command.copy(content = AdminNotificationContent("다른제목", "다른본문")) else command
            val second =
                executor.submit<Result<AdminNotificationDispatchAcceptanceResult>> {
                    runCatching {
                        dispatches.confirm(
                            secondCommand,
                        )
                    }
                }
            awaitBlocked(loserPid, winnerPid.get())
            release.countDown()
            val one = first.get(5, TimeUnit.SECONDS)
            if (source != null) {
                assertThat(loserReserved.await(5, TimeUnit.SECONDS)).isTrue()
                templates.update(
                    UpdateAdminNotificationTemplateCommand(
                        source.templateId,
                        1,
                        AdminNotificationTemplate("변경", AdminNotificationContent("변경제목", "변경본문")),
                        data.actor,
                    ),
                )
                templates.disable(DisableAdminNotificationTemplateCommand(source.templateId, 2, data.actor))
                boundedMutation { jdbc.update("UPDATE accounts SET status='SUSPENDED',deleted_at=? WHERE id=1", data.now) }
                allowReread.countDown()
            }
            val two = second.get(5, TimeUnit.SECONDS)
            if (rollbackWinner) {
                assertThat(one.exceptionOrNull()).isInstanceOf(IllegalStateException::class.java)
                assertThat(two.getOrThrow().newAcceptance).isTrue()
            } else if (differentPayload) {
                assertThat(one.getOrThrow().newAcceptance).isTrue()
                assertThat((two.exceptionOrNull() as MateException).errorCode).isEqualTo(AdminNotificationErrorCode.REQUEST_KEY_CONFLICT)
            } else {
                assertThat(one.getOrThrow().newAcceptance).isTrue()
                assertThat(two.getOrThrow().newAcceptance).isFalse()
                assertThat(two.getOrThrow().dispatch).isEqualTo(one.getOrThrow().dispatch)
            }
            assertThat(data.count("admin_notification_dispatches")).isEqualTo(1)
            assertThat(data.count("admin_notification_recipients")).isEqualTo(if (source == null) 2 else 1)
            assertThat(calls.get()).isEqualTo(if (rollbackWinner) 2 else 1)
        } finally {
            release.countDown()
            allowReread.countDown()
            executor.shutdown()
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue()
        }
    }

    @Test
    fun confirm_membershipChangesBeforeStatement_usesNewRecipientSet() {
        data.company(1)
        data.membership(1, 1)
        data.account(3)
        data.membership(3, 1)
        boundedMutation {
            jdbc.update("UPDATE company_memberships SET status='REMOVED',ended_at=?,ended_by_account_id=3 WHERE account_id=1", data.now)
            data.membership(2, 1)
        }
        val result =
            dispatches.confirm(
                data.command(AdminNotificationTarget(AdminNotificationTargetType.COMPANY_ACTIVE_MEMBERS, companyId = 1)),
            )
        assertThat(data.recipients(result.dispatch.summary.dispatchId)).containsExactly(2, 3)
    }

    @Test
    fun template_twoUpdatesOfSameRevision_exactlyOneWins() = templateRace(false)

    @Test
    fun template_updateAndDisableOfSameRevision_exactlyOneWins() = templateRace(true)

    private fun templateRace(disableSecond: Boolean) {
        val source =
            templates.create(
                CreateAdminNotificationTemplateCommand(AdminNotificationTemplate("원본", AdminNotificationContent("제목", "본문")), data.actor),
            )
        val firstPid = AtomicInteger()
        val secondPid = AtomicInteger()
        val calls = AtomicInteger()
        val locked = CountDownLatch(1)
        val release = CountDownLatch(1)
        doAnswer { invocation ->
            val first = calls.incrementAndGet() == 1
            val pid = jdbc.queryForObject("SELECT pg_backend_pid()", Int::class.java)!!
            if (first) firstPid.set(pid) else secondPid.set(pid)
            val result = invocation.callRealMethod()
            if (first) {
                locked.countDown()
                check(release.await(5, TimeUnit.SECONDS))
            }
            result
        }.`when`(templatePersistence).find(anyLong(), anyBoolean(), anyBudget())
        val pool = Executors.newFixedThreadPool(2)
        try {
            val first =
                pool.submit<Result<Unit>> {
                    runCatching {
                        templates.update(
                            UpdateAdminNotificationTemplateCommand(
                                source.templateId,
                                1,
                                AdminNotificationTemplate("변경A", AdminNotificationContent("제목A", "본문A")),
                                data.actor,
                            ),
                        )
                        Unit
                    }
                }
            assertThat(locked.await(5, TimeUnit.SECONDS)).isTrue()
            val second =
                pool.submit<Result<Unit>> {
                    runCatching {
                        if (disableSecond) {
                            templates.disable(DisableAdminNotificationTemplateCommand(source.templateId, 1, data.actor))
                        } else {
                            templates.update(
                                UpdateAdminNotificationTemplateCommand(
                                    source.templateId,
                                    1,
                                    AdminNotificationTemplate("변경B", AdminNotificationContent("제목B", "본문B")),
                                    data.actor,
                                ),
                            )
                        }
                        Unit
                    }
                }
            awaitBlocked(secondPid, firstPid.get())
            release.countDown()
            val results = listOf(first.get(5, TimeUnit.SECONDS), second.get(5, TimeUnit.SECONDS))
            assertThat(results.count { it.isSuccess }).isEqualTo(1)
            assertThat(
                (
                    results
                        .single {
                            it.isFailure
                        }.exceptionOrNull() as MateException
                ).errorCode,
            ).isEqualTo(AdminNotificationErrorCode.REVISION_CONFLICT)
            assertThat(templates.find(source.templateId).revision).isEqualTo(2)
        } finally {
            release.countDown()
            pool.shutdown()
            assertThat(pool.awaitTermination(10, TimeUnit.SECONDS)).isTrue()
        }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = [true, false])
    fun template_changeAndConfirmation_observeOneLockedRevision(confirmFirst: Boolean) {
        val source =
            templates.create(
                CreateAdminNotificationTemplateCommand(AdminNotificationTemplate("원본", AdminNotificationContent("제목", "본문")), data.actor),
            )
        val command = data.command().copy(templateReference = AdminNotificationTemplateReference(source.templateId, 1))
        val update =
            UpdateAdminNotificationTemplateCommand(
                source.templateId,
                1,
                AdminNotificationTemplate("변경", AdminNotificationContent("수정제목", "수정본문")),
                data.actor,
            )
        val locked = CountDownLatch(1)
        val release = CountDownLatch(1)
        val firstPid = AtomicInteger()
        val secondPid = AtomicInteger()
        val calls = AtomicInteger()
        doAnswer { invocation ->
            val first = calls.incrementAndGet() == 1
            val pid = jdbc.queryForObject("SELECT pg_backend_pid()", Int::class.java)!!
            if (first) firstPid.set(pid) else secondPid.set(pid)
            val result = invocation.callRealMethod()
            if (first) {
                locked.countDown()
                check(release.await(5, TimeUnit.SECONDS))
            }
            result
        }.`when`(templatePersistence).find(anyLong(), anyBoolean(), anyBudget())
        val pool = Executors.newFixedThreadPool(2)
        try {
            val first =
                pool.submit<Result<Any>> {
                    runCatching {
                        if (confirmFirst) {
                            dispatches.confirm(
                                command,
                            )
                        } else {
                            templates.update(update)
                        }
                    }
                }
            assertThat(locked.await(5, TimeUnit.SECONDS)).isTrue()
            val second =
                pool.submit<Result<Any>> {
                    runCatching {
                        if (confirmFirst) {
                            templates.update(
                                update,
                            )
                        } else {
                            dispatches.confirm(command)
                        }
                    }
                }
            awaitBlocked(secondPid, firstPid.get())
            release.countDown()
            val one = first.get(5, TimeUnit.SECONDS).getOrThrow()
            val two = second.get(5, TimeUnit.SECONDS)
            if (confirmFirst) {
                assertThat(two.isSuccess).isTrue()
                val accepted = one as AdminNotificationDispatchAcceptanceResult
                val row =
                    jdbc.queryForMap(
                        "SELECT source_template_name,source_template_revision,title,body FROM admin_notification_dispatches WHERE id=?",
                        accepted.dispatch.summary.dispatchId,
                    )
                assertThat(row["source_template_name"]).isEqualTo("원본")
                assertThat(row["source_template_revision"]).isEqualTo(1L)
                assertThat(row["title"]).isEqualTo(command.content.title)
                assertThat(row["body"]).isEqualTo(command.content.body)
            } else {
                assertThat((two.exceptionOrNull() as MateException).errorCode).isEqualTo(AdminNotificationErrorCode.REVISION_CONFLICT)
                assertThat(data.count("admin_notification_dispatches")).isZero()
                assertThat(data.count("admin_notification_recipients")).isZero()
            }
        } finally {
            release.countDown()
            pool.shutdown()
            assertThat(pool.awaitTermination(10, TimeUnit.SECONDS)).isTrue()
        }
    }

    @Test
    fun confirm_membershipChangesAfterCopy_preservesCommittedRecipientSet() {
        data.company(1)
        data.membership(1, 1)
        val copied = CountDownLatch(1)
        val release = CountDownLatch(1)
        doAnswer { invocation ->
            val result = invocation.callRealMethod()
            copied.countDown()
            check(release.await(5, TimeUnit.SECONDS))
            result
        }.`when`(snapshots).copy(anyCommand(), anyBudget())
        val executor = Executors.newSingleThreadExecutor()
        try {
            val future =
                executor.submit<AdminNotificationDispatchAcceptanceResult> {
                    dispatches.confirm(
                        data.command(AdminNotificationTarget(AdminNotificationTargetType.COMPANY_ACTIVE_MEMBERS, companyId = 1)),
                    )
                }
            assertThat(copied.await(5, TimeUnit.SECONDS)).isTrue()
            boundedMutation {
                jdbc.update("UPDATE company_memberships SET status='LEFT',ended_at=?,ended_by_account_id=1 WHERE account_id=1", data.now)
                data.membership(2, 1)
            }
            release.countDown()
            val accepted = future.get(5, TimeUnit.SECONDS)
            assertThat(data.recipients(accepted.dispatch.summary.dispatchId)).containsExactly(1)
        } finally {
            release.countDown()
            executor.shutdown()
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue()
        }
    }

    @Test
    fun confirm_membershipChangesDuringInsertSelect_preservesStatementSnapshot() {
        data.company(1)
        data.membership(1, 1)
        data.account(3)
        data.membership(3, 1)
        val copyingPid = AtomicInteger()
        doAnswer { invocation ->
            copyingPid.set(jdbc.queryForObject("SELECT pg_backend_pid()", Int::class.java)!!)
            invocation.callRealMethod()
        }.`when`(snapshots).copy(anyCommand(), anyBudget())
        val executor = Executors.newSingleThreadExecutor()
        jdbc.dataSource!!.connection.use { blocker ->
            blocker.autoCommit = false
            blocker.createStatement().use {
                it.execute("SET LOCAL lock_timeout='1s'")
                it.execute("SET LOCAL statement_timeout='2s'")
            }
            val blockerPid =
                blocker.createStatement().use { statement ->
                    statement.executeQuery("SELECT pg_backend_pid()").use { row ->
                        row.next()
                        row.getInt(1)
                    }
                }
            try {
                blocker.createStatement().use { it.executeQuery("SELECT id FROM accounts WHERE id=1 FOR UPDATE").close() }
                val future =
                    executor.submit<AdminNotificationDispatchAcceptanceResult> {
                        dispatches.confirm(
                            data.command(AdminNotificationTarget(AdminNotificationTargetType.COMPANY_ACTIVE_MEMBERS, companyId = 1)),
                        )
                    }
                // 수신자 INSERT의 실제 FK 잠금 대기 중이어야 한다. copy 호출 전/후 latch만으로 대체하지 않는다.
                awaitBlocked(copyingPid, blockerPid, "WITH selected AS MATERIALIZED")
                boundedMutation {
                    // 계정1은 FK 장벽으로 잠겼다. 같은 회사의 별도 구성원3이 제거하는 실제 가능한 이력을 쓴다.
                    jdbc.update(
                        "UPDATE company_memberships SET status='REMOVED',ended_at=?,ended_by_account_id=3 WHERE account_id=1",
                        data.now,
                    )
                    data.membership(2, 1)
                }
                blocker.commit()
                val accepted = future.get(5, TimeUnit.SECONDS)
                assertThat(data.recipients(accepted.dispatch.summary.dispatchId)).containsExactly(1, 3)
            } finally {
                blocker.rollback()
                executor.shutdown()
                assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue()
            }
        }
    }

    private fun awaitBlocked(
        waiter: AtomicInteger,
        blocker: Int,
        statementPrefix: String? = null,
    ) {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(1500)
        while (System.nanoTime() < deadline) {
            if (jdbc.queryForObject(
                    "SELECT EXISTS(SELECT 1 FROM pg_stat_activity WHERE datname=current_database() AND pid=? AND ?=ANY(pg_blocking_pids(pid)) AND (?::text IS NULL OR query LIKE ?))",
                    Boolean::class.java,
                    waiter.get(),
                    blocker,
                    statementPrefix,
                    statementPrefix?.let { "$it%" },
                ) == true
            ) {
                return
            }
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(5))
        }
        throw AssertionError("expected known request PID and winner blocker were not observed")
    }

    private fun boundedMutation(action: () -> Unit) {
        val transaction =
            org.springframework.transaction.support
                .TransactionTemplate(transactionManager)
        transaction.timeout = 2
        transaction.executeWithoutResult {
            jdbc.execute("SET LOCAL lock_timeout='500ms'")
            jdbc.execute("SET LOCAL statement_timeout='1s'")
            action()
        }
    }

    private fun anyCommand(): CopyAdminNotificationRecipientsCommand =
        any(CopyAdminNotificationRecipientsCommand::class.java)
            ?: CopyAdminNotificationRecipientsCommand(1, data.command().target, data.now)

    private fun anyBudget(): AdminNotificationDbBudget =
        any(AdminNotificationDbBudget::class.java) ?: AdminNotificationDbBudget(10000, 2000)
}
