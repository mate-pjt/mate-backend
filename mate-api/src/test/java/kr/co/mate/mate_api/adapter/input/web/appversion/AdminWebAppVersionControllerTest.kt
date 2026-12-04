package kr.co.mate.mate_api.adapter.input.web.appversion

import kr.co.mate.mate_api.application.port.input.appversion.WebAppVersionUseCase
import kr.co.mate.mate_api.global.config.properties.InternalApiProperties
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatCode
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock

class AdminWebAppVersionControllerTest {
    private val useCase = mock(WebAppVersionUseCase::class.java)

    @Test
    fun `내부 관리자 토큰이 설정되지 않으면 버전 변경 요청을 401로 막는다`() {
        val controller = AdminWebAppVersionController(useCase, InternalApiProperties(ingestionToken = " "))

        assertThatThrownBy { controller.requireConfiguredAuthentication() }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(GlobalErrorCode.UNAUTHORIZED)
            }
    }

    @Test
    fun `내부 관리자 토큰이 설정돼 있으면 통과시킨다`() {
        val controller = AdminWebAppVersionController(useCase, InternalApiProperties(ingestionToken = "configured"))

        assertThatCode { controller.requireConfiguredAuthentication() }.doesNotThrowAnyException()
    }
}
