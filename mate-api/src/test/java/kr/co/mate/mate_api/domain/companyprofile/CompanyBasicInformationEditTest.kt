package kr.co.mate.mate_api.domain.companyprofile

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.LocalDate

class CompanyBasicInformationEditTest {
    @Test
    fun `업종 코드와 주소를 정리하고 요청 순서를 유지한다`() {
        val edit =
            CompanyBasicInformationEdit.of(
                rawIndustryCodes = listOf(" 4991 ", "4989"),
                rawPrimaryIndustryCode = "4989 ",
                rawAddress = CompanyBasicInformationAddress(" 04524 ", " 서울특별시 중구 세종대로 110 ", "  "),
                openingDate = TODAY,
                today = TODAY,
            )

        assertThat(edit.industryCodes).containsExactly("4991", "4989")
        assertThat(edit.primaryIndustryCode).isEqualTo("4989")
        assertThat(edit.address).isEqualTo(CompanyBasicInformationAddress("04524", "서울특별시 중구 세종대로 110", null))
        assertThat(edit.openingDate).isEqualTo(TODAY)
        assertThat(edit.toString()).doesNotContain("세종대로", "4989")
    }

    @Test
    fun `주소 세 값이 모두 비거나 주소가 null이면 주소 없음이다`() {
        assertThat(edit(address = CompanyBasicInformationAddress(" ", null, "")).address).isNull()
        assertThat(edit(address = null).address).isNull()
        assertThat(edit(openingDate = null).openingDate).isNull()
    }

    @Test
    fun `업종이 없거나 100개 초과·빈 코드·중복·대표 누락이면 거절한다`() {
        val invalid =
            listOf(
                { edit(codes = emptyList(), primary = "4989") },
                { edit(codes = listOf("4989", " "), primary = "4989") },
                { edit(codes = listOf("4989", " 4989"), primary = "4989") },
                { edit(codes = listOf("4989"), primary = "4991") },
                { edit(codes = listOf("1".repeat(21)), primary = "1".repeat(21)) },
                { edit(codes = (1..101).map { "C$it" }, primary = "C1") },
            )

        invalid.forEach { assertThrows<IllegalArgumentException> { it() } }
    }

    @Test
    fun `기본 주소 없이 다른 주소 값만 있거나 길이를 넘으면 거절한다`() {
        val invalid =
            listOf(
                CompanyBasicInformationAddress("04524", null, "101호"),
                CompanyBasicInformationAddress("1".repeat(11), "서울", null),
                CompanyBasicInformationAddress(null, "가".repeat(501), null),
                CompanyBasicInformationAddress(null, "서울", "가".repeat(501)),
            )

        invalid.forEach { address ->
            val error = assertThrows<IllegalArgumentException> { edit(address = address) }
            assertThat(error.message).doesNotContain("101호")
        }
        assertThat(edit(address = CompanyBasicInformationAddress("1".repeat(10), "가".repeat(500), "나".repeat(500))).address)
            .isNotNull
    }

    @Test
    fun `개업일은 1900년 1월 1일부터 오늘까지만 허용한다`() {
        assertThat(edit(openingDate = LocalDate.of(1900, 1, 1)).openingDate).isEqualTo(LocalDate.of(1900, 1, 1))
        assertThrows<IllegalArgumentException> { edit(openingDate = LocalDate.of(1899, 12, 31)) }
        assertThrows<IllegalArgumentException> { edit(openingDate = TODAY.plusDays(1)) }
    }

    private fun edit(
        codes: List<String> = listOf("4989"),
        primary: String = "4989",
        address: CompanyBasicInformationAddress? = CompanyBasicInformationAddress(null, "서울", null),
        openingDate: LocalDate? = LocalDate.of(2009, 2, 15),
    ) = CompanyBasicInformationEdit.of(codes, primary, address, openingDate, TODAY)

    private companion object {
        val TODAY: LocalDate = LocalDate.of(2026, 12, 4)
    }
}
