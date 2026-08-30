package kr.co.mate.mate_api.domain.companyprofile.proposal

import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileChangeAction
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.LocalDate

class CompanyProfileBasicInformationProposalPolicyTest {
    @Test
    fun `현재 공식값과 다른 normalized 증명서 필드만 결정적 순서로 계획한다`() {
        val changes =
            CompanyProfileBasicInformationProposalPolicy.plan(
                current =
                    CompanyProfileBasicInformationCurrent(
                        companyName = "기존 회사",
                        representativeName = "동일 대표",
                        openingDate = null,
                        fullAddress = "서울  중구   세종대로 100",
                    ),
                certificate =
                    CompanyProfileBasicInformationCertificate(
                        companyName = "새 회사",
                        representativeName = "동일 대표",
                        openingDate = LocalDate.of(2021, 2, 3),
                        fullAddress = " 서울 중구 세종대로 110 ",
                    ),
            )

        assertThat(changes)
            .containsExactly(
                CompanyProfileBasicInformationProposalChange(
                    CompanyProfileBasicInformationField.COMPANY_NAME,
                    CompanyProfileChangeAction.UPDATE,
                    "기존 회사",
                    "새 회사",
                ),
                CompanyProfileBasicInformationProposalChange(
                    CompanyProfileBasicInformationField.OPENING_DATE,
                    CompanyProfileChangeAction.ADD,
                    null,
                    "2021-02-03",
                ),
                CompanyProfileBasicInformationProposalChange(
                    CompanyProfileBasicInformationField.BASE_ADDRESS,
                    CompanyProfileChangeAction.UPDATE,
                    "서울 중구 세종대로 100",
                    "서울 중구 세종대로 110",
                ),
            )
    }

    @Test
    fun `주소 공백만 다르고 나머지 normalized 값이 같으면 변경이 없다`() {
        val changes =
            CompanyProfileBasicInformationProposalPolicy.plan(
                current =
                    CompanyProfileBasicInformationCurrent(
                        companyName = "동일 회사",
                        representativeName = "동일 대표",
                        openingDate = LocalDate.of(2020, 1, 2),
                        fullAddress = "서울 중구 세종대로 110",
                    ),
                certificate =
                    CompanyProfileBasicInformationCertificate(
                        companyName = "동일 회사",
                        representativeName = "동일 대표",
                        openingDate = LocalDate.of(2020, 1, 2),
                        fullAddress = " 서울  중구 세종대로  110 ",
                    ),
            )

        assertThat(changes).isEmpty()
    }
}
