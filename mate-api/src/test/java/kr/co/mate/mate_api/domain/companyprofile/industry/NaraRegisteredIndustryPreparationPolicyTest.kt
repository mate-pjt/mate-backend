package kr.co.mate.mate_api.domain.companyprofile.industry

import kr.co.mate.mate_api.application.port.out.companyprofile.NaraRegisteredIndustrySourceRow
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class NaraRegisteredIndustryPreparationPolicyTest {
    @Test
    fun `exact duplicate와 null 대 non-null 이름은 conflict가 아니다`() {
        val rows =
            listOf(
                row(1, "1440", null, true),
                row(2, "1440", "토목공사업", true),
                row(3, "1440", "토목공사업", true),
            )

        assertThat(NaraRegisteredIndustryPreparationPolicy.validate(rows))
            .isEqualTo(NaraRegisteredIndustryPreparationValidation.Valid)
    }

    @Test
    fun `같은 code의 representative 또는 서로 다른 non-null name 충돌은 permanent다`() {
        assertThat(
            NaraRegisteredIndustryPreparationPolicy.validate(
                listOf(row(1, "1440", "토목공사업", true), row(2, "1440", "토목공사업", false)),
            ),
        ).isEqualTo(NaraRegisteredIndustryPreparationValidation.PermanentConflict)
        assertThat(
            NaraRegisteredIndustryPreparationPolicy.validate(
                listOf(row(1, "1440", "토목공사업", true), row(2, "1440", "건축공사업", true)),
            ),
        ).isEqualTo(NaraRegisteredIndustryPreparationValidation.PermanentConflict)
    }

    @Test
    fun `NARA raw와 source row는 업종 코드와 이름을 문자열 표현에서 숨긴다`() {
        val raw = row(7, "9301", "합성전용업종", true)
        val source = NaraRegisteredIndustrySourceRow(7, "9301", null, true)

        assertThat(raw.toString())
            .isEqualTo("NaraRegisteredIndustryRawValue(registrationOrder=7, values=[REDACTED], representative=true)")
        assertThat(source.toString())
            .isEqualTo(
                "NaraRegisteredIndustrySourceRow(registrationOrder=7, code=[REDACTED], " +
                    "sourceName=[REDACTED], representative=true)",
            )
    }

    private fun row(
        order: Int,
        code: String,
        name: String?,
        representative: Boolean,
    ) = NaraRegisteredIndustryRawValue(
        registrationOrder = order,
        code = code,
        sourceName = name,
        normalizedSourceName = name,
        representative = representative,
    )
}
