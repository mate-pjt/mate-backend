package kr.co.mate.mate_api.application.service.companymembership.membershipchange

import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.CompanyMembershipChangeRequestPageResult
import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.CompanyMembershipChangeRequestResult
import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.CompanyMembershipChangeRequestsQuery
import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.GetCompanyMembershipChangeRequestQuery
import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.GetCompanyMembershipChangeRequestUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.GetCompanyMembershipChangeRequestsUseCase
import kr.co.mate.mate_api.application.port.out.companymembership.membershipchange.CompanyMembershipChangeRequestPageReadQuery
import kr.co.mate.mate_api.application.port.out.companymembership.membershipchange.CompanyMembershipChangeRequestViewPort
import kr.co.mate.mate_api.global.exception.CompanyMembershipChangeRequestErrorCode
import kr.co.mate.mate_api.global.exception.CompanyMembershipErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service

/** 조회 자격 확인 뒤 SQL 페이지를 읽는다. 바깥 transaction을 열지 않아 adapter의 repeatable-read 경계를 유지한다. */
@Service
class CompanyMembershipChangeRequestQueryService(
    private val access: CompanyMembershipChangeAccess,
    private val views: CompanyMembershipChangeRequestViewPort,
    private val presenter: CompanyMembershipChangeRequestPresenter,
) : GetCompanyMembershipChangeRequestUseCase,
    GetCompanyMembershipChangeRequestsUseCase {
    override fun get(query: GetCompanyMembershipChangeRequestQuery): CompanyMembershipChangeRequestResult {
        if (query.changeRequestId <= 0) throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE)
        // 현재 활성 계정의 조회 자격을 읽으며 본인 이력을 회사 변경 잠금에 묶지 않는다.
        val viewer = access.viewer(query.accountId)
        // 본인 또는 현재 담당자 범위를 통과한 이력만 공개한다.
        val view =
            views.findVisible(query.changeRequestId, viewer)
                ?: throw MateException(CompanyMembershipChangeRequestErrorCode.CHANGE_REQUEST_NOT_FOUND)
        return presenter.present(view, viewer)
    }

    override fun findCompanyPage(query: CompanyMembershipChangeRequestsQuery): CompanyMembershipChangeRequestPageResult = page(query, false)

    override fun findMyPage(query: CompanyMembershipChangeRequestsQuery): CompanyMembershipChangeRequestPageResult = page(query, true)

    /** 입력 필터를 검증한 뒤 SQL에서 이미 권한·상태를 적용한 페이지를 그대로 공개한다. */
    private fun page(
        query: CompanyMembershipChangeRequestsQuery,
        mine: Boolean,
    ): CompanyMembershipChangeRequestPageResult {
        if (query.page < 0 ||
            query.size !in 1..100 ||
            (query.companyId != null && query.companyId <= 0) ||
            (query.membershipId != null && query.membershipId <= 0) ||
            (mine && (query.companyId != null || query.membershipId != null)) ||
            (!mine && query.companyId == null)
        ) {
            throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE)
        }
        // 현재 활성 계정의 조회 자격을 읽으며 본인 이력을 회사 변경 잠금에 묶지 않는다.
        val viewer = access.viewer(query.accountId)
        if (!mine && viewer.companyId != query.companyId) throw MateException(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN)
        // 권한·실효 상태를 먼저 적용한 SQL 페이지와 전체 건수를 받아 화면 결과로 묶는다.
        val result =
            views.findPage(
                CompanyMembershipChangeRequestPageReadQuery(
                    viewer,
                    mine,
                    query.companyId,
                    query.membershipId,
                    query.status,
                    query.page,
                    query.size,
                ),
            )
        return CompanyMembershipChangeRequestPageResult(
            result.content.map { presenter.present(it, viewer) },
            query.page,
            query.size,
            result.totalElements,
            (result.totalElements + query.size - 1) / query.size,
        )
    }
}
