package kr.co.mate.mate_api.adapter.out.testfixture

import kr.co.mate.mate_api.adapter.out.ocr.companydocument.FastApiCompanyDocumentOcrClient
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrDateField
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrDetectedDocumentKind
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrExecutionCommand
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrExecutionIdentity
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrExecutionOutcome
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrExecutionPort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrFailureCategory
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrField
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrFieldProvenance
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrFields
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrTextField
import kr.co.mate.mate_api.domain.testfixture.TestFixtureCertificate
import kr.co.mate.mate_api.domain.testfixture.TestFixtureCertificateCatalog
import kr.co.mate.mate_api.domain.testfixture.TestFixtureCertificateOcr
import kr.co.mate.mate_api.global.config.TestFixtureEnabled
import org.springframework.context.annotation.Primary
import org.springframework.stereotype.Component
import java.math.BigDecimal
import java.security.MessageDigest
import java.time.Clock
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * 테스트 서버에서 가짜 사업자등록증명 PDF의 문자 판독만 정해 둔 결과로 바꾸는 adapter다.
 *
 * 올라온 파일의 SHA-256이 가짜 증명서 PDF와 같으면 Mate AI를 부르지 않고 증명서 시나리오의 결과를 돌려준다.
 * 다른 파일은 실제 Mate AI 판독 client에 그대로 넘긴다. 판독 뒤 발급일·사업자번호 확인과 국세청·나라장터 확인은
 * 실제 처리 흐름이 그대로 수행한다.
 */
@Primary
@Component
@TestFixtureEnabled
class TestFixtureCompanyDocumentOcrAdapter(
    private val delegate: FastApiCompanyDocumentOcrClient,
    private val clock: Clock,
) : CompanyDocumentOcrExecutionPort {
    override fun execute(command: CompanyDocumentOcrExecutionCommand): CompanyDocumentOcrExecutionOutcome {
        val certificate = TestFixtureCertificateCatalog.findBySha256(command.sha256) ?: return delegate.execute(command)
        val identity = CompanyDocumentOcrExecutionIdentity(command.ocrJobId, command.documentId, command.versionId, command.sha256)
        return when (val ocr = certificate.ocr) {
            is TestFixtureCertificateOcr.Succeeded -> succeeded(command, identity, certificate, ocr)
            is TestFixtureCertificateOcr.Failed ->
                CompanyDocumentOcrExecutionOutcome.Failed(identity, CompanyDocumentOcrFailureCategory.valueOf(ocr.category), ocr.retryable)
        }
    }

    /**
     * 사업자등록증명 여섯 필드를 모두 읽은 성공 결과를 만든다.
     *
     * 발급일은 판독하는 날(주입된 Clock의 날짜)에 시나리오의 날짜 차이를 더해, 언제 시험해도 같은 발급일 판정이 나오게 한다.
     * 가짜 증명서는 모두 PDF라 감지한 파일 형식은 PDF로 돌려준다. 다른 형식으로 선언해 올리면 실제와 같이 형식 불일치로 처리된다.
     */
    private fun succeeded(
        command: CompanyDocumentOcrExecutionCommand,
        identity: CompanyDocumentOcrExecutionIdentity,
        certificate: TestFixtureCertificate,
        ocr: TestFixtureCertificateOcr.Succeeded,
    ): CompanyDocumentOcrExecutionOutcome.Succeeded {
        val issueDate = LocalDate.now(clock).plusDays(ocr.issueDateOffsetDays)
        val openingDate = ocr.openingDate.format(DateTimeFormatter.BASIC_ISO_DATE)
        return CompanyDocumentOcrExecutionOutcome.Succeeded(
            identity = identity,
            detectedContentType = PDF_CONTENT_TYPE,
            pageCount = 1,
            engine = ENGINE,
            engineVersion = VERSION,
            modelVersion = VERSION,
            detectedDocumentKind = CompanyDocumentOcrDetectedDocumentKind.BUSINESS_REGISTRATION_CERTIFICATE,
            documentKindConfidence = CONFIDENCE,
            durationMs = 0,
            resultDigest = sha256Hex("${certificate.certificateId}|${certificate.businessNumber}|$openingDate|$issueDate"),
            fields =
                CompanyDocumentOcrFields(
                    businessNumber = CompanyDocumentOcrField(certificate.businessNumber, CONFIDENCE),
                    companyName = textField(ocr.companyName),
                    representativeName = CompanyDocumentOcrField(ocr.representativeName, CONFIDENCE),
                    openingDate = CompanyDocumentOcrField(openingDate, CONFIDENCE),
                    businessAddress = textField(ocr.businessAddress),
                    issueDate = CompanyDocumentOcrDateField(issueDate, CONFIDENCE),
                ),
        )
    }

    /** 가짜 증명서의 값은 이미 공백이 정리된 문구라 원문과 비교용 정규화값이 같다. */
    private fun textField(value: String): CompanyDocumentOcrTextField =
        CompanyDocumentOcrTextField(value, value, CONFIDENCE, CompanyDocumentOcrFieldProvenance.BUSINESS_REGISTRATION_CERTIFICATE_OCR)

    private fun sha256Hex(value: String): String =
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray()).joinToString("") { "%02x".format(it) }

    private companion object {
        /** 판독 결과 저장 기록에서 가짜 판독임을 알아볼 수 있는 엔진 이름 */
        const val ENGINE = "mate-test-fixture"
        const val PDF_CONTENT_TYPE = "application/pdf"
        const val VERSION = "1"
        val CONFIDENCE: BigDecimal = BigDecimal("0.99")
    }
}
