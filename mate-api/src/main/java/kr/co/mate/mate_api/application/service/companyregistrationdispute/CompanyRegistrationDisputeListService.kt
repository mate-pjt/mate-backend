package kr.co.mate.mate_api.application.service.companyregistrationdispute

import kr.co.mate.mate_api.application.port.input.companyregistrationdispute.CompanyRegistrationDisputeCompanyResult
import kr.co.mate.mate_api.application.port.input.companyregistrationdispute.CompanyRegistrationDisputeListItemResult
import kr.co.mate.mate_api.application.port.input.companyregistrationdispute.CompanyRegistrationDisputeListQuery
import kr.co.mate.mate_api.application.port.input.companyregistrationdispute.CompanyRegistrationDisputeListResult
import kr.co.mate.mate_api.application.port.input.companyregistrationdispute.CompanyRegistrationDisputeListUseCase
import kr.co.mate.mate_api.application.port.out.companyregistrationdispute.CompanyRegistrationDisputeListQueryPort
import kr.co.mate.mate_api.application.port.out.companyregistrationdispute.CompanyRegistrationDisputePageQuery
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime

/** 관리자 목록 입력을 검증하고 하나의 기준 시각으로 요청한 페이지를 조회한다. */
@Service
@Transactional(readOnly = true)
class CompanyRegistrationDisputeListService(
    private val queryPort: CompanyRegistrationDisputeListQueryPort,
    private val clock: Clock,
) : CompanyRegistrationDisputeListUseCase {
    /** 입력을 검증하고 현재 시각을 한 번 고정해 조회 결과를 application 응답으로 변환한다. */
    override fun find(query: CompanyRegistrationDisputeListQuery): CompanyRegistrationDisputeListResult {
        validate(query)
        val page =
            queryPort.findPage(
                CompanyRegistrationDisputePageQuery(
                    query.scope,
                    query.reviewReason,
                    query.page,
                    query.size,
                    OffsetDateTime.now(clock),
                ),
            )
        return CompanyRegistrationDisputeListResult(
            page.items.map { item ->
                CompanyRegistrationDisputeListItemResult(
                    item.caseId,
                    item.reviewReason,
                    item.caseStatus,
                    item.businessNumber,
                    CompanyRegistrationDisputeCompanyResult(item.verifiedCompanyId, item.verifiedCompanyName),
                    CompanyRegistrationDisputeCompanyResult(item.sourceCompanyId, item.sourceCompanyName),
                    item.revision,
                    item.actionRequiredAt,
                    item.latestDecision,
                    item.decidedAt,
                )
            },
            page.page,
            page.size,
            page.totalElements,
        )
    }

    /** DB offset이 안전한 범위에 있도록 page와 size 조합을 제한한다. */
    private fun validate(query: CompanyRegistrationDisputeListQuery) {
        if (
            query.page < 0 ||
            query.size !in 1..CompanyRegistrationDisputeListQuery.MAX_SIZE ||
            query.page.toLong() * query.size.toLong() > Int.MAX_VALUE
        ) {
            throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "page 또는 size가 허용 범위를 벗어났습니다.")
        }
    }
}
