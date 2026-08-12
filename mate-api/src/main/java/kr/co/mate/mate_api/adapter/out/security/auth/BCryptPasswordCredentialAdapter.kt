package kr.co.mate.mate_api.adapter.out.security.auth

import kr.co.mate.mate_api.application.port.out.auth.PasswordCredentialPort
import kr.co.mate.mate_api.application.port.out.auth.result.AccountPasswordHash
import kr.co.mate.mate_api.domain.auth.vo.AccountPassword
import kr.co.mate.mate_api.domain.auth.vo.LoginPassword
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder
import org.springframework.stereotype.Component

/** 다른 인증 주체의 전역 PasswordEncoder와 분리된 cost 12 BCrypt Account credential adapter다. */
@Component
class BCryptPasswordCredentialAdapter : PasswordCredentialPort {
    private val encoder = BCryptPasswordEncoder(BCRYPT_COST)

    init {
        require(DUMMY_HASH.startsWith("\$2y\$$BCRYPT_COST\$")) { "로그인 dummy BCrypt hash는 cost 12여야 합니다." }
        require(encoder.matches(DUMMY_INPUT, DUMMY_HASH)) { "로그인 dummy BCrypt credential이 올바르지 않습니다." }
    }

    /** 매 호출마다 새 salt를 사용하는 cost 12 BCrypt hash를 생성한다. */
    override fun hash(password: AccountPassword): AccountPasswordHash =
        AccountPasswordHash(requireNotNull(encoder.encode(password.value)) { "BCrypt hash 생성 결과가 없습니다." })

    /** 정책을 만족하는 실제 credential에만 원문을 사용하고 나머지는 고정 dummy 입력으로 비교한다. */
    override fun matchesForLogin(
        password: LoginPassword,
        expectedHash: String?,
    ): Boolean {
        val useActualCredential = password.policySatisfied && expectedHash != null
        val presented = if (useActualCredential) password.value else DUMMY_INPUT
        val stored = if (useActualCredential) requireNotNull(expectedHash) else DUMMY_HASH
        return encoder.matches(presented, stored)
    }

    private companion object {
        const val BCRYPT_COST = 12
        const val DUMMY_INPUT = "MateDummy1!"
        const val DUMMY_HASH = "\$2y\$12\$AB7KUFTBmVGYtvVrjgfWd.a2PgQpPehgKc5AlL5N0h78Wzv5AGqMS"
    }
}
