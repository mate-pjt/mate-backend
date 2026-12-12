package kr.co.mate.mate_api.domain.companyprofile

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

class CompanyRepresentativeNameTest {
    @Test
    @DisplayName("세 글자 이상이면 처음과 끝만 남기고 가운데를 가린다")
    fun maskCompanyRepresentativeName_longName_masksMiddle() {
        assertThat(maskCompanyRepresentativeName(" 김동찬 ")).isEqualTo("김*찬")
        assertThat(maskCompanyRepresentativeName("남궁동찬")).isEqualTo("남**찬")
        assertThat(maskCompanyRepresentativeName("𠮷동찬")).isEqualTo("𠮷*찬")
    }

    @Test
    @DisplayName("공백을 제외하고 두 글자 이하면 이름 전체를 가린다")
    fun maskCompanyRepresentativeName_shortName_masksEveryLetter() {
        assertThat(maskCompanyRepresentativeName("김")).isEqualTo("*")
        assertThat(maskCompanyRepresentativeName("김찬")).isEqualTo("**")
        assertThat(maskCompanyRepresentativeName("김 찬")).isEqualTo("**")
    }

    @Test
    @DisplayName("이름이 없거나 공백뿐이면 null을 반환한다")
    fun maskCompanyRepresentativeName_missingName_returnsNull() {
        assertThat(maskCompanyRepresentativeName(null)).isNull()
        assertThat(maskCompanyRepresentativeName(" \t ")).isNull()
    }
}
