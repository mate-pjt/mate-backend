package kr.co.mate.mate_api.application.service.testfixture

import kr.co.mate.mate_api.application.port.input.testfixture.ResetTestFixtureCompaniesUseCase
import kr.co.mate.mate_api.application.port.input.testfixture.TestFixtureCompanyResetResult
import kr.co.mate.mate_api.application.port.input.testfixture.TestFixtureDeletedRows
import kr.co.mate.mate_api.application.port.out.testfixture.TestFixtureCompanyResetCommand
import kr.co.mate.mate_api.application.port.out.testfixture.TestFixtureCompanyResetPort
import kr.co.mate.mate_api.domain.testfixture.TestFixtureCertificateCatalog
import kr.co.mate.mate_api.domain.testfixture.TestFixtureCompanyCatalog
import kr.co.mate.mate_api.global.config.TestFixtureEnabled
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 코드에 고정된 테스트 사업자번호와 가짜 증명서 해시를 기준으로 저장 데이터를 한 트랜잭션에서 지운다.
 *
 * 테스트 번호는 국세청이 발급하지 않는 세무서 코드 000으로 시작하므로 실제 회사와 겹치지 않는다.
 * 올린 파일은 저장소(S3)에 남지만, 서류 행이 지워져 화면이나 API에서는 다시 보이지 않는다.
 */
@Service
@TestFixtureEnabled
class TestFixtureCompanyResetService(
    private val resetPort: TestFixtureCompanyResetPort,
) : ResetTestFixtureCompaniesUseCase {
    @Transactional
    override fun reset(): TestFixtureCompanyResetResult {
        val outcome =
            resetPort.deleteAll(
                TestFixtureCompanyResetCommand(
                    businessNumbers = TestFixtureCompanyCatalog.companies.mapTo(linkedSetOf()) { it.businessNumber },
                    certificateSha256s = TestFixtureCertificateCatalog.certificates.mapTo(linkedSetOf()) { it.sha256 },
                ),
            )
        val rows = outcome.deletedRowsByTable
        return TestFixtureCompanyResetResult(
            deletedCompanyCount = rows[COMPANIES_TABLE] ?: 0,
            deletedRowCount = rows.values.sum(),
            deletedRowsByTable = rows.toSortedMap().map { (table, count) -> TestFixtureDeletedRows(table, count) },
        )
    }

    private companion object {
        const val COMPANIES_TABLE = "companies"
    }
}
