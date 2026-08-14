package kr.co.mate.mate_api.application.port.out.businessverification

import kr.co.mate.mate_api.domain.businessverification.BusinessVerificationFailureCategory
import java.time.OffsetDateTime

/** 국세청에는 OCR에서 확정한 세 값만 보내며 선택 필드는 의도적으로 받지 않는다. */
interface NtsBusinessVerificationPort {
    fun validate(command: NtsBusinessValidationCommand): NtsBusinessValidationResult

    fun findStatus(businessNumber: String): NtsBusinessStatusResult
}

class NtsBusinessValidationCommand(
    val businessNumber: String,
    val openingDate: String,
    val representativeName: String,
) {
    init {
        require(BUSINESS_NUMBER.matches(businessNumber)) { "Business number must contain ten digits" }
        require(OPENING_DATE.matches(openingDate)) { "Opening date must use yyyyMMdd" }
        require(representativeName.isNotBlank() && representativeName.length <= 100) { "Invalid representative name" }
    }

    override fun toString(): String = "NtsBusinessValidationCommand([REDACTED])"

    private companion object {
        val BUSINESS_NUMBER = Regex("^[0-9]{10}$")
        val OPENING_DATE = Regex("^[0-9]{8}$")
    }
}

data class NtsBusinessValidationResult(
    val validCode: String,
    val checkedAt: OffsetDateTime,
) {
    init {
        require(validCode in setOf("01", "02")) { "Unsupported NTS validation code" }
    }
}

data class NtsBusinessStatusResult(
    val statusCode: String,
    val checkedAt: OffsetDateTime,
) {
    init {
        require(statusCode in setOf("01", "02", "03")) { "Unsupported NTS business status code" }
    }
}

/** 나라장터 미등록은 정상 결과이며, 통신·schema 실패와 구분한다. */
interface NaraCompanyInformationPort {
    fun findByBusinessNumber(businessNumber: String): NaraCompanyLookupResult
}

sealed interface NaraCompanyLookupResult {
    val checkedAt: OffsetDateTime

    class Registered(
        override val checkedAt: OffsetDateTime,
        val companyName: String?,
        val representativeName: String?,
        val baseAddress: String?,
        val detailAddress: String?,
        val telephoneNumber: String?,
        val industries: List<NaraRegisteredIndustry>,
    ) : NaraCompanyLookupResult {
        override fun toString(): String =
            "NaraCompanyLookupResult.Registered(checkedAt=$checkedAt, industryCount=${industries.size}, values=[REDACTED])"
    }

    data class NotRegistered(
        override val checkedAt: OffsetDateTime,
    ) : NaraCompanyLookupResult
}

data class NaraRegisteredIndustry(
    val registrationOrder: Int,
    val code: String,
    /** 실제 응답에서 업종명은 빈 값일 수 있어 master code로 보강하기 전까지 nullable이다. */
    val sourceName: String?,
    val representative: Boolean,
) {
    init {
        require(registrationOrder >= 1) { "Nara registration order must be positive" }
        require(code.isNotBlank() && code.length <= 20) { "Invalid Nara industry code" }
        require(sourceName == null || (sourceName.isNotBlank() && sourceName.length <= 200)) {
            "Invalid Nara industry name"
        }
    }
}

/** 외부 API 원문·URL·credential을 상위 계층으로 전달하지 않는 분류 예외다. */
class OfficialBusinessVerificationException(
    val failureCategory: BusinessVerificationFailureCategory,
) : RuntimeException("Official business verification failed")
