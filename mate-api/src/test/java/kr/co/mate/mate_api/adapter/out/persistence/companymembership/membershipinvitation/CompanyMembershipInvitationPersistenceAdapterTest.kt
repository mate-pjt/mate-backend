package kr.co.mate.mate_api.adapter.out.persistence.companymembership.membershipinvitation

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipPort
import kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipInsertCommand
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationAcceptCommand
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationCancelCommand
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationDeclineCommand
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationHandoffInsertCommand
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationInsertCommand
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationPageReadQuery
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationPort
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationResendCommand
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationUpdateCommand
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.PendingCompanyMembershipInvitationConflictException
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipInvitationMailStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipInvitationStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
import org.assertj.core.api.Assertions.assertThat
import org.jooq.ExecuteContext
import org.jooq.impl.DSL
import org.jooq.impl.DefaultExecuteListener
import org.jooq.impl.DefaultExecuteListenerProvider
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import java.time.OffsetDateTime
import java.util.concurrent.atomic.AtomicInteger

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class CompanyMembershipInvitationPersistenceAdapterTest {
    @Autowired
    private lateinit var port: CompanyMembershipInvitationPort

    @Autowired
    private lateinit var memberships: CompanyMembershipPort

    @Autowired
    private lateinit var dsl: org.jooq.DSLContext

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    private var companyId: Long = 0L
    private var inviterId: Long = 0L
    private var positionId: Long = 0L

    @BeforeEach
    fun setUp() {
        jdbc.execute(
            "TRUNCATE TABLE company_membership_invitation_handoffs, company_membership_invitation_mail_deliveries, " +
                "company_membership_invitation_permissions, company_membership_invitations, company_membership_requests, " +
                "company_memberships, account_social_identities, accounts, company_positions, companies RESTART IDENTITY CASCADE",
        )
        inviterId = insertAccount("inviter@example.com", "관리자")
        companyId = insertCompany("3000000150")
        positionId = insertPosition(companyId, "사원")
    }

    @Test
    fun `resend rotates token and version while cancel makes old token terminal`() {
        val inserted = port.insert(command("invitee@example.com", NOW.minusDays(8), NOW.minusMinutes(1)))

        assertThat(port.resend(CompanyMembershipInvitationResendCommand(inserted.id, 1L, "b".repeat(64), NOW.plusDays(7), NOW))).isTrue()
        port.insertDelivery(inserted.id, 2L, NOW)
        val renewed = requireNotNull(port.findById(inserted.id))
        assertThat(renewed.status).isEqualTo(CompanyMembershipInvitationStatus.PENDING)
        assertThat(renewed.version).isEqualTo(2L)
        assertThat(renewed.deliveryVersion).isEqualTo(2L)
        assertThat(renewed.expiresAt).isEqualTo(NOW.plusDays(7))

        assertThat(port.cancel(CompanyMembershipInvitationCancelCommand(inserted.id, 2L, inviterId, NOW.plusMinutes(1)))).isTrue()
        assertThat(port.findByTokenDigest("b".repeat(64))).isNull()
        assertThat(requireNotNull(port.findById(inserted.id)).status).isEqualTo(CompanyMembershipInvitationStatus.CANCELED)
    }

    @Test
    fun `company page contains only stored pending and uses four selects regardless of row count`() {
        val first = port.insert(command("first@example.com"))
        val second = port.insert(command("second@example.com"))
        assertThat(port.cancel(CompanyMembershipInvitationCancelCommand(first.id, 1L, inviterId, NOW.plusMinutes(1)))).isTrue()

        val selectCount = AtomicInteger()
        val configuration =
            dsl.configuration().derive(
                DefaultExecuteListenerProvider(
                    object : DefaultExecuteListener() {
                        override fun executeStart(ctx: ExecuteContext) {
                            if (ctx
                                    .query()
                                    ?.sql
                                    ?.trimStart()
                                    ?.startsWith("select", ignoreCase = true) == true
                            ) {
                                selectCount.incrementAndGet()
                            }
                        }
                    },
                ),
            )
        val countingAdapter = CompanyMembershipInvitationPersistenceAdapter(DSL.using(configuration))

        val page = countingAdapter.findCompanyPage(CompanyMembershipInvitationPageReadQuery(companyId, 0, 100))

        assertThat(page.content.map { it.id }).containsExactly(second.id)
        assertThat(page.totalElements).isEqualTo(1L)
        assertThat(page.content.single().permissions).isNotEmpty()
        assertThat(selectCount).hasValue(4)
        assertThat(port.findCompanyPage(CompanyMembershipInvitationPageReadQuery(companyId, Int.MAX_VALUE, 100)).content).isEmpty()
    }

    @Test
    fun `handoff stores only digest and can be consumed once`() {
        val invitation = port.insert(command("handoff@example.com"))
        val digest = "c".repeat(64)
        val handoff =
            port.insertHandoff(
                CompanyMembershipInvitationHandoffInsertCommand(
                    digest,
                    invitation.id,
                    invitation.deliveryVersion,
                    NOW.plusMinutes(15),
                    NOW,
                ),
            )

        assertThat(
            jdbc.queryForObject(
                "SELECT handoff_digest FROM company_membership_invitation_handoffs WHERE id = ?",
                String::class.java,
                handoff.id,
            ),
        ).isEqualTo(digest)
        assertThat(port.consumeHandoff(handoff.id, NOW.plusMinutes(1))).isTrue()
        assertThat(port.consumeHandoff(handoff.id, NOW.plusMinutes(2))).isFalse()
    }

    @Test
    fun `pending invitation can be edited optimistically and expired only after its deadline`() {
        val inserted = port.insert(command("edit@example.com"))
        val digest = digestFor("edit@example.com")

        assertThat(port.findPendingByTokenDigestForUpdate(digest)?.id).isEqualTo(inserted.id)
        assertThat(
            port.update(
                CompanyMembershipInvitationUpdateCommand(
                    inserted.id,
                    1L,
                    "수정된 초대자",
                    false,
                    positionId,
                    null,
                    "수정된 메시지",
                    NOW.plusMinutes(1),
                ),
            ),
        ).isTrue()
        assertThat(
            port.update(
                CompanyMembershipInvitationUpdateCommand(
                    inserted.id,
                    1L,
                    "stale",
                    false,
                    positionId,
                    null,
                    null,
                    NOW.plusMinutes(2),
                ),
            ),
        ).isFalse()
        val updated = requireNotNull(port.findById(inserted.id))
        assertThat(updated.inviteeDisplayName).isEqualTo("수정된 초대자")
        assertThat(updated.message).isEqualTo("수정된 메시지")
        assertThat(updated.version).isEqualTo(2L)

        val due = port.insert(command("due@example.com", NOW.minusDays(8), NOW.minusMinutes(1)))
        assertThat(port.expireIfDue(due.id, 1L, NOW)).isTrue()
        assertThat(port.expireIfDue(due.id, 1L, NOW.plusMinutes(1))).isFalse()
        assertThat(requireNotNull(port.findById(due.id)).status).isEqualTo(CompanyMembershipInvitationStatus.EXPIRED)
    }

    @Test
    fun `recipient decisions persist decline and accepted membership audit`() {
        val accountId = insertAccount("recipient@example.com", "초대 대상")
        val declined = port.insert(command("decline@example.com", invitedAccountId = accountId))

        assertThat(
            port.decline(
                CompanyMembershipInvitationDeclineCommand(
                    declined.id,
                    1L,
                    accountId,
                    NOW.plusMinutes(1),
                ),
            ),
        ).isTrue()
        assertThat(requireNotNull(port.findById(declined.id)).status).isEqualTo(CompanyMembershipInvitationStatus.DECLINED)

        val accepted = port.insert(command("accept@example.com", invitedAccountId = accountId))
        val viewer = CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.VIEWER)
        val membership =
            memberships.insert(
                CompanyMembershipInsertCommand(accountId, companyId, positionId, viewer, NOW.plusMinutes(2), NOW.plusMinutes(2)),
            )

        assertThat(
            port.accept(
                CompanyMembershipInvitationAcceptCommand(
                    accepted.id,
                    1L,
                    accountId,
                    membership.id,
                    positionId,
                    NOW.plusMinutes(2),
                ),
            ),
        ).isTrue()
        val acceptedRecord = requireNotNull(port.findById(accepted.id))
        assertThat(acceptedRecord.status).isEqualTo(CompanyMembershipInvitationStatus.ACCEPTED)
        assertThat(acceptedRecord.appliedMembershipId).isEqualTo(membership.id)
        assertThat(acceptedRecord.appliedPositionId).isEqualTo(positionId)
        assertThat(acceptedRecord.deliveryStatus).isEqualTo(CompanyMembershipInvitationMailStatus.SUPERSEDED)
    }

    @Test
    @DisplayName("소속이 정해진 계정의 다른 초대를 취소할 때 이메일이 같아도 다른 계정에 지정된 초대는 남긴다")
    fun cancelOtherPending_keepsInvitationForAnotherAccount() {
        val accountId = insertAccount("member@example.com", "소속이 정해진 계정")
        val sameEmailAccountId = insertAccount("other@example.com", "이메일이 같은 다른 계정")
        val email = "same@example.com"
        val forAccount = port.insert(command("changed@example.com", invitedAccountId = accountId))
        val withoutAccount = port.insert(command(email))
        companyId = insertCompany("3000000151")
        positionId = insertPosition(companyId, "사원")
        val forAnotherAccount = port.insert(command(email, invitedAccountId = sameEmailAccountId, tokenDigest = "f".repeat(64)))

        port.cancelOtherPending(accountId, email, null, NOW.plusMinutes(1))

        assertThat(listOf(forAccount, withoutAccount, forAnotherAccount).map { port.findById(it.id)?.status }).containsExactly(
            CompanyMembershipInvitationStatus.CANCELED,
            CompanyMembershipInvitationStatus.CANCELED,
            CompanyMembershipInvitationStatus.PENDING,
        )
    }

    @Test
    fun `duplicate pending company email is reported as the domain conflict`() {
        port.insert(command("duplicate@example.com"))

        assertThrows<PendingCompanyMembershipInvitationConflictException> {
            port.insert(command("duplicate@example.com", tokenDigest = "e".repeat(64)))
        }
    }

    @Test
    fun `delivery can be claimed once completed and older pending delivery is superseded`() {
        val invitation = port.insert(command("delivery@example.com"))

        assertThat(port.claimDelivery(invitation.id, 1L, NOW.plusMinutes(1))).isTrue()
        assertThat(port.claimDelivery(invitation.id, 1L, NOW.plusMinutes(2))).isFalse()
        assertThat(
            port.completeDelivery(
                invitation.id,
                1L,
                CompanyMembershipInvitationMailStatus.SENT,
                NOW.plusMinutes(2),
            ),
        ).isTrue()
        assertThat(
            port.completeDelivery(
                invitation.id,
                1L,
                CompanyMembershipInvitationMailStatus.FAILED,
                NOW.plusMinutes(3),
            ),
        ).isFalse()

        val failedDelivery = port.insert(command("failed-delivery@example.com"))
        val resent =
            port.resend(
                CompanyMembershipInvitationResendCommand(
                    failedDelivery.id,
                    1L,
                    "d".repeat(64),
                    NOW.plusDays(7),
                    NOW,
                ),
            )
        assertThat(resent).isTrue()
        port.insertDelivery(failedDelivery.id, 2L, NOW)
        assertThat(port.supersedePendingDeliveries(failedDelivery.id, 2L)).isEqualTo(1)
        assertThat(port.claimDelivery(failedDelivery.id, 2L, NOW.plusMinutes(4))).isTrue()
        assertThat(
            port.completeDelivery(
                failedDelivery.id,
                2L,
                CompanyMembershipInvitationMailStatus.FAILED,
                NOW.plusMinutes(5),
            ),
        ).isTrue()
    }

    @Test
    fun `초대가 끝나면 보내기 전인 메일 기록만 함께 닫는다`() {
        val recipientId = insertAccount("closing@example.com", "초대 대상")
        val canceled = port.insert(command("cancel@example.com"))
        val sending = port.insert(command("sending@example.com"))
        val expired = port.insert(command("expired@example.com", NOW.minusDays(8), NOW.minusMinutes(1)))
        val declined = port.insert(command("declined@example.com"))
        val otherCanceled = port.insert(command("other@example.com"))
        val waiting = port.insert(command("waiting@example.com"))
        assertThat(port.claimDelivery(sending.id, 1L, NOW)).isTrue()

        port.cancel(CompanyMembershipInvitationCancelCommand(canceled.id, 1L, inviterId, NOW))
        port.cancel(CompanyMembershipInvitationCancelCommand(sending.id, 1L, inviterId, NOW))
        port.expireIfDue(expired.id, 1L, NOW)
        port.decline(CompanyMembershipInvitationDeclineCommand(declined.id, 1L, recipientId, NOW))
        port.cancelOtherPending(recipientId, "other@example.com", null, NOW)
        // 버전이 달라 취소하지 못한 초대의 메일은 계속 보낼 수 있어야 한다.
        assertThat(port.cancel(CompanyMembershipInvitationCancelCommand(waiting.id, 9L, inviterId, NOW))).isFalse()

        listOf(canceled, expired, declined, otherCanceled).forEach {
            assertThat(deliveryStatus(it.id)).isEqualTo(CompanyMembershipInvitationMailStatus.SUPERSEDED)
        }
        assertThat(deliveryStatus(sending.id)).isEqualTo(CompanyMembershipInvitationMailStatus.SENDING)
        assertThat(deliveryStatus(waiting.id)).isEqualTo(CompanyMembershipInvitationMailStatus.PENDING)

        assertThat(port.cancelPendingByCompany(companyId, inviterId, NOW)).isEqualTo(1)
        assertThat(deliveryStatus(waiting.id)).isEqualTo(CompanyMembershipInvitationMailStatus.SUPERSEDED)
    }

    private fun deliveryStatus(invitationId: Long) = requireNotNull(port.findById(invitationId)).deliveryStatus

    private fun command(
        email: String,
        createdAt: OffsetDateTime = NOW,
        expiresAt: OffsetDateTime = NOW.plusDays(7),
        invitedAccountId: Long? = null,
        tokenDigest: String = digestFor(email),
    ) = CompanyMembershipInvitationInsertCommand(
        companyId,
        email,
        invitedAccountId,
        "초대자",
        inviterId,
        false,
        positionId,
        null,
        "함께해 주세요.",
        CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.VIEWER).toSet(),
        tokenDigest,
        expiresAt,
        createdAt,
    )

    private fun digestFor(email: String): String =
        email
            .hashCode()
            .toUInt()
            .toString(16)
            .padStart(64, '0')

    private fun insertAccount(
        email: String,
        name: String,
    ): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO accounts (email, name, status) VALUES (?, ?, 'ACTIVE') RETURNING id",
                Long::class.java,
                email,
                name,
            ),
        )

    private fun insertCompany(businessNumber: String): Long =
        requireNotNull(
            jdbc.queryForObject(
                """
                INSERT INTO companies (type, company_name, business_number, representative_name, verification_status)
                VALUES ('CONSTRUCTION', '초대 회사', ?, '대표자', 'LEGACY') RETURNING id
                """.trimIndent(),
                Long::class.java,
                businessNumber,
            ),
        )

    private fun insertPosition(
        companyId: Long,
        name: String,
    ): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO company_positions (company_id, type, name) VALUES (?, 'CUSTOM', ?) RETURNING id",
                Long::class.java,
                companyId,
                name,
            ),
        )

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-26T00:00:00Z")
    }
}
