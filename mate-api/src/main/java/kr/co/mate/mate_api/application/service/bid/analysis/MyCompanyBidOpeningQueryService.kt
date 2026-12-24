package kr.co.mate.mate_api.application.service.bid.analysis

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningCompanyResult
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningQuery
import kr.co.mate.mate_api.application.port.input.bid.analysis.MyCompanyBidOpeningQueryUseCase
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipQueryPort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyBasicProfileReadPort
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional

/** 계정이 소속된 회사의 사업자번호로 개찰 참여업체 중 한 곳을 찾는다. */
@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
class MyCompanyBidOpeningQueryService(
    private val reader: BidOpeningAnalysisReader,
    private val memberships: CompanyMembershipQueryPort,
    private val companies: CompanyBasicProfileReadPort,
) : MyCompanyBidOpeningQueryUseCase {
    override fun getMyCompany(
        accountId: Long,
        opening: BidOpeningQuery,
    ): BidOpeningCompanyResult? {
        val analysis = reader.readAvailable(opening)
        val company = memberships.findActiveByAccountId(accountId)?.let { companies.findActive(it.companyId) }
        return company?.let { analysis.companyOf(it.businessNumber) }
    }
}
