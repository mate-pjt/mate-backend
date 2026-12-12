package kr.co.mate.mate_api.adapter.input.web.bid.personalfilter.request

import kr.co.mate.mate_api.application.port.input.bid.personalfilter.ImportCompanyPersonalBidNoticeFilterCommand
import kr.co.mate.mate_api.application.port.input.bid.personalfilter.ResetPersonalBidNoticeFilterCommand
import kr.co.mate.mate_api.application.port.input.bid.personalfilter.SavePersonalBidNoticeFilterCommand
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.ContractMethod
import kr.co.mate.mate_api.domain.bid.personalfilter.PersonalBidNoticeAmountType
import kr.co.mate.mate_api.domain.bid.personalfilter.PersonalBidNoticeDateType
import kr.co.mate.mate_api.domain.bid.personalfilter.PersonalBidNoticeFilter
import kr.co.mate.mate_api.domain.bid.personalfilter.PersonalBidNoticeJointContract
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import java.time.LocalDate

/** 개인 공고 필터 저장 요청을 계정 식별자와 결합해 application 명령으로 바꾼다. */
data class SavePersonalBidNoticeFilterRequest(
    val expectedVersion: Long?,
    val filter: PersonalBidNoticeFilterRequest,
) {
    /** 인증된 계정 식별자를 요청 값에 결합한다. */
    fun toCommand(accountId: Long): SavePersonalBidNoticeFilterCommand =
        SavePersonalBidNoticeFilterCommand(accountId, expectedVersion, filter.toDomain())
}

/** HTTP로 받은 공고 필터 값을 검증 가능한 도메인 값으로 바꾸기 위한 요청 본문이다. */
data class PersonalBidNoticeFilterRequest(
    val bidTypes: Set<String> = emptySet(),
    val regionCodes: Set<String> = emptySet(),
    val industryCodes: Set<String> = emptySet(),
    val contractMethods: Set<String> = emptySet(),
    val dateType: String? = null,
    val dateFrom: LocalDate? = null,
    val dateTo: LocalDate? = null,
    val amountType: String? = null,
    val amountMin: Long? = null,
    val amountMax: Long? = null,
    val regionOnly: Boolean = false,
    val jointContract: String = PersonalBidNoticeJointContract.ALL.name,
) {
    /** 문자열 선택값을 지원하는 열거값으로 변환하고 필터 조합 규칙을 확인한다. */
    fun toDomain(): PersonalBidNoticeFilter =
        PersonalBidNoticeFilter(
            bidTypes = bidTypes.mapTo(linkedSetOf()) { parseEnum(it, "bidTypes", BidType::valueOf) },
            regionCodes = regionCodes,
            industryCodes = industryCodes,
            contractMethods = contractMethods.mapTo(linkedSetOf()) { parseEnum(it, "contractMethods", ContractMethod::valueOf) },
            dateType = dateType?.let { parseEnum(it, "dateType", PersonalBidNoticeDateType::valueOf) },
            dateFrom = dateFrom,
            dateTo = dateTo,
            amountType = amountType?.let { parseEnum(it, "amountType", PersonalBidNoticeAmountType::valueOf) },
            amountMin = amountMin,
            amountMax = amountMax,
            regionOnly = regionOnly,
            jointContract = parseEnum(jointContract, "jointContract", PersonalBidNoticeJointContract::valueOf),
        )
}

/** 필터 초기화에 사용할 현재 버전을 받는다. */
data class PersonalBidNoticeFilterVersionRequest(
    val expectedVersion: Long?,
) {
    /** 인증된 계정 식별자를 더해 초기화 명령을 만든다. */
    fun toResetCommand(accountId: Long): ResetPersonalBidNoticeFilterCommand =
        ResetPersonalBidNoticeFilterCommand(accountId, expectedVersion)
}

/** 회사 정보 가져오기에 사용할 현재 버전과, 사용자가 화면에서 확인한 회사 ID(선택)를 받는다. */
data class ImportCompanyPersonalBidNoticeFilterRequest(
    val expectedVersion: Long?,
    /** 사용자가 화면에서 확인한 회사 ID(선택). 생략하거나 null이면 기존처럼 현재 소속 회사로 가져온다. */
    val confirmedCompanyId: Long? = null,
) {
    /** 인증된 계정 식별자를 더해 회사 정보 가져오기 명령을 만든다. */
    fun toImportCommand(accountId: Long): ImportCompanyPersonalBidNoticeFilterCommand =
        ImportCompanyPersonalBidNoticeFilterCommand(accountId, expectedVersion, confirmedCompanyId)
}

/** 지원하지 않는 문자열 선택값을 일관된 잘못된 요청 오류로 바꾼다. */
private fun <T> parseEnum(
    value: String,
    field: String,
    parser: (String) -> T,
): T =
    try {
        parser(value)
    } catch (_: IllegalArgumentException) {
        throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "지원하지 않는 $field 값입니다.")
    }
