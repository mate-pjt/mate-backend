package kr.co.mate.mate_api.application.port.out.adminaccount

/** 관리자 비밀번호를 만들고, 해시하고, 해시와 비교한다. 원문은 어디에도 남기지 않는다. */
interface AdminPasswordHasherPort {
    /**
     * 추측하기 어려운 임시 비밀번호를 만든다.
     * @return 헷갈리는 글자(0, O, 1, l, I)를 뺀 영문 대소문자·숫자 16자
     */
    fun generateTemporary(): String

    /**
     * 비밀번호를 저장용 해시로 바꾼다.
     * @param rawPassword UTF-8 72바이트 이하의 원문
     * @return 같은 원문이어도 매번 다른 해시
     */
    fun hash(rawPassword: String): String

    /**
     * 원문이 저장된 해시와 맞는지 본다.
     * @param rawPassword 사용자가 입력한 원문. 72바이트를 넘으면 항상 false다
     * @param passwordHash 저장된 해시
     * @return 맞으면 true
     */
    fun matches(
        rawPassword: String,
        passwordHash: String,
    ): Boolean

    /**
     * 비교할 해시가 없을 때도 비교 한 번만큼 시간을 쓴다. 응답 시간으로 계정이 있는지 알 수 없게 하려고 쓴다.
     * @param rawPassword 사용자가 입력한 원문
     * @return 항상 false
     */
    fun matchesNothing(rawPassword: String): Boolean
}
