package kr.co.mate.mate_api.adapter.out.persistence.adminnotification

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.adminnotification.AdminNotificationPageQuery
import kr.co.mate.mate_api.application.port.input.adminnotification.AdminNotificationSearchQuery
import kr.co.mate.mate_api.application.port.input.adminnotification.AdminNotificationTargetUseCase
import kr.co.mate.mate_api.application.port.input.adminnotification.AdminNotificationTemplateUseCase
import kr.co.mate.mate_api.application.port.input.adminnotification.CreateAdminNotificationTemplateCommand
import kr.co.mate.mate_api.application.port.input.adminnotification.DisableAdminNotificationTemplateCommand
import kr.co.mate.mate_api.application.port.input.adminnotification.PreviewAdminNotificationQuery
import kr.co.mate.mate_api.application.port.input.adminnotification.UpdateAdminNotificationTemplateCommand
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationContent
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
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class, AdminNotificationTestClockConfiguration::class)
class AdminNotificationTemplateTargetIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired private lateinit var templates: AdminNotificationTemplateUseCase

    @Autowired private lateinit var targets: AdminNotificationTargetUseCase

    @Autowired private lateinit var clock: AdminNotificationTestClock
    private lateinit var data: AdminNotificationTestFixture

    @BeforeEach
    fun reset() {
        data = AdminNotificationTestFixture(jdbc)
        data.reset()
        clock.current.set(data.now.toInstant())
    }

    @Test
    fun template_crud_preservesNoOpAndDisabledHistory() {
        val value = AdminNotificationTemplate("원본", AdminNotificationContent("제목", "본문"))
        val created = templates.create(CreateAdminNotificationTemplateCommand(value, data.actor))
        assertThat(created.revision).isEqualTo(1)
        assertThat(created.createdPrincipal).isEqualTo("internal-api")
        assertThat(created.createdOperatorId).isNull()
        assertThat(created.createdAt).isEqualTo(data.now)
        clock.current.set(data.now.plusSeconds(1).toInstant())
        assertThat(templates.update(UpdateAdminNotificationTemplateCommand(created.templateId, 1, value, data.actor))).isEqualTo(created)
        val changed =
            templates.update(
                UpdateAdminNotificationTemplateCommand(created.templateId, 1, AdminNotificationTemplate("다른이름", value.content), data.actor),
            )
        assertThat(changed.revision).isEqualTo(2)
        assertThat(changed.updatedAt).isEqualTo(data.now.plusSeconds(1))
        error(AdminNotificationErrorCode.REVISION_CONFLICT) {
            templates.update(UpdateAdminNotificationTemplateCommand(created.templateId, 1, value, data.actor))
        }
        templates.disable(DisableAdminNotificationTemplateCommand(created.templateId, 2, data.actor))
        val disabled = templates.find(created.templateId)
        assertThat(disabled.disabledAt).isEqualTo(data.now.plusSeconds(1))
        assertThat(disabled.revision).isEqualTo(3)
        error(AdminNotificationErrorCode.REVISION_CONFLICT) {
            templates.disable(DisableAdminNotificationTemplateCommand(created.templateId, 2, data.actor))
        }
        templates.disable(DisableAdminNotificationTemplateCommand(created.templateId, 3, data.actor))
        assertThat(templates.find(created.templateId)).isEqualTo(disabled)
        error(AdminNotificationErrorCode.TEMPLATE_DISABLED) {
            templates.update(UpdateAdminNotificationTemplateCommand(created.templateId, 3, value, data.actor))
        }
        assertThat(templates.list(AdminNotificationPageQuery(), true).content).isEmpty()
        assertThat(templates.list(AdminNotificationPageQuery(), false).content).containsExactly(disabled)
    }

    @Test
    fun preview_overrideAndZeroRecipients_doesNotWriteAnyFeatureRows() {
        val source =
            templates.create(
                CreateAdminNotificationTemplateCommand(
                    AdminNotificationTemplate("원본", AdminNotificationContent("원본제목", "원본문")),
                    data.actor,
                ),
            )
        val before = data.rows("admin_notification_templates")
        val query =
            PreviewAdminNotificationQuery(
                AdminNotificationTarget(AdminNotificationTargetType.ALL_ACTIVE_ACCOUNTS),
                AdminNotificationContent(" 수정제목 ", " 수정\r\n본문 "),
                AdminNotificationTemplateReference(source.templateId, 1),
            )
        repeat(2) {
            val result = targets.preview(query)
            assertThat(result.title).isEqualTo("수정제목")
            assertThat(result.body).isEqualTo("수정\n본문")
            assertThat(result.estimatedCount).isZero()
            assertThat(result.sourceTemplateName).isEqualTo("원본")
            assertThat(result.sourceTemplateRevision).isEqualTo(1)
            assertThat(result.checkedAt).isEqualTo(data.now)
        }
        assertThat(data.rows("admin_notification_templates")).isEqualTo(before)
        for (table in listOf(
            "admin_notification_dispatches",
            "admin_notification_recipients",
            "admin_notification_retry_requests",
            "account_notifications",
        )) {
            assertThat(data.count(table)).isZero()
        }
    }

    @Test
    fun targets_reachableMembershipStates_isolateCompaniesAndActiveAccounts() {
        data.accounts(6)
        data.account(7, "SUSPENDED")
        data.account(8, deleted = true)
        data.company(1)
        data.company(2, number = "1000000001", unverified = true)
        data.company(3, deleted = true)
        data.membership(1, 1)
        data.membership(2, 2)
        data.membership(3, 1, "LEFT")
        data.membership(4, 1, "REMOVED")
        data.membership(7, 1)
        data.membership(8, 1)
        // 5/6은 ACTIVE 소속이 없는 실제 가능한 계정이다. INVITED라는 가짜 소속 상태를 만들지 않는다.
        assertThat(
            targets
                .preview(
                    preview(AdminNotificationTarget(AdminNotificationTargetType.COMPANY_ACTIVE_MEMBERS, companyId = 1)),
                ).estimatedCount,
        ).isEqualTo(1)
        assertThat(
            targets
                .preview(
                    preview(AdminNotificationTarget(AdminNotificationTargetType.COMPANY_ACTIVE_MEMBERS, companyId = 2)),
                ).estimatedCount,
        ).isEqualTo(1)
        assertThat(
            targets.preview(preview(AdminNotificationTarget(AdminNotificationTargetType.ALL_ACTIVE_ACCOUNTS))).estimatedCount,
        ).isEqualTo(6)
        assertThat(targets.searchCompanies(search("1000000001")).content.map { it.companyId }).containsExactly(1, 2)
        assertThat(targets.searchAccounts(search("검증사용자")).content.map { it.accountId }).containsExactly(1, 2, 3, 4, 5, 6)
        for (id in listOf(7L, 8L, 999L)) {
            error(AdminNotificationErrorCode.TARGET_NOT_FOUND) {
                targets.preview(preview(AdminNotificationTarget(AdminNotificationTargetType.ACCOUNT, accountId = id)))
            }
        }
        for (id in listOf(3L, 999L)) {
            error(AdminNotificationErrorCode.TARGET_NOT_FOUND) {
                targets.preview(preview(AdminNotificationTarget(AdminNotificationTargetType.COMPANY_ACTIVE_MEMBERS, companyId = id)))
            }
        }
    }

    @Test
    fun search_literalPatternsAndEmail_doNotExpandMatches() {
        data.account(1, name = "literal%_! quote'")
        data.account(2, name = "literalXX")
        data.account(3, name = null)
        assertThat(targets.searchAccounts(search("%_")).content.map { it.accountId }).containsExactly(1)
        assertThat(targets.searchAccounts(search("! quote'")).content.map { it.accountId }).containsExactly(1)
        assertThat(targets.searchAccounts(search("' OR 1=1 --")).content).isEmpty()
        assertThat(
            targets
                .searchAccounts(search("USER3@EXAMPLE.TEST"))
                .content
                .single()
                .name,
        ).isNull()
        assertThat(targets.searchAccounts(search("user3@example")).content).isEmpty()
        assertThat(
            targets.preview(preview(AdminNotificationTarget(AdminNotificationTargetType.ACCOUNT, accountId = 3))).targetSummary,
        ).isEqualTo("user3@example.test")
    }

    @Test
    fun search_fiftyOneMatches_hasBoundedStablePages() {
        data.accounts(51)
        val first = targets.searchAccounts(AdminNotificationSearchQuery("검증사용자", AdminNotificationPageQuery(0, 50)))
        val second = targets.searchAccounts(AdminNotificationSearchQuery("검증사용자", AdminNotificationPageQuery(1, 50)))
        assertThat(first.totalElements).isEqualTo(51)
        assertThat(first.content.map { it.accountId }).containsExactlyElementsOf((1L..50L).toList())
        assertThat(second.content.map { it.accountId }).containsExactly(51)
        assertThat(second.totalElements).isEqualTo(51)
    }

    @Test
    fun preview_missingStaleAndDisabledSource_returnsExactErrors() {
        val query = preview(AdminNotificationTarget(AdminNotificationTargetType.ALL_ACTIVE_ACCOUNTS))
        error(AdminNotificationErrorCode.TEMPLATE_NOT_FOUND) {
            targets.preview(query.copy(templateReference = AdminNotificationTemplateReference(999, 1)))
        }
        val source = templates.create(CreateAdminNotificationTemplateCommand(AdminNotificationTemplate("원본", query.content), data.actor))
        error(AdminNotificationErrorCode.REVISION_CONFLICT) {
            targets.preview(query.copy(templateReference = AdminNotificationTemplateReference(source.templateId, 2)))
        }
        templates.disable(DisableAdminNotificationTemplateCommand(source.templateId, 1, data.actor))
        error(AdminNotificationErrorCode.TEMPLATE_DISABLED) {
            targets.preview(query.copy(templateReference = AdminNotificationTemplateReference(source.templateId, 2)))
        }
    }

    private fun preview(target: AdminNotificationTarget) = PreviewAdminNotificationQuery(target, AdminNotificationContent("제목", "본문"), null)

    @Test
    fun companySearch_literalNameAndExactBusinessNumber_preservesIdChoices() {
        data.company(1, name = "literal%_! quote'", number = "1234567890")
        data.company(2, name = "literalXX", number = "1234567890", unverified = true)
        assertThat(targets.searchCompanies(search("%_")).content.map { it.companyId }).containsExactly(1)
        assertThat(targets.searchCompanies(search("! quote'")).content.map { it.companyId }).containsExactly(1)
        assertThat(targets.searchCompanies(search("' OR 1=1 --")).content).isEmpty()
        assertThat(targets.searchCompanies(search("1234567890")).content.map { it.companyId }).containsExactly(1, 2)
        assertThat(targets.searchCompanies(search("123456789")).content).isEmpty()
        assertThat(targets.searchCompanies(search("234567890")).content).isEmpty()
    }

    @Test
    fun companySearch_fiftyOneNames_hasStableBoundedPages() {
        (1L..51L).forEach { data.company(it, name = "동일회사$it") }
        val first = targets.searchCompanies(AdminNotificationSearchQuery("동일회사", AdminNotificationPageQuery(0, 50)))
        val second = targets.searchCompanies(AdminNotificationSearchQuery("동일회사", AdminNotificationPageQuery(1, 50)))
        assertThat(first.totalElements).isEqualTo(51)
        assertThat(first.content.map { it.companyId }).containsExactlyElementsOf((1L..50L).toList())
        assertThat(second.content.map { it.companyId }).containsExactly(51)
        assertThat(second.totalElements).isEqualTo(51)
    }

    @Test
    fun templates_sameCreationTime_ordersByDescendingIdAcrossPages() {
        val ids =
            (1..3).map {
                templates
                    .create(
                        CreateAdminNotificationTemplateCommand(
                            AdminNotificationTemplate("원본$it", AdminNotificationContent("제목", "본문")),
                            data.actor,
                        ),
                    ).templateId
            }
        val first = templates.list(AdminNotificationPageQuery(0, 2), false)
        val second = templates.list(AdminNotificationPageQuery(1, 2), false)
        assertThat(first.content.map { it.templateId }).containsExactly(ids[2], ids[1])
        assertThat(second.content.map { it.templateId }).containsExactly(ids[0])
        assertThat(first.totalElements).isEqualTo(3)
    }

    private fun search(value: String) = AdminNotificationSearchQuery(value, AdminNotificationPageQuery())

    private fun error(
        code: AdminNotificationErrorCode,
        action: () -> Unit,
    ) {
        assertThatThrownBy(action).isInstanceOfSatisfying(MateException::class.java) { assertThat(it.errorCode).isEqualTo(code) }
    }
}
