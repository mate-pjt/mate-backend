package kr.co.mate.mate_api.domain.appversion

import kr.co.mate.mate_api.global.exception.AppVersionErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

class AppVersionTest {
    @ParameterizedTest
    @ValueSource(strings = ["", " 1.2.0", "1.2.0 ", "v1.2.0", "1.2.0.0", "1..2", "1.2.", "1.-2", "1.2.0-beta", "1234567890"])
    fun `숫자 1~3마디가 아닌 버전은 형식 오류다`(value: String) {
        assertThatThrownBy { AppVersion.parse(value) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(AppVersionErrorCode.INVALID_VERSION_FORMAT)
            }
    }

    @Test
    fun `마디별 숫자로 비교하고 빠진 마디는 0으로 본다`() {
        assertThat(AppVersion.parse("1.10.0")).isGreaterThan(AppVersion.parse("1.9.9"))
        assertThat(AppVersion.parse("2")).isGreaterThan(AppVersion.parse("1.99"))
        assertThat(AppVersion.parse("1.2")).isEqualByComparingTo(AppVersion.parse("1.2.0"))
        assertThat(AppVersion.parse("01.2.0").value).isEqualTo("01.2.0")
    }

    @Test
    fun `최소 지원 버전이 최신보다 높으면 거절하고 같거나 한쪽만 있으면 받는다`() {
        assertThatThrownBy { WebAppVersions.of("1.9.0", "1.10.0") }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(AppVersionErrorCode.MINIMUM_ABOVE_LATEST)
            }
        assertThat(WebAppVersions.of("1.2.0", "1.2").minimum?.value).isEqualTo("1.2")
        assertThat(WebAppVersions.of(null, "3.0.0").latest).isNull()
        assertThat(WebAppVersions.of("1.0.0", null).minimum).isNull()
    }
}
