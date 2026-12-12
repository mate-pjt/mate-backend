package kr.co.mate.mate_api.application.service.companyregistrationdispute

import kr.co.mate.mate_api.application.port.input.companyregistrationdispute.CompanyRegistrationDisputeEvidenceType
import kr.co.mate.mate_api.application.port.out.companyregistrationdispute.BoundedCompanyRegistrationDisputeContacts
import kr.co.mate.mate_api.application.port.out.companyregistrationdispute.BoundedCompanyRegistrationDisputeDecisions
import kr.co.mate.mate_api.application.port.out.companyregistrationdispute.CompanyRegistrationDisputeBusinessIdentityReadModel
import kr.co.mate.mate_api.application.port.out.companyregistrationdispute.CompanyRegistrationDisputeCleanupReadModel
import kr.co.mate.mate_api.application.port.out.companyregistrationdispute.CompanyRegistrationDisputeCompanyReadModel
import kr.co.mate.mate_api.application.port.out.companyregistrationdispute.CompanyRegistrationDisputeContactReadModel
import kr.co.mate.mate_api.application.port.out.companyregistrationdispute.CompanyRegistrationDisputeDecisionReadModel
import kr.co.mate.mate_api.application.port.out.companyregistrationdispute.CompanyRegistrationDisputeDetailQueryPort
import kr.co.mate.mate_api.application.port.out.companyregistrationdispute.CompanyRegistrationDisputeDetailReadModel
import kr.co.mate.mate_api.application.port.out.companyregistrationdispute.CompanyRegistrationDisputeOverviewReadModel
import kr.co.mate.mate_api.application.port.out.companyregistrationdispute.CompanyRegistrationDisputeVerificationEvidenceReadModel
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseStatus
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseType
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeContactType
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeReviewOpenOrigin
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeReviewOpening
import kr.co.mate.mate_api.domain.companyregistrationdispute.CompanyRegistrationDisputeDecision
import kr.co.mate.mate_api.domain.companyregistrationdispute.CompanyRegistrationDisputeReviewReason
import kr.co.mate.mate_api.global.exception.CompanyMergeErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.Clock
import java.time.OffsetDateTime
import java.time.ZoneOffset

class CompanyRegistrationDisputeDetailServiceTest {
    @Test
    fun `상세 조회는 bounded limit와 조회 시각으로 현재 응답 지연 사유를 계산한다`() {
        var captured: Triple<Long, Int, Int>? = null
        val service =
            CompanyRegistrationDisputeDetailService(
                CompanyRegistrationDisputeDetailQueryPort { caseId, contactLimit, decisionLimit ->
                    captured = Triple(caseId, contactLimit, decisionLimit)
                    detailReadModel()
                },
                CLOCK,
            )

        val detail = service.get(7)

        assertThat(captured).isEqualTo(Triple(7L, 50, 20))
        assertThat(detail.case.currentReviewReason)
            .isEqualTo(CompanyRegistrationDisputeReviewReason.VERIFIED_COMPANY_RESPONSE_OVERDUE)
    }

    @Test
    fun `존재하지 않는 사건은 case not found로 반환한다`() {
        val service =
            CompanyRegistrationDisputeDetailService(
                CompanyRegistrationDisputeDetailQueryPort { _, _, _ -> null },
                CLOCK,
            )

        val error = assertThrows<MateException> { service.get(7) }

        assertThat(error.errorCode).isEqualTo(CompanyMergeErrorCode.CASE_NOT_FOUND)
    }

    @Test
    fun `거절 확정 정리 상태는 저장된 사건 흐름과 이력을 빠짐없이 응답으로 변환한다`() {
        var current = rejectedDetailReadModel()
        val service =
            CompanyRegistrationDisputeDetailService(
                CompanyRegistrationDisputeDetailQueryPort { _, _, _ -> current },
                CLOCK,
            )

        val rejected = service.get(7)

        val rejection = requireNotNull(rejected.case.rejection)
        assertThat(rejection.rejectedByAccountId).isEqualTo(32)
        assertThat(rejection.reason).isEqualTo("서류 불일치")
        assertThat(rejection.rejectedAt).isEqualTo(REJECTED_AT)
        assertThat(rejection.appealDueAt).isEqualTo(APPEAL_DUE_AT)
        val contact = rejected.contacts.items.single()
        assertThat(contact.actorAccountId).isEqualTo(31)
        assertThat(contact.message).isEqualTo("추가 문의")
        assertThat(rejected.contacts.hasMore).isTrue()
        val decision = rejected.decisions.items.single()
        assertThat(decision.decision).isEqualTo(CompanyRegistrationDisputeDecision.REQUIRE_COMPANY_REVIEW)
        assertThat(decision.actorOperatorId).isEqualTo(91)
        assertThat(decision.resultRevision).isEqualTo(3)
        assertThat(rejected.decisions.hasMore).isTrue()

        current = finalizedDetailReadModel()
        val finalized = service.get(7)

        val finalization = requireNotNull(finalized.case.finalization)
        assertThat(finalization.finalizedByAccountId).isEqualTo(33)
        assertThat(finalization.finalizedAt).isEqualTo(FINALIZED_AT)
        assertThat(finalization.finalizedMemberCount).isEqualTo(6)

        current = cleanupDetailReadModel()
        val cleanup = service.get(7)

        assertThat(cleanup.case.cleanupStartedAt).isEqualTo(CLEANUP_STARTED_AT)
        val cleanupStatus = requireNotNull(cleanup.cleanup)
        assertThat(cleanupStatus.state).isEqualTo("RETRY_WAIT")
        assertThat(cleanupStatus.attemptCount).isEqualTo(2)
        assertThat(cleanupStatus.nextAttemptAt).isEqualTo(NEXT_ATTEMPT_AT)
        assertThat(cleanupStatus.lastStartedAt).isEqualTo(LAST_STARTED_AT)
        assertThat(cleanupStatus.completedAt).isNull()
    }

