package kr.co.mate.mate_api.domain.adminauth

import java.nio.charset.StandardCharsets

/** 관리자가 직접 정하는 비밀번호가 어긴 규칙이다. message는 화면에 그대로 보여 줄 수 있는 문장이다. */
enum class AdminPasswordRule(
    val message: String,
) {
    TOO_SHORT("12자 이상이어야 합니다."),
    TOO_LONG("64자 이하여야 합니다."),
    TOO_MANY_BYTES("너무 깁니다. 한글은 24자 정도까지 쓸 수 있습니다."),
    SURROUNDING_SPACE("앞뒤에 공백을 둘 수 없습니다."),
    CONTAINS_LOGIN_ID("로그인 아이디(이메일)를 포함할 수 없습니다."),
    SAME_AS_CURRENT("지금 비밀번호와 달라야 합니다."),
}

/**
 * 관리자 비밀번호 규칙(2026-12-06 사용자 결정): 12~64자, UTF-8 72바이트 이하, 대문자·특수문자 강제 없음,
 * 앞뒤 공백 금지, 로그인 아이디 포함 금지, 지금 비밀번호와 같으면 금지. 72바이트는 BCrypt가 다룰 수 있는 한계다.
 */
object AdminPasswordPolicy {
    private const val MIN_LENGTH = 12
    private const val MAX_LENGTH = 64
    private const val MAX_BYTES = 72

    /** 이보다 짧은 이메일 앞부분은 흔한 글자 조합과 겹쳐 포함 검사에서 뺀다. */
    private const val MIN_LOCAL_PART_LENGTH = 3

    /**
     * 새 비밀번호가 어긴 첫 규칙을 찾는다.
     * @param newPassword 관리자가 입력한 새 비밀번호 원문
     * @param loginId 정규화한 로그인 이메일
     * @param currentPassword 지금 비밀번호(임시 비밀번호 포함) 원문
     * @return 어긴 규칙. 모두 지켰으면 null
     */
    fun violation(
        newPassword: String,
        loginId: String,
        currentPassword: String,
    ): AdminPasswordRule? {
        val length = newPassword.codePointCount(0, newPassword.length)
        val lowered = newPassword.lowercase()
        val localPart = loginId.substringBefore('@')
        return when {
            length < MIN_LENGTH -> AdminPasswordRule.TOO_SHORT
            length > MAX_LENGTH -> AdminPasswordRule.TOO_LONG
            newPassword.toByteArray(StandardCharsets.UTF_8).size > MAX_BYTES -> AdminPasswordRule.TOO_MANY_BYTES
            newPassword != newPassword.trim() -> AdminPasswordRule.SURROUNDING_SPACE
            lowered.contains(loginId) || (localPart.length >= MIN_LOCAL_PART_LENGTH && lowered.contains(localPart)) ->
                AdminPasswordRule.CONTAINS_LOGIN_ID
            newPassword == currentPassword -> AdminPasswordRule.SAME_AS_CURRENT
            else -> null
        }
    }
}
