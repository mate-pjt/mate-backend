package kr.co.mate.mate_api.application.service.companyregistrationdispute

import kr.co.mate.mate_api.application.port.input.companyregistrationdispute.CompanyRegistrationDisputeListQuery
import kr.co.mate.mate_api.application.port.input.companyregistrationdispute.CompanyRegistrationDisputeListScope
import kr.co.mate.mate_api.application.port.out.companyregistrationdispute.CompanyRegistrationDisputeListItemReadModel
import kr.co.mate.mate_api.application.port.out.companyregistrationdispute.CompanyRegistrationDisputeListQueryPort
import kr.co.mate.mate_api.application.port.out.companyregistrationdispute.CompanyRegistrationDisputePageQuery
import kr.co.mate.mate_api.application.port.out.companyregistrationdispute.CompanyRegistrationDisputePageReadModel
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseStatus
import kr.co.mate.mate_api.domain.companyregistrationdispute.CompanyRegistrationDisputeDecision
import kr.co.mate.mate_api.domain.companyregistrationdispute.CompanyRegistrationDisputeReviewReason
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.Clock
import java.time.OffsetDateTime
import java.time.ZoneOffset

class CompanyRegistrationDisputeListServiceTest {
    @Test
    fun `목록 조회는 같은 기준 시각으로 요청하고 회사와 판정 정보를 응답으로 변환한다`() {
        var captured: CompanyRegistrationDisputePageQuery? = null
        val service =
            CompanyRegistrationDisputeListService(
                CompanyRegistrationDisputeListQueryPort { query ->
                    captured = query
                    CompanyRegistrationDisputePageReadModel(
                        items =
                            listOf(
                                CompanyRegistrationDisputeListItemReadModel(
                                    caseId = 41,
                                    reviewReason = CompanyRegistrationDisputeReviewReason.APPEAL_SUBMITTED,
                                    caseStatus = CompanyMergeCaseStatus.FINALIZED,
                                    businessNumber = "1234567890",
                                    verifiedCompanyId = 11,
                                    verifiedCompanyName = "인증 회사",
                                    sourceCompanyId = 12,
                                    sourceCompanyName = "원본 회사",
                                    revision = 4,
                                    actionRequiredAt = null,
                                    latestDecision = CompanyRegistrationDisputeDecision.KEEP_VERIFIED_COMPANY,
                                    decidedAt = DECIDED_AT,
                                ),
                            ),
                        page = 1,
                        size = 2,
                        totalElements = 5,
                    )
                },
                CLOCK,
            )

        val result =
            service.find(
                CompanyRegistrationDisputeListQuery(
                    scope = CompanyRegistrationDisputeListScope.COMPLETED,
                    reviewReason = CompanyRegistrationDisputeReviewReason.APPEAL_SUBMITTED,
                    page = 1,
                    size = 2,
                ),
            )

        assertThat(captured)
            .isEqualTo(
                CompanyRegistrationDisputePageQuery(
                    CompanyRegistrationDisputeListScope.COMPLETED,
                    CompanyRegistrationDisputeReviewReason.APPEAL_SUBMITTED,
                    1,
                    2,
                    NOW,
                ),
            )
        assertThat(result.page).isEqualTo(1)
        assertThat(result.size).isEqualTo(2)
        assertThat(result.totalElements).isEqualTo(5)
        assertThat(result.totalPages).isEqualTo(3)
        assertThat(result.hasNext).isTrue()
        val item = result.items.single()
        assertThat(item.caseId).isEqualTo(41)
        assertThat(item.reviewReason).isEqualTo(CompanyRegistrationDisputeReviewReason.APPEAL_SUBMITTED)
        assertThat(item.caseStatus).isEqualTo(CompanyMergeCaseStatus.FINALIZED)
        assertThat(item.businessNumber).isEqualTo("1234567890")
        assertThat(item.verifiedCompany.id).isEqualTo(11)
        assertThat(item.verifiedCompany.name).isEqualTo("인증 회사")
        assertThat(item.sourceCompany.id).isEqualTo(12)
        assertThat(item.sourceCompany.name).isEqualTo("원본 회사")
        assertThat(item.revision).isEqualTo(4)
        assertThat(item.actionRequiredAt).isNull()
        assertThat(item.latestDecision).isEqualTo(CompanyRegistrationDisputeDecision.KEEP_VERIFIED_COMPANY)
        assertThat(item.decidedAt).isEqualTo(DECIDED_AT)
    }

    @Test
    fun `음수 page와 범위 밖 size와 offset overflow는 조회 전에 거절한다`() {
        var calls = 0
        val service =
            CompanyRegistrationDisputeListService(
                CompanyRegistrationDisputeListQueryPort {
                    calls += 1
                    error("호출되면 안 된다")
                },
                CLOCK,
            )
        val invalidQueries =
            listOf(
                CompanyRegistrationDisputeListQuery(page = -1),
                CompanyRegistrationDisputeListQuery(size = 0),
                CompanyRegistrationDisputeListQuery(size = CompanyRegistrationDisputeListQuery.MAX_SIZE + 1),
                CompanyRegistrationDisputeListQuery(page = Int.MAX_VALUE, size = 2),
            )

        invalidQueries.forEach { query ->
            val error = assertThrows<MateException> { service.find(query) }
            assertThat(error.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
        }
        assertThat(calls).isZero()
    }

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-27T10:00:00+09:00")
        val DECIDED_AT: OffsetDateTime = NOW.minusHours(1)
        val CLOCK: Clock = Clock.fixed(NOW.toInstant(), ZoneOffset.ofHours(9))
    }
}
