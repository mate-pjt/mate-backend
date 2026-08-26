package kr.co.mate.mate_api.domain.bid.personalfilter

import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.ContractMethod
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import java.time.LocalDate

/** 사용자가 공고 목록에서 반복해서 사용할 검색 조건과 그 조합 규칙을 나타낸다. */
data class PersonalBidNoticeFilter(
    val bidTypes: Set<BidType> = emptySet(),
    val regionCodes: Set<String> = emptySet(),
    val industryCodes: Set<String> = emptySet(),
    val contractMethods: Set<ContractMethod> = emptySet(),
    val dateType: PersonalBidNoticeDateType? = null,
    val dateFrom: LocalDate? = null,
    val dateTo: LocalDate? = null,
    val amountType: PersonalBidNoticeAmountType? = null,
    val amountMin: Long? = null,
    val amountMax: Long? = null,
    val regionOnly: Boolean = false,
    val jointContract: PersonalBidNoticeJointContract = PersonalBidNoticeJointContract.ALL,
) {
    init {
        validateCodes("regionCodes", regionCodes, MAX_REGION_CODES)
        validateCodes("industryCodes", industryCodes, MAX_INDUSTRY_CODES)
        if (dateFrom != null || dateTo != null) requireInput(dateType != null, "기간을 지정할 때 dateType이 필요합니다.")
        requireInput(dateFrom == null || dateTo == null || !dateFrom.isAfter(dateTo), "dateFrom은 dateTo보다 늦을 수 없습니다.")
        requireInput(amountMin == null || amountMin >= 0L, "amountMin은 0 이상이어야 합니다.")
        requireInput(amountMax == null || amountMax >= 0L, "amountMax는 0 이상이어야 합니다.")
        if (amountMin != null || amountMax != null) requireInput(amountType != null, "금액을 지정할 때 amountType이 필요합니다.")
        requireInput(amountMin == null || amountMax == null || amountMin <= amountMax, "amountMin은 amountMax보다 클 수 없습니다.")
        requireInput(!regionOnly || regionCodes.isNotEmpty(), "지역 업체만 선택하려면 지역이 필요합니다.")
    }

    companion object {
        const val MAX_REGION_CODES = 50
        const val MAX_INDUSTRY_CODES = 100
        const val MAX_CODE_LENGTH = 20
        val CODE_PATTERN = Regex("[A-Za-z0-9_-]+")

        /** 아무 조건도 선택하지 않은 개인 필터를 만든다. */
        fun empty(): PersonalBidNoticeFilter = PersonalBidNoticeFilter()

        /** 저장 가능한 코드 개수와 형식을 확인해 잘못된 지역·업종 조건을 거부한다. */
        private fun validateCodes(
            field: String,
            values: Set<String>,
            maxCount: Int,
        ) {
            requireInput(
                values.size <= maxCount && values.all { it.isNotBlank() && it.length <= MAX_CODE_LENGTH && CODE_PATTERN.matches(it) },
                "$field 값이 허용 범위를 벗어났습니다.",
            )
        }

        private fun requireInput(
            valid: Boolean,
            message: String,
        ) {
            if (!valid) throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, message)
        }
    }
}

/** 공고를 어느 일정 기준으로 조회할지 나타낸다. */
enum class PersonalBidNoticeDateType {
    BID_BEGIN,
    PARTICIPATION_DEADLINE,
    BID_CLOSE,
}

/** 공고 금액 범위를 어느 금액 기준으로 적용할지 나타낸다. */
enum class PersonalBidNoticeAmountType {
    BASE_PRICE,
    ESTIMATED_PRICE,
}

/** 공동도급 공고를 모두 볼지, 필수 또는 허용 공고만 볼지 나타낸다. */
enum class PersonalBidNoticeJointContract {
    ALL,
    REQUIRED,
    AVAILABLE,
}
