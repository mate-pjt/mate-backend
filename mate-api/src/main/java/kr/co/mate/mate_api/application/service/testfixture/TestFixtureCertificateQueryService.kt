package kr.co.mate.mate_api.application.service.testfixture

import kr.co.mate.mate_api.application.port.input.testfixture.GetTestFixtureCertificateFileUseCase
import kr.co.mate.mate_api.application.port.input.testfixture.ListTestFixtureCertificatesUseCase
import kr.co.mate.mate_api.application.port.input.testfixture.TestFixtureCertificateFileResult
import kr.co.mate.mate_api.application.port.input.testfixture.TestFixtureCertificateResult
import kr.co.mate.mate_api.domain.testfixture.TestFixtureCertificateCatalog
import kr.co.mate.mate_api.domain.testfixture.TestFixtureCertificateOcr
import kr.co.mate.mate_api.global.config.TestFixtureEnabled
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service

/** 코드에 고정된 가짜 증명서 목록과 PDF를 돌려준다. DB나 외부 기관을 조회하지 않는다. */
@Service
@TestFixtureEnabled
class TestFixtureCertificateQueryService :
    ListTestFixtureCertificatesUseCase,
    GetTestFixtureCertificateFileUseCase {
    override fun list(): List<TestFixtureCertificateResult> =
        TestFixtureCertificateCatalog.certificates.map {
            TestFixtureCertificateResult(
                certificateId = it.certificateId,
                title = it.title,
                expectedResult = it.expectedResult,
                businessNumber = it.businessNumber,
                ocrResult =
                    when (val ocr = it.ocr) {
                        is TestFixtureCertificateOcr.Succeeded -> "SUCCEEDED"
                        is TestFixtureCertificateOcr.Failed -> ocr.category
                    },
                fileName = it.fileName,
                sha256 = it.sha256,
            )
        }

    override fun get(certificateId: String): TestFixtureCertificateFileResult {
        val certificate =
            TestFixtureCertificateCatalog.findById(certificateId)
                ?: throw MateException(GlobalErrorCode.RESOURCE_NOT_FOUND, "테스트 증명서를 찾을 수 없습니다.")
        return TestFixtureCertificateFileResult(certificate.fileName, certificate.pdf.copyOf())
    }
}
