package kr.co.mate.mate_api.domain.auth.vo

import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.LocalDate

class SocialSignupProfileTest {
    @Test
    fun `name trims one to fifty characters and rejects blank control or overlength values`() {
        assertThat(SocialSignupProfile.of(" ${"가".repeat(50)} ", null, null, TODAY).name).hasSize(50)
        listOf("   ", "가\n나", "가".repeat(51)).forEach { invalid ->
            assertThatThrownBy { SocialSignupProfile.of(invalid, null, null, TODAY) }
                .isInstanceOfSatisfying(MateException::class.java) {
                    assertThat(it.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
                }
        }
    }

    @Test
    fun `future birth date is rejected`() {
        assertThatThrownBy { SocialSignupProfile.of("가입자", TODAY.plusDays(1), null, TODAY) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
            }
    }

    private companion object {
        val TODAY: LocalDate = LocalDate.of(2026, 8, 24)
    }
}