    private fun detailReadModel(): CompanyRegistrationDisputeDetailReadModel =
        CompanyRegistrationDisputeDetailReadModel(
            overview =
                CompanyRegistrationDisputeOverviewReadModel(
                    caseId = 7,
                    type = CompanyMergeCaseType.CROSS_COMPANY,
                    status = CompanyMergeCaseStatus.REVIEW_PENDING,
                    revision = 2,
                    businessNumber = "1234567890",
                    initiatedByAccountId = 30,
                    createdAt = NOW.minusDays(10),
                    updatedAt = NOW.minusDays(1),
                    decisionDueAt = NOW,
                    reviewRequestedByAccountId = 31,
                    reviewRequestedAt = NOW.minusDays(7),
                    reviewOpening = CompanyMergeReviewOpening(NOW.minusDays(7), CompanyMergeReviewOpenOrigin.SOURCE_REQUEST),
                    reviewRequestMessage = "검토 요청",
                    rejectedByAccountId = null,
                    rejectionReason = null,
                    rejectedAt = null,
                    appealDueAt = null,
                    appealSubmittedByAccountId = null,
                    appealSubmittedAt = null,
                    finalizedByAccountId = null,
                    finalizedAt = null,
                    finalizedMemberCount = null,
                    cleanupStartedAt = null,
                    cleanupCompletedAt = null,
                    verifiedCompany = CompanyRegistrationDisputeCompanyReadModel(10, "인증 회사", "LEGACY", null),
                    sourceCompany = CompanyRegistrationDisputeCompanyReadModel(11, "원본 회사", "UNVERIFIED", null),
                    identity = CompanyRegistrationDisputeBusinessIdentityReadModel("VERIFIED", 10, 11, NOW.minusDays(11), null),
                    verifiedDocumentVersionId = null,
                    verifiedCompanyEvidencePurgedAt = null,
                ),
            verificationEvidence =
                CompanyRegistrationDisputeVerificationEvidenceReadModel(
                    CompanyRegistrationDisputeEvidenceType.LEGACY,
                ),
            contacts = BoundedCompanyRegistrationDisputeContacts(emptyList(), false),
            cleanup = null,
            decisions = BoundedCompanyRegistrationDisputeDecisions(emptyList(), false),
        )

    private fun rejectedDetailReadModel(): CompanyRegistrationDisputeDetailReadModel =
        detailReadModel().copy(
            overview =
                detailReadModel().overview.copy(
                    status = CompanyMergeCaseStatus.REJECTED,
                    rejectedByAccountId = 32,
                    rejectionReason = "서류 불일치",
                    rejectedAt = REJECTED_AT,
                    appealDueAt = APPEAL_DUE_AT,
                ),
            contacts =
                BoundedCompanyRegistrationDisputeContacts(
                    listOf(CompanyRegistrationDisputeContactReadModel(5, CompanyMergeContactType.INQUIRY, 31, "추가 문의", NOW)),
                    true,
                ),
            decisions =
                BoundedCompanyRegistrationDisputeDecisions(
                    listOf(
                        CompanyRegistrationDisputeDecisionReadModel(
                            id = 8,
                            reviewReason = CompanyRegistrationDisputeReviewReason.VERIFIED_COMPANY_RESPONSE_OVERDUE,
                            decision = CompanyRegistrationDisputeDecision.REQUIRE_COMPANY_REVIEW,
                            expectedRevision = 2,
                            resultRevision = 3,
                            actorPrincipal = "admin@example.com",
                            actorOperatorId = 91,
                            decisionReason = "추가 확인 필요",
                            userResponse = "회사가 다시 확인해 주세요.",
                            decidedAt = NOW.minusDays(2),
                        ),
                    ),
                    true,
                ),
        )

    private fun finalizedDetailReadModel(): CompanyRegistrationDisputeDetailReadModel =
        detailReadModel().copy(
            overview =
                detailReadModel().overview.copy(
                    status = CompanyMergeCaseStatus.FINALIZED,
                    finalizedByAccountId = 33,
                    finalizedAt = FINALIZED_AT,
                    finalizedMemberCount = 6,
                ),
        )

    private fun cleanupDetailReadModel(): CompanyRegistrationDisputeDetailReadModel =
        detailReadModel().copy(
            overview =
                detailReadModel().overview.copy(
                    status = CompanyMergeCaseStatus.CLEANUP_PENDING,
                    cleanupStartedAt = CLEANUP_STARTED_AT,
                ),
            cleanup =
                CompanyRegistrationDisputeCleanupReadModel(
                    state = "RETRY_WAIT",
                    attemptCount = 2,
                    nextAttemptAt = NEXT_ATTEMPT_AT,
                    lastStartedAt = LAST_STARTED_AT,
                    completedAt = null,
                ),
        )

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-27T10:00:00+09:00")
        val REJECTED_AT: OffsetDateTime = NOW.minusDays(2)
        val APPEAL_DUE_AT: OffsetDateTime = NOW.plusDays(5)
        val FINALIZED_AT: OffsetDateTime = NOW.minusHours(3)
        val CLEANUP_STARTED_AT: OffsetDateTime = NOW.minusHours(2)
        val LAST_STARTED_AT: OffsetDateTime = NOW.minusMinutes(30)
        val NEXT_ATTEMPT_AT: OffsetDateTime = NOW.plusMinutes(30)
        val CLOCK: Clock = Clock.fixed(NOW.toInstant(), ZoneOffset.ofHours(9))
    }
}
