package kr.co.mate.mate_api.adapter.out.testfixture

import kr.co.mate.mate_api.adapter.out.ocr.companydocument.FastApiCompanyDocumentOcrClient
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrDetectedDocumentKind
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrExecutionCommand
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrExecutionIdentity
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrExecutionOutcome
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrFailureCategory
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentType
import kr.co.mate.mate_api.domain.testfixture.TestFixtureCertificateCatalog
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

class TestFixtureCompanyDocumentOcrAdapterTest {
    private val delegate = mock(FastApiCompanyDocumentOcrClient::class.java)
    private val adapter = TestFixtureCompanyDocumentOcrAdapter(delegate, CLOCK)

    @Test
    fun `가짜 증명서 파일이면 여섯 필드를 읽은 성공 결과를 같은 작업 식별자로 돌려준다`() {
        val command = command(TestFixtureCertificateCatalog.findById("C01")!!.sha256)

        val outcome = adapter.execute(command) as CompanyDocumentOcrExecutionOutcome.Succeeded

        assertThat(outcome.identity.ocrJobId).isEqualTo(command.ocrJobId)
        assertThat(outcome.identity.versionId).isEqualTo(command.versionId)
        assertThat(outcome.detectedContentType).isEqualTo("application/pdf")
        assertThat(outcome.detectedDocumentKind).isEqualTo(CompanyDocumentOcrDetectedDocumentKind.BUSINESS_REGISTRATION_CERTIFICATE)
        assertThat(outcome.resultDigest).matches("^[0-9a-f]{64}$")
        assertThat(outcome.fields.businessNumber.value).isEqualTo("0000000015")
        assertThat(outcome.fields.representativeName.value).isEqualTo("김테스트")
        assertThat(outcome.fields.openingDate.value).isEqualTo("20150302")
        assertThat(outcome.fields.companyName.normalizedValue).isEqualTo("테스트건설A 주식회사")
        assertThat(outcome.fields.issueDate.value).isEqualTo(TODAY)
        verifyNoInteractions(delegate)
    }

    @Test
    fun `발급일 시나리오는 판독한 날을 기준으로 날짜 차이를 더한다`() {
        val expired = adapter.execute(command(TestFixtureCertificateCatalog.findById("C11")!!.sha256))
        val future = adapter.execute(command(TestFixtureCertificateCatalog.findById("C12")!!.sha256))

        assertThat((expired as CompanyDocumentOcrExecutionOutcome.Succeeded).fields.issueDate.value).isEqualTo(TODAY.minusDays(31))
        assertThat((future as CompanyDocumentOcrExecutionOutcome.Succeeded).fields.issueDate.value).isEqualTo(TODAY.plusDays(1))
    }

    @Test
    fun `판독 실패 시나리오는 정해 둔 실패 분류와 재시도 여부를 돌려준다`() {
        val mismatch = adapter.execute(command(TestFixtureCertificateCatalog.findById("C13")!!.sha256))
        val engine = adapter.execute(command(TestFixtureCertificateCatalog.findById("C15")!!.sha256))

        assertThat(mismatch).isEqualTo(
            CompanyDocumentOcrExecutionOutcome.Failed(
                (mismatch as CompanyDocumentOcrExecutionOutcome.Failed).identity,
                CompanyDocumentOcrFailureCategory.DOCUMENT_TYPE_MISMATCH,
                false,
            ),
        )
        val engineFailure = engine as CompanyDocumentOcrExecutionOutcome.Failed
        assertThat(engineFailure.category).isEqualTo(CompanyDocumentOcrFailureCategory.ENGINE_UNAVAILABLE)
        assertThat(engineFailure.retryable).isTrue()
    }

    @Test
    fun `가짜 증명서를 다른 형식으로 선언해 올려도 감지한 파일 형식은 PDF다`() {
        val command = command(TestFixtureCertificateCatalog.findById("C01")!!.sha256, contentType = "image/png")

        val outcome = adapter.execute(command) as CompanyDocumentOcrExecutionOutcome.Succeeded

        assertThat(outcome.detectedContentType).isEqualTo("application/pdf")
    }

    @Test
    fun `가짜 증명서가 아닌 파일은 실제 판독 client에 그대로 맡긴다`() {
        val command = command("a".repeat(64))
        val real =
            CompanyDocumentOcrExecutionOutcome.Failed(
                CompanyDocumentOcrExecutionIdentity(command.ocrJobId, command.documentId, command.versionId, command.sha256),
                CompanyDocumentOcrFailureCategory.UNREADABLE,
                false,
            )
        `when`(delegate.execute(command)).thenReturn(real)

        assertThat(adapter.execute(command)).isSameAs(real)
        verify(delegate).execute(command)
    }

    private fun command(
        sha256: String,
        contentType: String = "application/pdf",
    ) = CompanyDocumentOcrExecutionCommand(
        ocrJobId = UUID.randomUUID(),
        documentId = UUID.randomUUID(),
        versionId = UUID.randomUUID(),
        attempt = 1,
        documentType = CompanyDocumentType.entries.first(),
        downloadUrl = "https://storage.example.invalid/object",
        sha256 = sha256,
        contentType = contentType,
    )

    private companion object {
        val CLOCK: Clock = Clock.fixed(Instant.parse("2026-12-20T16:00:00Z"), ZoneId.of("Asia/Seoul"))
        val TODAY: LocalDate = LocalDate.of(2026, 12, 21)
    }
}
