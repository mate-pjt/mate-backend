package kr.co.mate.mate_api.application.service.companydocument

import kr.co.mate.mate_api.application.port.out.companydocument.ClaimCompanyDocumentOcrJobCommand
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentManagedPromotionPersistencePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrCompletionOutcome
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrDateField
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrDetectedDocumentKind
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrDownloadPresignCommand
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrDownloadTicket
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrExecutionIdentity
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrExecutionOutcome
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrExecutionPort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrFailureCategory
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrField
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrFieldProvenance
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrFields
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrJobClaim
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrJobPersistencePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrStoragePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrTextField
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentStorageLocation
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentStorageVersionId
import kr.co.mate.mate_api.application.port.out.companydocument.CompleteCompanyDocumentOcrCommand
import kr.co.mate.mate_api.application.port.out.companydocument.FailCompanyDocumentOcrCommand
import kr.co.mate.mate_api.application.port.out.companydocument.FailExhaustedCompanyDocumentOcrLeaseCommand
import kr.co.mate.mate_api.application.port.out.companydocument.ManagedCompanyDocumentObject
import kr.co.mate.mate_api.application.port.out.companydocument.PrepareCompanyDocumentManagedPromotionCommand
import kr.co.mate.mate_api.application.port.out.companydocument.PromoteCompanyDocumentObjectCommand
import kr.co.mate.mate_api.application.port.out.companydocument.RecordCopiedCompanyDocumentManagedPromotionCommand
import kr.co.mate.mate_api.application.port.out.companydocument.RequestCompanyDocumentPromotionReconciliationCommand
import kr.co.mate.mate_api.application.port.out.companydocument.ScheduleCompanyDocumentOcrRetryCommand
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentOcrJobIdentity
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentStorageEncryption
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentType
import kr.co.mate.mate_api.global.config.properties.CompanyDocumentOcrProperties
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.net.URI
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

class ProcessCompanyDocumentOcrServiceTest {
    @Test
    fun `OCR 성공은 managed 승격을 durable 기록한 뒤 결과 transaction에서 확정한다`() {
        val persistence = FakePersistence(claim())
        val promotion = FakePromotionPersistence()
        val storage = FakeStorage()
        val ocrResult = success()

        service(persistence, promotion, storage, ocrResult).processNext()

        assertThat(promotion.prepared).isNotNull()
        assertThat(promotion.copied?.managedObject?.storageVersionId).isEqualTo(MANAGED_VERSION)
        assertThat(persistence.success?.managedPromotionId).isEqualTo(promotion.prepared?.promotionId)
        assertThat(promotion.prepared?.targetLocation?.key).endsWith("/${promotion.prepared?.promotionId}")
        assertThat(
            persistence.success
                ?.result
                ?.businessNumber
                ?.normalizedValue,
        ).isEqualTo("1000000009")
        assertThat(promotion.reconciliation).isNull()
        assertThat(storage.promotions).isEqualTo(1)
        assertThat(ocrResult.fields.businessNumber.toString()).doesNotContain("1000000009")
        assertThat(ocrResult.fields.issueDate.toString())
            .isEqualTo("CompanyDocumentOcrDateField(confidence=0.9500, value=[REDACTED])")
            .doesNotContain(TODAY.toString())
    }

    @Test
    fun `오늘과 30일째 발급한 사업자등록증명은 영구 보관과 성공 저장으로 진행한다`() {
        listOf(TODAY, TODAY.minusDays(30)).forEach { issueDate ->
            val persistence = FakePersistence(claim())
            val promotion = FakePromotionPersistence()
            val storage = FakeStorage()

            service(persistence, promotion, storage, success(issueDate = issueDate)).processNext()

            assertThat(
                persistence.success
                    ?.result
                    ?.issueDate
                    ?.value,
            ).isEqualTo(issueDate)
            assertThat(promotion.prepared).isNotNull()
            assertThat(storage.promotions).isEqualTo(1)
        }
    }

    @Test
    fun `31일째와 미래 발급일은 영구 보관과 성공 저장 없이 재업로드 실패로 끝난다`() {
        listOf(
            TODAY.minusDays(31) to "ISSUE_DATE_EXPIRED",
            TODAY.plusDays(1) to "ISSUE_DATE_IN_FUTURE",
        ).forEach { (issueDate, expectedFailure) ->
            val persistence = FakePersistence(claim())
            val promotion = FakePromotionPersistence()
            val storage = FakeStorage()

            service(persistence, promotion, storage, success(issueDate = issueDate)).processNext()

            assertThat(persistence.failure?.failureCategory?.name).isEqualTo(expectedFailure)
            assertThat(persistence.failure?.failureCategory?.requiresReupload).isTrue()
            assertThat(persistence.success).isNull()
            assertThat(promotion.prepared).isNull()
            assertThat(storage.promotions).isZero()
        }
    }

