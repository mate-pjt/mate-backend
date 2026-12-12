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
    @DisplayName("공백을 빼고 한 글자면 모두 가리고 두 글자면 첫 글자만 남긴다")
    fun maskCompanyRepresentativeName_shortName_masksLastLetter() {
        assertThat(maskCompanyRepresentativeName("김")).isEqualTo("*")
        assertThat(maskCompanyRepresentativeName("김찬")).isEqualTo("김*")
        assertThat(maskCompanyRepresentativeName("김 찬")).isEqualTo("김*")
        assertThat(maskCompanyRepresentativeName("𠮷찬")).isEqualTo("𠮷*")
    }

    @Test
    @DisplayName("이름이 없거나 공백뿐이면 null을 반환한다")
    fun maskCompanyRepresentativeName_missingName_returnsNull() {
        assertThat(maskCompanyRepresentativeName(null)).isNull()
        assertThat(maskCompanyRepresentativeName(" \t ")).isNull()
    }
}
