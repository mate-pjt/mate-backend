package kr.co.mate.mate_api.application.service.bid.analysis

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAmountPosition
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningCompanyPageQuery
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningCompanySort
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidOpeningSourceReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidOpeningSourceReadModel.Participant
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipQueryPort
import kr.co.mate.mate_api.application.port.out.companymembership.result.CompanyMembershipRecord
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyBasicProfileReadModel
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyBasicProfileReadPort
import kr.co.mate.mate_api.application.service.bid.analysis.BidOpeningSample.QUERY
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import java.math.BigDecimal

class MyCompanyBidOpeningQueryServiceTest {
    @Test
    fun `소속된 회사의 사업자번호로 참여업체를 찾아 업체 목록과 같은 결과를 돌려준다`() {
        val mine = requireNotNull(service().getMyCompany(ACCOUNT_ID, QUERY))

        assertThat(mine.companyName).isEqualTo("우리")
        assertThat(mine.position).isEqualTo(BidAmountPosition.BELOW_MINIMUM)
        // 하한선에 못 미친 세 곳 중 우리 금액이 하한선에 가장 가깝다.
        assertThat(mine.belowMinimumOrder).isEqualTo(1)
        val firstPage = BidOpeningCompanyPageQuery(QUERY, BidOpeningCompanySort.RANK, page = 0, size = 20)
        assertThat(BidOpeningDetailQueryService(BidOpeningSample.reader(SOURCE)).getCompanies(firstPage).items).containsOnlyOnce(mine)
    }

    @Test
    fun `소속된 회사가 없거나 가격으로 겨루지 않았으면 결과가 없다`() {
        val withoutUs = SOURCE.copy(participants = BidOpeningSample.SOURCE.participants)
        val disqualified = SOURCE.copy(participants = withoutUs.participants + OURS.copy(bidAmount = null, resultRemark = "서류미제출"))

        assertThat(service(hasMembership = false).getMyCompany(ACCOUNT_ID, QUERY)).isNull()
        assertThat(service(hasCompany = false).getMyCompany(ACCOUNT_ID, QUERY)).isNull()
        assertThat(service(withoutUs).getMyCompany(ACCOUNT_ID, QUERY)).isNull()
        assertThat(service(disqualified).getMyCompany(ACCOUNT_ID, QUERY)).isNull()
    }

    @Test
    fun `계산할 수 없는 회차에는 조회 대상 없음으로 답한다`() {
        val exception = assertThrows<MateException> { service(SOURCE.copy(aValue = null)).getMyCompany(ACCOUNT_ID, QUERY) }

        assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.RESOURCE_NOT_FOUND)
    }

    private fun service(
        source: BidOpeningSourceReadModel = SOURCE,
        hasMembership: Boolean = true,
        hasCompany: Boolean = true,
    ): MyCompanyBidOpeningQueryService {
        val membership = mock(CompanyMembershipRecord::class.java)
        `when`(membership.companyId).thenReturn(COMPANY_ID)
        val memberships = mock(CompanyMembershipQueryPort::class.java)
        `when`(memberships.findActiveByAccountId(ACCOUNT_ID)).thenReturn(membership.takeIf { hasMembership })
        val company = mock(CompanyBasicProfileReadModel::class.java)
        `when`(company.businessNumber).thenReturn(OUR_BUSINESS_NUMBER)
        val companies = CompanyBasicProfileReadPort { companyId -> company.takeIf { hasCompany && companyId == COMPANY_ID } }
        return MyCompanyBidOpeningQueryService(BidOpeningSample.reader(source), memberships, companies)
    }

    private companion object {
        const val ACCOUNT_ID = 42L
        const val COMPANY_ID = 77L
        const val OUR_BUSINESS_NUMBER = "9990000001"
        private val OURS = Participant(null, "우리", "대표", BigDecimal("90100000"), "낙찰하한선 미달", OUR_BUSINESS_NUMBER)
        private val SOURCE = BidOpeningSample.SOURCE.copy(participants = BidOpeningSample.SOURCE.participants + OURS)
    }
}
