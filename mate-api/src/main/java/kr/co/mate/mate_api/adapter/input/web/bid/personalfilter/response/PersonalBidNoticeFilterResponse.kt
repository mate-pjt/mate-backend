package kr.co.mate.mate_api.adapter.input.web.bid.personalfilter.response

import kr.co.mate.mate_api.application.port.input.bid.personalfilter.PersonalBidNoticeFilterResult
import kr.co.mate.mate_api.application.port.input.bid.personalfilter.PersonalBidNoticeFilterSource
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.ContractMethod
import kr.co.mate.mate_api.domain.bid.personalfilter.PersonalBidNoticeAmountType
import kr.co.mate.mate_api.domain.bid.personalfilter.PersonalBidNoticeDateType
import kr.co.mate.mate_api.domain.bid.personalfilter.PersonalBidNoticeFilter
import kr.co.mate.mate_api.domain.bid.personalfilter.PersonalBidNoticeJointContract
import java.time.LocalDate

/** 현재 적용할 필터와 출처, 다음 변경에 사용할 버전을 API 응답으로 제공한다. */
data class PersonalBidNoticeFilterResponse(
    val source: PersonalBidNoticeFilterSource,
    val version: Long?,
    val canImportCompany: Boolean,
    val filter: PersonalBidNoticeFilterValuesResponse,
)

/** 공고 목록 화면이 각 검색 조건에 바로 사용할 개인 필터 값이다. */
data class PersonalBidNoticeFilterValuesResponse(
    val bidTypes: Set<BidType>,
    val regionCodes: Set<String>,
    val industryCodes: Set<String>,
    val contractMethods: Set<ContractMethod>,
    val dateType: PersonalBidNoticeDateType?,
    val dateFrom: LocalDate?,
    val dateTo: LocalDate?,
    val amountType: PersonalBidNoticeAmountType?,
    val amountMin: Long?,
    val amountMax: Long?,
    val regionOnly: Boolean,
    val jointContract: PersonalBidNoticeJointContract,
)

/** application 결과를 외부 응답 형태로 바꾼다. */
fun PersonalBidNoticeFilterResult.toResponse(): PersonalBidNoticeFilterResponse =
    PersonalBidNoticeFilterResponse(source, version, canImportCompany, filter.toResponse())

private fun PersonalBidNoticeFilter.toResponse(): PersonalBidNoticeFilterValuesResponse =
    PersonalBidNoticeFilterValuesResponse(
        bidTypes,
        regionCodes,
        industryCodes,
        contractMethods,
        dateType,
        dateFrom,
        dateTo,
        amountType,
        amountMin,
        amountMax,
        regionOnly,
        jointContract,
    )
