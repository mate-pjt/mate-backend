package kr.co.mate.mate_api.application.service.bid.analysis

import kr.co.mate.mate_api.application.port.out.bid.analysis.BidderBidReadPort
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidderReadModel
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipQueryPort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyBasicProfileReadPort
import org.springframework.stereotype.Component

/** 로그인한 계정이 지금 소속된 회사를 개찰 참여 업체 중에서 찾는다. */
@Component
class MyCompanyBidderReader(
    private val memberships: CompanyMembershipQueryPort,
    private val companies: CompanyBasicProfileReadPort,
    private val bids: BidderBidReadPort,
) {
    /**
     * @param accountId 로그인한 계정 ID
     * @return 소속된 회사가 없으면 null
     */
    fun find(accountId: Long): MyCompanyBidder? {
        val company = memberships.findActiveByAccountId(accountId)?.let { companies.findActive(it.companyId) } ?: return null
        return MyCompanyBidder(company.companyName, bids.findBidderByBusinessNumber(company.businessNumber))
    }
}

/** 로그인한 계정의 회사다. */
data class MyCompanyBidder(
    val companyName: String,
    /** 개찰에 참여한 적이 없으면 null이다. */
    val bidder: BidderReadModel?,
)
