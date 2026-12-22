package kr.co.mate.mate_api.application.port.out.testfixture

/** 테스트 계정 행을 찾는 출력 경계다. */
fun interface TestFixtureAccountPort {
    /**
     * 같은 메일의 테스트 계정 생성을 트랜잭션 끝까지 직렬화한 뒤 지워지지 않은 계정을 찾는다.
     *
     * @param email 테스트 계정 메일 주소
     * @return 가장 먼저 만든 계정 ID, 없으면 null
     */
    fun lockAndFindIdByEmail(email: String): Long?
}
