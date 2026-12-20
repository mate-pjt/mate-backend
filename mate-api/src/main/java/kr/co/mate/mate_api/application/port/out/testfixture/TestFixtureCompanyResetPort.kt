package kr.co.mate.mate_api.application.port.out.testfixture

/** 테스트 사업자번호·가짜 증명서로 만들어진 저장 데이터를 한 번에 지우는 저장 경계다. */
fun interface TestFixtureCompanyResetPort {
    /**
     * 테스트 번호의 회사·사업자 식별 정보와 가짜 증명서 서류, 그리고 그 데이터를 참조하는 모든 행을 지운다.
     *
     * 계정 자체는 지우지 않는다. 지운 뒤 같은 계정으로 같은 테스트 번호를 처음부터 다시 등록할 수 있다.
     * 지울 데이터가 없으면 아무것도 바꾸지 않고 빈 결과를 돌려준다.
     *
     * @param command 지울 기준이 되는 테스트 사업자번호와 가짜 증명서 파일 해시
     * @return 테이블별로 지운 행 수
     */
    fun deleteAll(command: TestFixtureCompanyResetCommand): TestFixtureCompanyResetOutcome
}

/**
 * 초기화 대상을 고르는 기준이다.
 *
 * @property businessNumbers 하이픈 없는 10자리 테스트 사업자번호. 이 번호의 회사·사업자 식별 정보가 지울 출발점이다.
 * @property certificateSha256s 가짜 증명서 PDF의 소문자 16진수 SHA-256. 이 파일을 올린 서류가 지울 출발점이다.
 */
class TestFixtureCompanyResetCommand(
    val businessNumbers: Set<String>,
    val certificateSha256s: Set<String>,
)

/**
 * 초기화로 지운 결과다.
 *
 * @property deletedRowsByTable 테이블 이름별로 지운 행 수. 지운 행이 없는 테이블은 들어 있지 않다.
 */
class TestFixtureCompanyResetOutcome(
    val deletedRowsByTable: Map<String, Int>,
)
