package kr.co.mate.mate_api.global.config.properties

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration
import java.util.Base64

/** Access JWT 발급과 계획된 key 회전에 사용할 issuer·audience·현재/직전 HS256 key를 검증해 보관한다. */
@ConfigurationProperties(prefix = "mate.jwt")
class JwtProperties(
    val issuer: String,
    val audience: String,
    val accessTokenValidity: Duration,
    val currentKey: JwtKeyProperties,
    val previousKey: JwtKeyProperties? = null,
) {
    private val currentMaterial = currentKey.toMaterial("current")
    private val previousMaterial = previousKey?.toMaterial("previous")

    init {
        require(issuer.isNotBlank()) { "JWT issuer는 필수입니다." }
        require(audience.isNotBlank()) { "JWT audience는 필수입니다." }
        require(accessTokenValidity.compareTo(Duration.ofMinutes(30)) == 0) { "Access JWT 유효기간은 30분이어야 합니다." }
        previousMaterial?.let { previous ->
            require(currentMaterial.id != previous.id) { "JWT current/previous key ID는 달라야 합니다." }
            require(!currentMaterial.key.contentEquals(previous.key)) { "JWT current/previous key material은 달라야 합니다." }
        }
    }

    /** JWT issuer가 사용할 현재 signing key ID와 복제된 key material을 반환한다. */
    fun currentSigningKey(): JwtKeyMaterial = currentMaterial.copy()

    /** key 회전 검증기가 사용할 직전 verify-only key material을 선택적으로 반환한다. */
    fun previousVerificationKey(): JwtKeyMaterial? = previousMaterial?.copy()

    /** 설정 출력에 signing key 원문이 포함되지 않게 한다. */
    override fun toString(): String = "JwtProperties(issuer=$issuer, audience=$audience, keys=[REDACTED])"
}

/** JWT key ID와 Base64 key가 함께 존재하는지 시작 시점에 검증하기 위한 설정 묶음이다. */
class JwtKeyProperties(
    val id: String?,
    val base64Key: String?,
) {
    /** ID와 key가 모두 존재하는 256비트 이상 HS256 key material로 변환한다. */
    fun toMaterial(name: String): JwtKeyMaterial {
        require(!id.isNullOrBlank() && !base64Key.isNullOrBlank()) { "$name JWT key ID와 Base64 key는 함께 필요합니다." }
        val decoded =
            runCatching { Base64.getDecoder().decode(base64Key) }
                .getOrElse { throw IllegalArgumentException("$name JWT key는 올바른 Base64여야 합니다.", it) }
        require(decoded.size >= 32) { "$name JWT key는 Base64 decode 후 32바이트 이상이어야 합니다." }
        return JwtKeyMaterial(id, decoded)
    }

    /** 설정 출력에 key ID나 원문 key가 불필요하게 노출되지 않게 한다. */
    override fun toString(): String = "JwtKeyProperties([REDACTED])"
}

/** JWT 서명·검증 adapter에 key 배열 복사본을 전달해 설정 내부 배열 변경을 막는다. */
class JwtKeyMaterial(
    val id: String,
    key: ByteArray,
) {
    val key: ByteArray = key.clone()

    /** 호출자가 변경할 수 없는 새 key material 복사본을 만든다. */
    fun copy(): JwtKeyMaterial = JwtKeyMaterial(id, key)

    /** key material이 문자열 출력으로 노출되지 않게 한다. */
    override fun toString(): String = "JwtKeyMaterial(id=$id, key=[REDACTED])"
}
