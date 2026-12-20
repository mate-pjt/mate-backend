package kr.co.mate.mate_api.domain.testfixture

/**
 * 테스트 서버에서 소셜 로그인 없이 세션을 받을 수 있는 계정이다. 이 목록 밖의 계정으로는 로그인할 수 없다.
 *
 * 메일 주소는 실제로 존재할 수 없는 `.invalid` 도메인이라 소셜 가입 계정과 겹치지 않는다.
 */
enum class TestFixtureAccount(
    val key: String,
    val email: String,
    val displayName: String,
) {
    T1("T1", "t1@mate-test-fixture.invalid", "테스트 계정 1"),
    T2("T2", "t2@mate-test-fixture.invalid", "테스트 계정 2"),
    T3("T3", "t3@mate-test-fixture.invalid", "테스트 계정 3"),
    ;

    companion object {
        /**
         * @param key 요청에 담긴 계정 키(T1·T2·T3)
         * @return 키가 같은 테스트 계정, 없으면 null
         */
        fun findByKey(key: String?): TestFixtureAccount? = entries.firstOrNull { it.key == key }
    }
}
