package kr.co.mate.mate_api.application.port.input.testfixture

/** 테스트 사업자번호로 만든 회사와 가짜 증명서로 올린 서류를 지워 처음부터 다시 시험할 수 있게 하는 입력 경계다. */
fun interface ResetTestFixtureCompaniesUseCase {
    /**
     * 모든 테스트 회사 시나리오의 저장 데이터를 지운다. 계정과 테스트 번호가 아닌 회사는 건드리지 않는다.
     * 여러 번 불러도 결과가 같고, 지울 것이 없으면 0건을 돌려준다.
     *
     * @return 지운 회사 수와 테이블별 삭제 건수
     */
    fun reset(): TestFixtureCompanyResetResult
}

/**
 * 테스트 회사 초기화 결과다.
 *
 * @property deletedCompanyCount 지운 회사 수
 * @property deletedRowCount 모든 테이블에서 지운 행 수의 합
 * @property deletedRowsByTable 테이블 이름 순서의 테이블별 삭제 건수. 지운 행이 없는 테이블은 빠진다.
 */
data class TestFixtureCompanyResetResult(
    val deletedCompanyCount: Int,
    val deletedRowCount: Int,
    val deletedRowsByTable: List<TestFixtureDeletedRows>,
)

/** 한 테이블에서 지운 행 수다. */
data class TestFixtureDeletedRows(
    val table: String,
    val count: Int,
)
