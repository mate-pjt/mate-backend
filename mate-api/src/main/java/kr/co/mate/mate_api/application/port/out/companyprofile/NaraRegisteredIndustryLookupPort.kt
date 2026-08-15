package kr.co.mate.mate_api.application.port.out.companyprofile

import java.time.OffsetDateTime

/** 회사 프로필 보강 흐름이 나라장터 등록업종 원문 전체를 순서대로 조회하는 전용 HTTP 경계다. */
fun interface NaraRegisteredIndustryLookupPort {
    /** 기존 회사정보 조회 계약과 독립적으로 exact 사업자번호의 업종 목록만 조회한다. */
    fun findAllByBusinessNumber(businessNumber: String): NaraRegisteredIndustryLookupResult
}

/** 업종 전용 조회가 원문이나 사업자번호를 노출하지 않고 반환하는 bounded 결과다. */
sealed interface NaraRegisteredIndustryLookupResult {
    val checkedAt: OffsetDateTime

    /** provider 순서를 유지한 모든 업종 row다. */
    class Found(
        override val checkedAt: OffsetDateTime,
        val rows: List<NaraRegisteredIndustrySourceRow>,
    ) : NaraRegisteredIndustryLookupResult {
        init {
            require(rows.isNotEmpty() && rows.size <= MAX_ROWS) { "Found NARA industries must be bounded" }
        }

        override fun toString(): String =
            "NaraRegisteredIndustryLookupResult.Found(checkedAt=$checkedAt, rowCount=${rows.size}, values=[REDACTED])"

        private companion object {
            const val MAX_ROWS = 2000
        }
    }

    /** 정상 응답에 등록업종이 없는 결과다. */
    data class NoData(
        override val checkedAt: OffsetDateTime,
    ) : NaraRegisteredIndustryLookupResult

    /** 응답 row의 사업자번호가 exact 요청 대상을 벗어난 결과다. */
    data class IdentityMismatch(
        override val checkedAt: OffsetDateTime,
    ) : NaraRegisteredIndustryLookupResult

    /** 원문 메시지 없이 재시도 가능성과 영구 실패를 구분한 provider 실패다. */
    data class ProviderFailure(
        override val checkedAt: OffsetDateTime,
        val category: NaraRegisteredIndustryProviderFailureCategory,
    ) : NaraRegisteredIndustryLookupResult
}

/** 나라장터 업종 응답에서 실제 확인된 필드만 보존하는 source row다. */
data class NaraRegisteredIndustrySourceRow(
    val registrationOrder: Int,
    val code: String,
    val sourceName: String?,
    val representative: Boolean,
) {
    init {
        require(registrationOrder in 1..2000) { "NARA industry registration order must be bounded" }
        require(CODE.matches(code)) { "NARA industry code must contain four digits" }
        require(sourceName == null || (sourceName.isNotBlank() && sourceName.length <= 200)) {
            "Invalid NARA industry source name"
        }
    }

    override fun toString(): String =
        "NaraRegisteredIndustrySourceRow(registrationOrder=$registrationOrder, code=[REDACTED], " +
            "sourceName=[REDACTED], representative=$representative)"

    private companion object {
        val CODE = Regex("^[0-9]{4}$")
    }
}

/** worker retry 정책이 사용할 수 있는 개인정보 없는 provider 실패 분류다. */
enum class NaraRegisteredIndustryProviderFailureCategory(
    val retryable: Boolean,
) {
    TRANSIENT_UNAVAILABLE(true),
    TRANSIENT_RATE_LIMITED(true),
    PERMANENT_RESPONSE(false),
    BOUNDS_EXCEEDED(false),
}
