package kr.co.mate.mate_api.adapter.out.persistence.adminnotification

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.adminnotification.AdminNotificationDispatchUseCase
import kr.co.mate.mate_api.application.port.input.adminnotification.AdminNotificationTargetUseCase
import kr.co.mate.mate_api.application.port.input.adminnotification.AdminNotificationTemplateUseCase
import kr.co.mate.mate_api.application.port.input.adminnotification.CreateAdminNotificationTemplateCommand
import kr.co.mate.mate_api.application.port.input.adminnotification.DisableAdminNotificationTemplateCommand
import kr.co.mate.mate_api.application.port.input.adminnotification.PreviewAdminNotificationQuery
import kr.co.mate.mate_api.application.port.input.adminnotification.ProcessAdminNotificationsUseCase
import kr.co.mate.mate_api.application.port.input.adminnotification.UpdateAdminNotificationTemplateCommand
import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationDbBudget
import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationRecipientSnapshotPort
import kr.co.mate.mate_api.application.port.out.adminnotification.CopyAdminNotificationRecipientsCommand
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationActor
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationContent
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationDispatchStatus
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationTarget
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationTargetType
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationTemplate
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationTemplateReference
import kr.co.mate.mate_api.global.exception.AdminNotificationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doAnswer
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import java.util.UUID

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class, AdminNotificationTestClockConfiguration::class)
class AdminNotificationConfirmationIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired private lateinit var dispatches: AdminNotificationDispatchUseCase

    @Autowired private lateinit var targets: AdminNotificationTargetUseCase

    @Autowired private lateinit var templates: AdminNotificationTemplateUseCase

    @Autowired private lateinit var worker: ProcessAdminNotificationsUseCase

    @Autowired private lateinit var clock: AdminNotificationTestClock

    @MockitoSpyBean private lateinit var snapshots: AdminNotificationRecipientSnapshotPort
    private lateinit var data: AdminNotificationTestFixture

    @BeforeEach
    fun reset() {
        data = AdminNotificationTestFixture(jdbc)
        data.reset()
        clock.current.set(data.now.toInstant())
    }

    @Test
    fun confirm_threeTargets_persistsExactLiteralRecipientSets() {
        data.accounts(3)
        data.account(4, "SUSPENDED")
        data.company(1)
        data.company(2)
        data.membership(1, 1)
        data.membership(2, 2)
        data.membership(4, 1)
        val cases =
            listOf(
                AdminNotificationTarget(AdminNotificationTargetType.ALL_ACTIVE_ACCOUNTS) to listOf(1L, 2L, 3L),
                AdminNotificationTarget(AdminNotificationTargetType.COMPANY_ACTIVE_MEMBERS, companyId = 1) to listOf(1L),
                AdminNotificationTarget(AdminNotificationTargetType.ACCOUNT, accountId = 2) to listOf(2L),
            )
        for ((target, expected) in cases) {
            val accepted = dispatches.confirm(data.command(target))
            val result = accepted.dispatch.summary
            assertThat(accepted.newAcceptance).isTrue()
            assertThat(data.recipients(result.dispatchId)).containsExactlyElementsOf(expected)
            assertThat(result.status).isEqualTo(AdminNotificationDispatchStatus.ACCEPTED)
            assertThat(result.recipientCount).isEqualTo(expected.size.toLong())
            assertThat(result.outstandingCount).isEqualTo(expected.size.toLong())
            assertThat(result.deliveredCount).isZero()
            assertThat(result.failedCount).isZero()
            assertThat(result.actor).isEqualTo(data.actor)
            assertThat(result.completedAt).isNull()
        }
        assertThat(data.count("account_notifications")).isZero()
    }

    @Test
    fun confirm_afterPreview_recomputesOnlyAtAcceptance() {
        data.accounts(2)
        data.company(1)
        data.membership(1, 1)
        val command = data.command(AdminNotificationTarget(AdminNotificationTargetType.COMPANY_ACTIVE_MEMBERS, companyId = 1))
        assertThat(targets.preview(PreviewAdminNotificationQuery(command.target, command.content, null)).estimatedCount).isEqualTo(1)
        data.membership(2, 1)
        val accepted = dispatches.confirm(command)
        assertThat(data.recipients(accepted.dispatch.summary.dispatchId)).containsExactly(1, 2)
        jdbc.update("UPDATE company_memberships SET status='LEFT',ended_at=?,ended_by_account_id=account_id WHERE account_id=1", data.now)
        data.account(3)
        data.membership(3, 1)
        jdbc.update("UPDATE accounts SET status='SUSPENDED' WHERE id=2")
        val run = worker.processDue()
        assertThat(run.deliveredRecipients).isEqualTo(2)
        assertThat(
            jdbc.queryForList("SELECT account_id FROM account_notifications ORDER BY account_id", Long::class.java),
        ).containsExactly(1, 2)
        assertThat(data.recipients(accepted.dispatch.summary.dispatchId)).containsExactly(1, 2)
    }

    @Test
    fun confirm_ineligibleAndEmpty_rollsBackReservedKey() {
        data.company(1)
        data.account(1, "SUSPENDED")
        val invalidTargets =
            listOf(
                AdminNotificationTarget(AdminNotificationTargetType.COMPANY_ACTIVE_MEMBERS, companyId = 999),
                AdminNotificationTarget(AdminNotificationTargetType.ACCOUNT, accountId = 999),
                AdminNotificationTarget(AdminNotificationTargetType.ACCOUNT, accountId = 1),
            )
        for (target in invalidTargets) error(AdminNotificationErrorCode.TARGET_NOT_FOUND) { dispatches.confirm(data.command(target)) }
        error(AdminNotificationErrorCode.EMPTY_RECIPIENTS) {
            dispatches.confirm(data.command(AdminNotificationTarget(AdminNotificationTargetType.COMPANY_ACTIVE_MEMBERS, companyId = 1)))
        }
        error(AdminNotificationErrorCode.EMPTY_RECIPIENTS) { dispatches.confirm(data.command()) }
        assertThat(data.count("admin_notification_dispatches")).isZero()
        assertThat(data.count("admin_notification_recipients")).isZero()
    }

    @Test
    fun confirm_failureAfterRealCopy_rollsBackWholeTransaction() {
        data.accounts(2)
        var observedCount = 0L
        doAnswer { invocation ->
            invocation.callRealMethod()
            val command = invocation.getArgument<CopyAdminNotificationRecipientsCommand>(0)
            observedCount =
                jdbc.queryForObject(
                    "SELECT count(*) FROM admin_notification_recipients WHERE dispatch_id=?",
                    Long::class.java,
                    command.dispatchId,
                )!!
            throw IllegalStateException("synthetic-copy-failure")
        }.`when`(snapshots).copy(
            any(CopyAdminNotificationRecipientsCommand::class.java)
                ?: CopyAdminNotificationRecipientsCommand(1, data.command().target, data.now),
            any(AdminNotificationDbBudget::class.java) ?: AdminNotificationDbBudget(10000, 2000),
        )
        assertThatThrownBy { dispatches.confirm(data.command()) }.isInstanceOf(IllegalStateException::class.java)
        assertThat(observedCount).isEqualTo(2)
        assertThat(data.count("admin_notification_dispatches")).isZero()
        assertThat(data.count("admin_notification_recipients")).isZero()
        assertThat(data.count("account_notifications")).isZero()
    }

    @Test
    fun confirm_finishSqlFailsAfterCopiedRows_rollsBackAndReusesKey() {
        data.accounts(2)
        val command = data.command()
        jdbc.execute("CREATE SEQUENCE synthetic_g3_finish_observed")
        try {
            jdbc.execute(
                """
                CREATE FUNCTION synthetic_g3_fail_finish() RETURNS trigger LANGUAGE plpgsql AS ${'$'}${'$'}
                BEGIN
                    IF OLD.recipient_count=0 AND NEW.recipient_count=2 THEN
                        IF (SELECT count(*) FROM admin_notification_recipients WHERE dispatch_id=NEW.id)=2 THEN
                            PERFORM nextval('synthetic_g3_finish_observed');
                        END IF;
                        RAISE EXCEPTION 'synthetic-g3-finish';
                    END IF;
                    RETURN NEW;
                END ${'$'}${'$'}
                """.trimIndent(),
            )
            jdbc.execute(
                "CREATE TRIGGER synthetic_g3_finish_failure BEFORE UPDATE ON admin_notification_dispatches FOR EACH ROW EXECUTE FUNCTION synthetic_g3_fail_finish()",
            )
            assertThatThrownBy { dispatches.confirm(command) }.isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(kr.co.mate.mate_api.global.exception.GlobalErrorCode.INTERNAL_SERVER_ERROR)
                assertThat(it.cause).isNull()
            }
            assertThat(jdbc.queryForObject("SELECT is_called FROM synthetic_g3_finish_observed", Boolean::class.java)).isTrue()
            assertThat(data.count("admin_notification_dispatches")).isZero()
            assertThat(data.count("admin_notification_recipients")).isZero()
            assertThat(data.count("account_notifications")).isZero()
        } finally {
            jdbc.execute("DROP TRIGGER IF EXISTS synthetic_g3_finish_failure ON admin_notification_dispatches")
            jdbc.execute("DROP FUNCTION IF EXISTS synthetic_g3_fail_finish()")
            jdbc.execute("DROP SEQUENCE IF EXISTS synthetic_g3_finish_observed")
        }
        val accepted = dispatches.confirm(command)
        assertThat(accepted.newAcceptance).isTrue()
        assertThat(data.recipients(accepted.dispatch.summary.dispatchId)).containsExactly(1, 2)
    }

    @Test
    fun confirm_accountSoftDeletedAfterAcceptance_workerStillDeliversFrozenSnapshot() {
        data.account(1)
        val id =
            dispatches
                .confirm(data.command())
                .dispatch.summary.dispatchId
        jdbc.update("UPDATE accounts SET deleted_at=? WHERE id=1", data.now)
        data.account(2)
        assertThat(worker.processDue().deliveredRecipients).isEqualTo(1)
        assertThat(data.recipients(id)).containsExactly(1)
        assertThat(jdbc.queryForList("SELECT account_id FROM account_notifications", Long::class.java)).containsExactly(1)
        assertThat(jdbc.queryForObject("SELECT body_snapshot FROM account_notifications", String::class.java)).isEqualTo("검증 본문")
    }

    @Test
    fun confirm_existingKey_precedesChangedTemplateAndAccount() {
        data.account(1)
        val source =
            templates.create(
                CreateAdminNotificationTemplateCommand(AdminNotificationTemplate("출처", AdminNotificationContent("원본", "원본내용")), data.actor),
            )
        val command =
            data
                .command(
                    AdminNotificationTarget(AdminNotificationTargetType.ACCOUNT, accountId = 1),
                ).copy(templateReference = AdminNotificationTemplateReference(source.templateId, 1))
        val accepted = dispatches.confirm(command)
        templates.update(
            UpdateAdminNotificationTemplateCommand(
                source.templateId,
                1,
                AdminNotificationTemplate("새출처", AdminNotificationContent("새제목", "새본문")),
                data.actor,
            ),
        )
        templates.disable(DisableAdminNotificationTemplateCommand(source.templateId, 2, data.actor))
        jdbc.update("UPDATE accounts SET status='SUSPENDED',deleted_at=? WHERE id=1", data.now)
        val repeated = dispatches.confirm(command.copy(actor = AdminNotificationActor("another", null)))
        assertThat(repeated.newAcceptance).isFalse()
        assertThat(repeated.dispatch).isEqualTo(accepted.dispatch)
        assertThat(repeated.dispatch.summary.sourceTemplateName).isEqualTo("출처")
        assertThat(repeated.dispatch.body).isEqualTo("검증 본문")
        assertThat(data.count("admin_notification_dispatches")).isEqualTo(1)
        assertThat(worker.processDue().deliveredRecipients).isEqualTo(1)
        assertThat(jdbc.queryForObject("SELECT body_snapshot FROM account_notifications", String::class.java)).isEqualTo("검증 본문")
    }

    @Test
    fun confirm_changedPayloadConflictsAndNewKeyCreatesSeparateEvent() {
        data.accounts(2)
        val command = data.command(AdminNotificationTarget(AdminNotificationTargetType.ACCOUNT, accountId = 1))
        dispatches.confirm(command)
        val changes =
            listOf(
                command.copy(content = AdminNotificationContent("다름", "검증 본문", "/notices")),
                command.copy(content = AdminNotificationContent("검증 제목", "다름", "/notices")),
                command.copy(content = AdminNotificationContent("검증 제목", "검증 본문", "/other")),
                command.copy(target = AdminNotificationTarget(AdminNotificationTargetType.ACCOUNT, accountId = 2)),
                command.copy(templateReference = AdminNotificationTemplateReference(999, 1)),
            )
        for (changed in changes) error(AdminNotificationErrorCode.REQUEST_KEY_CONFLICT) { dispatches.confirm(changed) }
        dispatches.confirm(command.copy(requestKey = UUID.randomUUID()))
        assertThat(data.count("admin_notification_dispatches")).isEqualTo(2)
        assertThat(worker.processDue().deliveredRecipients).isEqualTo(2)
        assertThat(data.count("account_notifications")).isEqualTo(2)
    }

    private fun error(
        code: AdminNotificationErrorCode,
        action: () -> Unit,
    ) {
        assertThatThrownBy(action).isInstanceOfSatisfying(MateException::class.java) { assertThat(it.errorCode).isEqualTo(code) }
    }
}
