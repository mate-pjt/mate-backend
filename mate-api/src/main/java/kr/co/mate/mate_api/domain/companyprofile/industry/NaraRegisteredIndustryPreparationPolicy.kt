package kr.co.mate.mate_api.domain.companyprofile.industry

/** exact duplicate는 허용하고 같은 code의 모순만 영구 실패로 분류하는 순수 준비 정책이다. */
object NaraRegisteredIndustryPreparationPolicy {
    /** 같은 code의 representative 또는 서로 다른 non-null 정규화 이름 모순을 거부한다. */
    fun validate(rows: List<NaraRegisteredIndustryRawValue>): NaraRegisteredIndustryPreparationValidation {
        require(rows.isNotEmpty() && rows.size <= 2000) { "NARA industry rows must be bounded" }
        rows.groupBy(NaraRegisteredIndustryRawValue::code).values.forEach { sameCode ->
            if (sameCode.map(NaraRegisteredIndustryRawValue::representative).distinct().size > 1) {
                return NaraRegisteredIndustryPreparationValidation.PermanentConflict
            }
            val nonNullNames = sameCode.mapNotNull(NaraRegisteredIndustryRawValue::normalizedSourceName).distinct()
            if (nonNullNames.size > 1) {
                return NaraRegisteredIndustryPreparationValidation.PermanentConflict
            }
        }
        return NaraRegisteredIndustryPreparationValidation.Valid
    }
}

/** adapter row를 정규화한 뒤 resolver 전에 사용하는 개인정보 차단 값이다. */
data class NaraRegisteredIndustryRawValue(
    val registrationOrder: Int,
    val code: String,
    val sourceName: String?,
    val normalizedSourceName: String?,
    val representative: Boolean,
) {
    override fun toString(): String =
        "NaraRegisteredIndustryRawValue(registrationOrder=$registrationOrder, values=[REDACTED], " +
            "representative=$representative)"
}

sealed interface NaraRegisteredIndustryPreparationValidation {
    data object Valid : NaraRegisteredIndustryPreparationValidation

    data object PermanentConflict : NaraRegisteredIndustryPreparationValidation
}
