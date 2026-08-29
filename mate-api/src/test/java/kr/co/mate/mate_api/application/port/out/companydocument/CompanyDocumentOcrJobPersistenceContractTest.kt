package kr.co.mate.mate_api.application.port.out.companydocument

import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentOcrFailureCategory
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentOcrJobIdentity
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentStorageEncryption
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

class CompanyDocumentOcrJobPersistenceContractTest {
    @Test
    fun `성공 결과와 command 문자열은 세 정규화 값과 digest를 노출하지 않는다`() {
        val result = result()
        val command =
            CompleteCompanyDocumentOcrCommand(
                identity = IDENTITY,
                leaseOwner = UUID.randomUUID(),
                attemptCount = 1,
                resultId = UUID.randomUUID(),
                verificationJobId = UUID.randomUUID(),
                managedPromotionId = UUID.randomUUID(),
                result = result,
                managedObject =
                    ManagedCompanyDocumentObject(
                        CompanyDocumentStorageLocation("private-bucket", "managed/company-documents/2026/08/a/b"),
                        requireNotNull(CompanyDocumentStorageVersionId.from("managed-version")),
                        CompanyDocumentStorageEncryption.AES256,
                        EXTRACTED_AT,
                    ),
                completedAt = EXTRACTED_AT.plusSeconds(1),
            )

        listOf(result.toString(), command.toString()).forEach { rendered ->
            assertThat(rendered).doesNotContain(BUSINESS_NUMBER, REPRESENTATIVE_NAME, OPENING_DATE, ISSUE_DATE.toString(), RESULT_DIGEST)
        }
    }

    @Test
    fun `재시도 command는 실패한 시도에 대응하는 5초 10초 15초만 허용한다`() {
        ScheduleCompanyDocumentOcrRetryCommand(
            identity = IDENTITY,
            leaseOwner = UUID.randomUUID(),
            attemptCount = 2,
            failureCategory = CompanyDocumentOcrFailureCategory.ENGINE_UNAVAILABLE,
            failedAt = EXTRACTED_AT,
            nextAttemptAt = EXTRACTED_AT.plusSeconds(10),
        )

        assertThatThrownBy {
            ScheduleCompanyDocumentOcrRetryCommand(
                identity = IDENTITY,
                leaseOwner = UUID.randomUUID(),
                attemptCount = 2,
                failureCategory = CompanyDocumentOcrFailureCategory.ENGINE_UNAVAILABLE,
                failedAt = EXTRACTED_AT,
                nextAttemptAt = EXTRACTED_AT.plusSeconds(11),
            )
        }.isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `재시도 가능한 실패는 네 번째 시도에서만 최종 실패로 확정한다`() {
        assertThatThrownBy {
            FailCompanyDocumentOcrCommand(
                identity = IDENTITY,
                leaseOwner = UUID.randomUUID(),
                attemptCount = 3,
                failureCategory = CompanyDocumentOcrFailureCategory.PROCESSING_TIMEOUT,
                failedAt = EXTRACTED_AT,
            )
        }.isInstanceOf(IllegalArgumentException::class.java)

        FailCompanyDocumentOcrCommand(
            identity = IDENTITY,
            leaseOwner = UUID.randomUUID(),
            attemptCount = 4,
            failureCategory = CompanyDocumentOcrFailureCategory.PROCESSING_TIMEOUT,
            failedAt = EXTRACTED_AT,
        )
    }

    private fun result(): BusinessRegistrationOcrResult =
        BusinessRegistrationOcrResult(
            detectedDocumentKind = CompanyDocumentOcrDetectedDocumentKind.BUSINESS_REGISTRATION_CERTIFICATE,
            documentKindConfidence = BigDecimal("0.9900"),
            businessNumber = CompanyDocumentOcrExtractedField(BUSINESS_NUMBER, BigDecimal("0.9800")),
            companyName =
                CompanyDocumentOcrExtractedTextField(
                    COMPANY_NAME,
                    COMPANY_NAME,
                    BigDecimal("0.9750"),
                    CompanyDocumentOcrFieldProvenance.BUSINESS_REGISTRATION_CERTIFICATE_OCR,
                ),
            representativeName = CompanyDocumentOcrExtractedField(REPRESENTATIVE_NAME, BigDecimal("0.9700")),
            openingDate = CompanyDocumentOcrExtractedField(OPENING_DATE, BigDecimal("0.9600")),
            businessAddress =
                CompanyDocumentOcrExtractedTextField(
                    BUSINESS_ADDRESS,
                    BUSINESS_ADDRESS,
                    BigDecimal("0.9550"),
                    CompanyDocumentOcrFieldProvenance.BUSINESS_REGISTRATION_CERTIFICATE_OCR,
                ),
            issueDate = CompanyDocumentOcrExtractedDate(ISSUE_DATE, BigDecimal("0.9500")),
            detectedContentType = "application/pdf",
            pageCount = 1,
            engine = "paddleocr",
            engineVersion = "3.7.0",
            modelVersion = "PP-OCRv5-korean",
            durationMs = 7312,
            resultDigest = RESULT_DIGEST,
            extractedAt = EXTRACTED_AT,
        )

    private companion object {
        const val BUSINESS_NUMBER = "1000000009"
        const val COMPANY_NAME = "주식회사 테스트"
        const val REPRESENTATIVE_NAME = "테스트"
        const val OPENING_DATE = "20200101"
        const val BUSINESS_ADDRESS = "서울특별시 중구 세종대로 110"
        val ISSUE_DATE: LocalDate = LocalDate.of(2026, 8, 12)
        const val SHA256 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
        const val RESULT_DIGEST = "abcdef0123456789abcdef0123456789abcdef0123456789abcdef0123456789"
        val IDENTITY = CompanyDocumentOcrJobIdentity(UUID.randomUUID(), UUID.randomUUID(), SHA256)
        val EXTRACTED_AT: OffsetDateTime = OffsetDateTime.of(2026, 8, 13, 10, 0, 0, 0, ZoneOffset.UTC)
    }
}