    @Test
    fun `공식 사업자등록증명이 아닌 결과는 날짜와 무관하게 영구 보관 전에 거부한다`() {
        val persistence = FakePersistence(claim())
        val promotion = FakePromotionPersistence()
        val storage = FakeStorage()

        service(
            persistence,
            promotion,
            storage,
            success(documentKind = CompanyDocumentOcrDetectedDocumentKind.BUSINESS_REGISTRATION_CARD),
        ).processNext()

        assertThat(persistence.failure?.failureCategory?.name).isEqualTo("DOCUMENT_TYPE_MISMATCH")
        assertThat(promotion.prepared).isNull()
        assertThat(storage.promotions).isZero()
    }

    @Test
    fun `DB 성공 응답이 불명확하면 managed object를 삭제하지 않고 reconciliation만 앞당긴다`() {
        val persistence = FakePersistence(claim()).apply { completeThrows = true }
        val promotion = FakePromotionPersistence()
        val storage = FakeStorage()

        service(persistence, promotion, storage, success()).processNext()

        assertThat(promotion.reconciliation?.promotionId).isEqualTo(promotion.prepared?.promotionId)
        assertThat(storage.promotions).isEqualTo(1)
        assertThat(persistence.retry).isNotNull()
    }

    @Test
    fun `stale 성공 CAS는 managed 복사본을 즉시 지우지 않고 reconciliation 대상으로 남긴다`() {
        val persistence = FakePersistence(claim(), CompanyDocumentOcrCompletionOutcome.REJECTED)
        val promotion = FakePromotionPersistence()

        service(persistence, promotion, FakeStorage(), success()).processNext()

        assertThat(promotion.reconciliation?.promotionId).isEqualTo(promotion.prepared?.promotionId)
    }

    @Test
    fun `managed copy 호출이 불명확하면 PREPARED 원래 grace를 유지해 remote copy settle을 기다린다`() {
        val persistence = FakePersistence(claim())
        val promotion = FakePromotionPersistence()
        val storage = FakeStorage().apply { promotionThrows = true }

        service(persistence, promotion, storage, success()).processNext()

        assertThat(promotion.copied).isNull()
        assertThat(promotion.reconciliation).isNull()
        assertThat(promotion.prepared?.reconcileAfter).isEqualTo(NOW.plusSeconds(45).plusMinutes(1))
        assertThat(persistence.retry).isNotNull()
    }

    @Test
    fun `managed copy 완료 뒤 DB 기록 응답이 불명확하면 reconciliation을 즉시 앞당긴다`() {
        val persistence = FakePersistence(claim())
        val promotion = FakePromotionPersistence().apply { recordThrows = true }

        service(persistence, promotion, FakeStorage(), success()).processNext()

        assertThat(promotion.copied).isNotNull()
        assertThat(promotion.reconciliation?.promotionId).isEqualTo(promotion.prepared?.promotionId)
        assertThat(promotion.reconciliation?.requestedAt).isEqualTo(NOW)
        assertThat(persistence.retry).isNotNull()
    }

    @Test
    fun `managed copy 기록이 거절되면 성공을 확정하지 않고 reconciliation을 즉시 요청한다`() {
        val persistence = FakePersistence(claim())
        val promotion = FakePromotionPersistence().apply { recordResult = false }

        service(persistence, promotion, FakeStorage(), success()).processNext()

        assertThat(promotion.copied).isNotNull()
        assertThat(promotion.reconciliation?.promotionId).isEqualTo(promotion.prepared?.promotionId)
        assertThat(promotion.reconciliation?.requestedAt).isEqualTo(NOW)
        assertThat(persistence.success).isNull()
        assertThat(persistence.retry).isNotNull()
    }

    @Test
    fun `첫 일시 실패는 5초 뒤 재시도하고 managed 승격을 만들지 않는다`() {
        val persistence = FakePersistence(claim(attempt = 1))
        val promotion = FakePromotionPersistence()
        val failure =
            CompanyDocumentOcrExecutionOutcome.Failed(
                executionIdentity(),
                CompanyDocumentOcrFailureCategory.ENGINE_UNAVAILABLE,
                true,
            )

        service(persistence, promotion, FakeStorage(), failure).processNext()

        assertThat(persistence.retry?.nextAttemptAt).isEqualTo(NOW.plusSeconds(5))
        assertThat(promotion.prepared).isNull()
    }

