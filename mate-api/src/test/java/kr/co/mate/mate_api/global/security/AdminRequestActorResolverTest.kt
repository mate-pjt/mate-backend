package kr.co.mate.mate_api.global.security

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.security.authentication.TestingAuthenticationToken

class AdminRequestActorResolverTest {
    @DisplayName("현재 내부 token은 principal만 보존하고 PlatformOperator ID는 제공하지 않는다")
    @Test
    fun resolve_internalToken_preservesPrincipalWithoutOperatorId() {
        val resolver = InternalAdminRequestActorResolver()

        val actor = resolver.resolve(TestingAuthenticationToken("internal-api", "N/A"))

        assertThat(actor.principal).isEqualTo("internal-api")
        assertThat(actor.operatorId).isNull()
    }
}
