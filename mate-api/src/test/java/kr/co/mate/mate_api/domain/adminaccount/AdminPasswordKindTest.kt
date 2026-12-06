package kr.co.mate.mate_api.domain.adminaccount

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class AdminPasswordKindTest {
    @Test
    fun `저장 값은 DB 제약 chk_admin_account_credentials_kind가 허용하는 두 값과 같다`() {
        assertThat(AdminPasswordKind.entries.map { it.name })
            .containsExactly("TEMPORARY", "PERMANENT")
    }
}