    @Test
    fun `손상 파일은 durable source cleanup 표식을 남기는 실패 transaction만 호출한다`() {
        val persistence = FakePersistence(claim())
        val failure =
            CompanyDocumentOcrExecutionOutcome.Failed(
                executionIdentity(),
                CompanyDocumentOcrFailureCategory.DAMAGED_FILE,
                false,
            )

        service(persistence, FakePromotionPersistence(), FakeStorage(), failure).processNext()

        assertThat(persistence.failure?.failureCategory?.requiresReupload).isTrue()
    }

    @Test
    fun `회사명 누락과 사업장 주소 저신뢰도는 같은 파일 재시도 없이 재업로드 실패로 끝난다`() {
        listOf(
            CompanyDocumentOcrFailureCategory.REQUIRED_FIELD_MISSING,
            CompanyDocumentOcrFailureCategory.LOW_CONFIDENCE,
        ).forEach { category ->
            val persistence = FakePersistence(claim(attempt = 1))
            val failure = CompanyDocumentOcrExecutionOutcome.Failed(executionIdentity(), category, false)

            service(persistence, FakePromotionPersistence(), FakeStorage(), failure).processNext()

            assertThat(persistence.failure?.failureCategory?.name).isEqualTo(category.name)
            assertThat(persistence.failure?.failureCategory?.requiresReupload).isTrue()
            assertThat(persistence.retry).isNull()
        }
    }

    @Test
    fun `귀속 회사와 OCR 사업자번호가 다르면 managed 승격 없이 재업로드 처리한다`() {
        val persistence = FakePersistence(claim(expectedBusinessNumber = "1234567891"))
        val promotion = FakePromotionPersistence()
        val storage = FakeStorage()

        service(persistence, promotion, storage, success()).processNext()

        assertThat(persistence.success).isNull()
        assertThat(persistence.failure?.failureCategory?.name).isEqualTo("BUSINESS_NUMBER_MISMATCH")
        assertThat(promotion.prepared).isNull()
        assertThat(storage.promotions).isZero()
    }

    private fun service(
        persistence: FakePersistence,
        promotion: FakePromotionPersistence,
        storage: FakeStorage,
        outcome: CompanyDocumentOcrExecutionOutcome,
    ) = ProcessCompanyDocumentOcrService(
        persistence,
        promotion,
        storage,
        CompanyDocumentOcrExecutionPort { outcome },
        CompanyDocumentOcrProperties(URI.create("http://localhost:8100"), INTERNAL_TOKEN),
        Clock.fixed(NOW.toInstant(), ZoneOffset.UTC),
    )

    private fun claim(
        attempt: Int = 1,
        expectedBusinessNumber: String? = null,
    ) = CompanyDocumentOcrJobClaim(
        IDENTITY,
        DOCUMENT_ID,
        CompanyDocumentType.BUSINESS_REGISTRATION,
        1,
        attempt,
        LEASE_OWNER,
        NOW.plusSeconds(45),
        "application/pdf",
        1024,
        expectedBusinessNumber,
        SOURCE_LOCATION,
        SOURCE_VERSION,
    )

    private fun success(
        issueDate: LocalDate = TODAY,
        documentKind: CompanyDocumentOcrDetectedDocumentKind =
            CompanyDocumentOcrDetectedDocumentKind.BUSINESS_REGISTRATION_CERTIFICATE,
    ) = CompanyDocumentOcrExecutionOutcome.Succeeded(
        executionIdentity(),
        "application/pdf",
        1,
        "paddleocr",
        "3.7.0",
        "PP-OCRv5:korean",
        documentKind,
        BigDecimal("0.9900"),
        7312,
        RESULT_DIGEST,
        CompanyDocumentOcrFields(
            CompanyDocumentOcrField("1000000009", BigDecimal("0.9800")),
            CompanyDocumentOcrTextField(
                "주식회사 테스트",
                "주식회사 테스트",
                BigDecimal("0.9750"),
                CompanyDocumentOcrFieldProvenance.BUSINESS_REGISTRATION_CERTIFICATE_OCR,
            ),
            CompanyDocumentOcrField("테스트", BigDecimal("0.9700")),
            CompanyDocumentOcrField("20260813", BigDecimal("0.9600")),
            CompanyDocumentOcrTextField(
                "서울특별시 중구 세종대로 110",
                "서울특별시 중구 세종대로 110",
                BigDecimal("0.9550"),
                CompanyDocumentOcrFieldProvenance.BUSINESS_REGISTRATION_CERTIFICATE_OCR,
            ),
            CompanyDocumentOcrDateField(issueDate, BigDecimal("0.9500")),
        ),
    )

    private fun executionIdentity() = CompanyDocumentOcrExecutionIdentity(JOB_ID, DOCUMENT_ID, VERSION_ID, SHA256)

