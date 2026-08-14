package kr.co.mate.mate_api.application.port.out.companyregistration

import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationProposalReadSnapshot
import java.util.UUID

/** 소유권을 SQL에서 제한하여 회사 등록 제안 snapshot 한 건만 읽는 persistence 경계다. */
fun interface CompanyRegistrationProposalQueryPort {
    /** 미존재·다른 owner·비활성 문서는 동일한 null로 숨긴다. */
    fun findOwned(query: FindOwnedCompanyRegistrationProposalQuery): CompanyRegistrationProposalReadSnapshot?
}

/** persistence가 owner-scoped 단건 조회에 사용하는 UUID 제안 조건이다. */
data class FindOwnedCompanyRegistrationProposalQuery(
    val accountId: Long,
    val proposalId: UUID,
) {
    init {
        require(accountId > 0L) { "Company registration proposal account ID must be positive" }
    }
}
