package kr.co.mate.mate_api.adapter.out.security.adminaccount

import kr.co.mate.mate_api.application.port.out.adminaccount.AdminPasswordHasherPort
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.stereotype.Component
import java.nio.charset.StandardCharsets
import java.security.SecureRandom

/** 기존 BCrypt [PasswordEncoder] bean으로 관리자 비밀번호를 해시하고, [SecureRandom]으로 임시 비밀번호를 만든다. */
@Component
class BCryptAdminPasswordHasherAdapter(
    private val encoder: PasswordEncoder,
    private val secureRandom: SecureRandom,
) : AdminPasswordHasherPort {
    /** 없는 계정과 비교할 가짜 해시. 기동 때 한 번 만든다. */
    private val nothingHash: String = requireNotNull(encoder.encode(generateTemporary()))

    override fun generateTemporary(): String =
        String(
            CharArray(TEMPORARY_LENGTH) {
                TEMPORARY_ALPHABET[secureRandom.nextInt(TEMPORARY_ALPHABET.length)]
            },
        )

    override fun hash(rawPassword: String): String {
        require(fitsBCrypt(rawPassword)) { "BCrypt는 72바이트까지만 해시할 수 있습니다." }
        return requireNotNull(encoder.encode(rawPassword))
    }

    override fun matches(
        rawPassword: String,
        passwordHash: String,
    ): Boolean {
        // 72바이트를 넘는 값은 저장될 수 없으므로 맞을 수 없다. 비교 시간만 맞추고 거절한다.
        if (!fitsBCrypt(rawPassword)) return matchesNothing(rawPassword)
        return encoder.matches(rawPassword, passwordHash)
    }

    override fun matchesNothing(rawPassword: String): Boolean {
        encoder.matches(if (fitsBCrypt(rawPassword)) rawPassword else "", nothingHash)
        return false
    }

    // UTF-8에서 글자 하나는 1바이트 이상이므로 글자 수가 넘으면 바이트로 바꾸지 않고 거절한다.
    private fun fitsBCrypt(rawPassword: String): Boolean =
        rawPassword.length <= BCRYPT_MAX_BYTES && rawPassword.toByteArray(StandardCharsets.UTF_8).size <= BCRYPT_MAX_BYTES

    private companion object {
        const val TEMPORARY_LENGTH = 16
        const val BCRYPT_MAX_BYTES = 72
        const val TEMPORARY_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789"
    }
}