    private class FakePersistence(
        private var nextClaim: CompanyDocumentOcrJobClaim?,
        private val completionOutcome: CompanyDocumentOcrCompletionOutcome = CompanyDocumentOcrCompletionOutcome.APPLIED,
    ) : CompanyDocumentOcrJobPersistencePort {
        var retry: ScheduleCompanyDocumentOcrRetryCommand? = null
        var success: CompleteCompanyDocumentOcrCommand? = null
        var failure: FailCompanyDocumentOcrCommand? = null
        var completeThrows = false

        override fun claimNext(command: ClaimCompanyDocumentOcrJobCommand): CompanyDocumentOcrJobClaim? =
            nextClaim.also { nextClaim = null }

        override fun scheduleRetry(command: ScheduleCompanyDocumentOcrRetryCommand): Boolean {
            retry = command
            return true
        }

        override fun completeSuccess(command: CompleteCompanyDocumentOcrCommand): CompanyDocumentOcrCompletionOutcome {
            success = command
            if (completeThrows) throw IllegalStateException("unknown commit result")
            return completionOutcome
        }

        override fun markFailed(command: FailCompanyDocumentOcrCommand): Boolean {
            failure = command
            return true
        }

        override fun failNextExhaustedLease(command: FailExhaustedCompanyDocumentOcrLeaseCommand): Boolean = false
    }

    private class FakePromotionPersistence : CompanyDocumentManagedPromotionPersistencePort {
        var prepared: PrepareCompanyDocumentManagedPromotionCommand? = null
        var copied: RecordCopiedCompanyDocumentManagedPromotionCommand? = null
        var reconciliation: RequestCompanyDocumentPromotionReconciliationCommand? = null
        var recordThrows: Boolean = false
        var recordResult: Boolean = true

        override fun prepare(command: PrepareCompanyDocumentManagedPromotionCommand): Boolean {
            prepared = command
            return true
        }

        override fun recordCopied(command: RecordCopiedCompanyDocumentManagedPromotionCommand): Boolean {
            copied = command
            if (recordThrows) throw IllegalStateException("unknown copied record result")
            return recordResult
        }

        override fun requestReconciliation(command: RequestCompanyDocumentPromotionReconciliationCommand): Boolean {
            reconciliation = command
            return true
        }
    }

    private class FakeStorage : CompanyDocumentOcrStoragePort {
        var promotions = 0
        var promotionThrows = false

        override fun createOcrDownloadTicket(command: CompanyDocumentOcrDownloadPresignCommand) =
            CompanyDocumentOcrDownloadTicket("http://minio:9000/private?signature=secret")

        override fun resolveManagedLocation(
            sourceLocation: CompanyDocumentStorageLocation,
            promotionId: UUID,
        ): CompanyDocumentStorageLocation =
            CompanyDocumentStorageLocation(
                sourceLocation.bucket,
                "managed/company-documents/2026/08/$DOCUMENT_ID/$VERSION_ID/$promotionId",
            )

        override fun promoteToManaged(command: PromoteCompanyDocumentObjectCommand): ManagedCompanyDocumentObject {
            promotions++
            if (promotionThrows) throw IllegalStateException("unknown copy result")
            return ManagedCompanyDocumentObject(
                command.targetLocation,
                MANAGED_VERSION,
                CompanyDocumentStorageEncryption.AES256,
                NOW,
            )
        }
    }

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.ofInstant(Instant.parse("2026-08-13T00:00:00Z"), ZoneOffset.UTC)
        val TODAY: LocalDate = LocalDate.of(2026, 8, 13)
        val JOB_ID: UUID = UUID.fromString("10000000-0000-0000-0000-000000000075")
        val DOCUMENT_ID: UUID = UUID.fromString("20000000-0000-0000-0000-000000000075")
        val VERSION_ID: UUID = UUID.fromString("30000000-0000-0000-0000-000000000075")
        val LEASE_OWNER: UUID = UUID.fromString("40000000-0000-0000-0000-000000000075")
        const val SHA256 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
        const val RESULT_DIGEST = "abcdef0123456789abcdef0123456789abcdef0123456789abcdef0123456789"
        const val INTERNAL_TOKEN = "mate-test-ocr-internal-token-00001"
        val IDENTITY = CompanyDocumentOcrJobIdentity(JOB_ID, VERSION_ID, SHA256)
        val SOURCE_LOCATION =
            CompanyDocumentStorageLocation(
                "private-bucket",
                "quarantine/company-documents/2026/08/$DOCUMENT_ID/$VERSION_ID",
            )
        val SOURCE_VERSION = requireNotNull(CompanyDocumentStorageVersionId.from("source-version"))
        val MANAGED_VERSION = requireNotNull(CompanyDocumentStorageVersionId.from("managed-version"))
    }
}
