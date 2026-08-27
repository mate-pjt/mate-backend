package kr.co.mate.mate_api.adapter.input.web.companyregistrationdispute.request

import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import kr.co.mate.mate_api.application.port.input.companyregistrationdispute.CompanyRegistrationDisputeListQuery
import kr.co.mate.mate_api.application.port.input.companyregistrationdispute.CompanyRegistrationDisputeListScope
import kr.co.mate.mate_api.domain.companyregistrationdispute.CompanyRegistrationDisputeReviewReason

/** 운영 심사 목록의 범위·사유·page 조건을 받는 HTTP query parameter다. */
data class CompanyRegistrationDisputeListRequest(
    val scope: CompanyRegistrationDisputeListScope = CompanyRegistrationDisputeListScope.ACTION_REQUIRED,
    val reviewReason: CompanyRegistrationDisputeReviewReason? = null,
    @field:Min(0)
    val page: Int = CompanyRegistrationDisputeListQuery.DEFAULT_PAGE,
    @field:Min(1)
    @field:Max(CompanyRegistrationDisputeListQuery.MAX_SIZE.toLong())
    val size: Int = CompanyRegistrationDisputeListQuery.DEFAULT_SIZE,
)

/** 검증된 HTTP 값을 application 목록 입력으로 변환한다. */
fun CompanyRegistrationDisputeListRequest.toQuery() = CompanyRegistrationDisputeListQuery(scope, reviewReason, page, size)
