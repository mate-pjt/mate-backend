package kr.co.mate.mate_api.application.service.companydocument

import kr.co.mate.mate_api.application.port.input.companydocument.GetCompanyDocumentProcessingCommand
import kr.co.mate.mate_api.application.port.input.companydocument.RetryCompanyDocumentOcrCommand
import kr.co.mate.mate_api.application.port.out.companydocument.BusinessRegistrationExtractedFields
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrRetryOutcome
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentProcessingPersistencePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentProcessingSnapshot
import kr.co.mate.mate_api.application.port.out.companydocument.FindCompanyDocumentProcessingCommand
import kr.co.mate.mate_api.application.port.out.companydocument.RequestCompanyDocumentOcrRetryPersistenceCommand
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentType
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentVersionStatus
import kr.co.mate.mate_api.global.exception.CompanyDocumentErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

class CompanyDocumentProcessingServiceTest {
    private val persistence = FakePersistence()
    private val service = CompanyDocumentProcessingService(persistence, CLOCK)

    @Test
    fun `OCR_FAILED는 24시간 안에서만 같은 object 수동 재시도가 가능하다고 응답한다`() {
        persistence.snapshot = snapshot(CompanyDocumentVersionStatus.OCR_FAILED, NOW.plusHours(1), "ENGINE_UNAVAILABLE")

        val result = service.get(GetCompanyDocumentProcessingCommand(ACCOUNT_ID, DOCUMENT_ID))

        assertThat(result.status).isEqualTo(CompanyDocumentVersionStatus.OCR_FAILED)
        assertThat(result.canRetry).isTrue()
        assertThat(result.failureCode).isEqualTo("ENGINE_UNAVAILABLE")
        assertThat(result.extractedFields).isNull()
        assertThat(persistence.findCommand).isEqualTo(FindCompanyDocumentProcessingCommand(ACCOUNT_ID, DOCUMENT_ID))
    }

    @Test
    fun `진행 중인 서류를 찾으면 문서 조회와 같은 처리 상태를 돌려주고 없거나 그 사이 삭제됐으면 null이다`() {
        assertThat(service.getInProgress(ACCOUNT_ID)).isNull()
        assertThat(persistence.findCommand).isNull()

        persistence.inProgressDocumentId = DOCUMENT_ID
        assertThat(service.getInProgress(ACCOUNT_ID)).isNull()

        persistence.snapshot = snapshot(CompanyDocumentVersionStatus.OCR_FAILED, NOW.plusHours(1), "ENGINE_UNAVAILABLE")
        val result = requireNotNull(service.getInProgress(ACCOUNT_ID))
        assertThat(result.documentId).isEqualTo(DOCUMENT_ID)
        assertThat(result.canRetry).isTrue()
        assertThat(persistence.findCommand).isEqualTo(FindCompanyDocumentProcessingCommand(ACCOUNT_ID, DOCUMENT_ID))
        assertThat(service.getInProgress(ACCOUNT_ID + 1)).isNull()
    }

    @Test
    fun `판독값이 빠진 과거 성공 기록도 진행 중인 서류로 찾아 교체하거나 삭제할 수 있게 한다`() {
        persistence.inProgressDocumentId = DOCUMENT_ID
        persistence.snapshot = snapshot(CompanyDocumentVersionStatus.OCR_SUCCEEDED)

        val result = requireNotNull(service.getInProgress(ACCOUNT_ID))

        assertThat(result.documentId).isEqualTo(DOCUMENT_ID)
        assertThat(result.versionId).isEqualTo(VERSION_ID)
        assertThat(result.extractedFields).isNull()
    }

    @Test
    fun `발급일 재업로드 실패는 사용자용 코드를 유지하고 같은 object 재시도를 열지 않는다`() {
        persistence.snapshot =
            snapshot(
                CompanyDocumentVersionStatus.REUPLOAD_REQUIRED,
                failureCode = "ISSUE_DATE_EXPIRED",
            )

        val result = service.get(GetCompanyDocumentProcessingCommand(ACCOUNT_ID, DOCUMENT_ID))

        assertThat(result.status).isEqualTo(CompanyDocumentVersionStatus.REUPLOAD_REQUIRED)
        assertThat(result.failureCode).isEqualTo("ISSUE_DATE_EXPIRED")
        assertThat(result.canRetry).isFalse()
        assertThat(result.extractedFields).isNull()
    }

    @Test
    fun `OCR 성공 polling은 소유자에게 증명서 필드를 반환하고 진단 문자열에서는 값을 숨긴다`() {
        val snapshot =
            snapshot(CompanyDocumentVersionStatus.OCR_SUCCEEDED).copyWithFields(
                BusinessRegistrationExtractedFields(
                    "1234567891",
                    "주식회사 테스트",
                    "테스트대표",
                    "20200101",
                    "서울특별시 중구 세종대로 110",
                ),
            )
        persistence.snapshot = snapshot

        val result = service.get(GetCompanyDocumentProcessingCommand(ACCOUNT_ID, DOCUMENT_ID))

        assertThat(result.extractedFields?.businessNumber).isEqualTo("1234567891")
        assertThat(result.extractedFields?.companyName).isEqualTo("주식회사 테스트")
        assertThat(result.extractedFields?.representativeName).isEqualTo("테스트대표")
        assertThat(result.extractedFields?.openingDate).isEqualTo("20200101")
        assertThat(result.extractedFields?.businessAddress).isEqualTo("서울특별시 중구 세종대로 110")
        assertThat(result.toString())
            .doesNotContain("1234567891", "주식회사 테스트", "테스트대표", "20200101", "서울특별시 중구 세종대로 110")
    }

    @Test
    fun `legacy OCR 성공 snapshot에 회사 기본정보가 없으면 VERSION_CONFLICT로 안전하게 거절한다`() {
        persistence.snapshot = snapshot(CompanyDocumentVersionStatus.OCR_SUCCEEDED)

        assertThatThrownBy { service.get(GetCompanyDocumentProcessingCommand(ACCOUNT_ID, DOCUMENT_ID)) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(CompanyDocumentErrorCode.VERSION_CONFLICT)
            }
    }

    @Test
    fun `일반 ACTIVE 구성원은 OCR 완료 상태에서도 metadata만 받고 재시도 권한은 없다`() {
        persistence.snapshot =
            CompanyDocumentProcessingSnapshot(
                documentId = DOCUMENT_ID,
                versionId = VERSION_ID,
                versionNumber = 1,
                documentType = CompanyDocumentType.BUSINESS_REGISTRATION,
                status = CompanyDocumentVersionStatus.VERIFICATION_FAILED,
                failureCode = "NTS_UNAVAILABLE",
                retryExpiresAt = NOW.plusMinutes(10),
                proposalId = UUID.randomUUID(),
                updatedAt = NOW.minusSeconds(1),
                extractedFields = null,
                filename = "document.pdf",
                contentType = "application/pdf",
                sizeBytes = 1024,
                canViewOriginal = false,
            )

        val result = service.get(GetCompanyDocumentProcessingCommand(ACCOUNT_ID, DOCUMENT_ID))

        assertThat(result.filename).isEqualTo("document.pdf")
        assertThat(result.extractedFields).isNull()
        assertThat(result.proposalId).isNull()
        assertThat(result.canRetry).isFalse()
    }

    @Test
    fun `교체 후보 polling은 실제 current 여부 false를 그대로 반환한다`() {
        persistence.snapshot = snapshot(CompanyDocumentVersionStatus.OCR_PENDING, current = false)

        val result = service.get(GetCompanyDocumentProcessingCommand(ACCOUNT_ID, DOCUMENT_ID))

        assertThat(result.versionId).isEqualTo(VERSION_ID)
        assertThat(result.current).isFalse()
    }

    @Test
    fun `검증 실패는 OCR 결과를 유지하고 검증 재시도 만료를 반환한다`() {
        persistence.snapshot =
            snapshot(
                CompanyDocumentVersionStatus.VERIFICATION_FAILED,
                NOW.plusMinutes(10),
                "NTS_UNAVAILABLE",
                extractedFields(),
            )

        val result = service.get(GetCompanyDocumentProcessingCommand(ACCOUNT_ID, DOCUMENT_ID))

        assertThat(result.canRetry).isTrue()
        assertThat(result.retryExpiresAt).isEqualTo(NOW.plusMinutes(10))
        assertThat(result.extractedFields?.businessNumber).isEqualTo("1234567891")
    }

    @Test
    fun `회사 확인 대기 상태는 제안 ID와 OCR 핵심값을 함께 반환한다`() {
        val proposalId = UUID.randomUUID()
        persistence.snapshot =
            snapshot(
                CompanyDocumentVersionStatus.COMPANY_CONFIRMATION_REQUIRED,
                fields = extractedFields(),
                proposalId = proposalId,
                proposedTelephoneNumber = " 02-0000-0000 ",
            )

        val result = service.get(GetCompanyDocumentProcessingCommand(ACCOUNT_ID, DOCUMENT_ID))

        assertThat(result.proposalId).isEqualTo(proposalId)
        assertThat(result.proposedTelephoneNumber).isEqualTo("02-0000-0000")
        assertThat(result.toString()).doesNotContain("02-0000-0000")
        assertThat(result.canRetry).isFalse()
        assertThat(result.extractedFields?.representativeName).isEqualTo("테스트대표")
    }

    @Test
    fun `교체 후보와 원본 열람 불가 및 회사 확인 단계 밖에는 나라장터 번호를 반환하지 않는다`() {
        val confirmation = CompanyDocumentVersionStatus.COMPANY_CONFIRMATION_REQUIRED
        val command = GetCompanyDocumentProcessingCommand(ACCOUNT_ID, DOCUMENT_ID)

        fun checkHidden(
            status: CompanyDocumentVersionStatus = confirmation,
            current: Boolean = true,
            canViewOriginal: Boolean = true,
            proposalId: UUID? = UUID.randomUUID(),
            phone: String = "02-0000-0000",
        ) {
            persistence.snapshot =
                snapshot(
                    status,
                    fields = extractedFields(),
                    proposalId = proposalId,
                    current = current,
                    canViewOriginal = canViewOriginal,
                    proposedTelephoneNumber = phone,
                )
            assertThat(service.get(command).proposedTelephoneNumber).isNull()
        }

        checkHidden(current = false)
        checkHidden(canViewOriginal = false)
        checkHidden(status = CompanyDocumentVersionStatus.VERIFIED)
        checkHidden(proposalId = null)
        checkHidden(phone = "   ")
    }

    @Test
    fun `수동 재시도는 principal과 UUID 멱등 키를 전달하고 OCR_PENDING으로 반환한다`() {
        persistence.retryOutcome =
            CompanyDocumentOcrRetryOutcome.Accepted(
                snapshot(CompanyDocumentVersionStatus.OCR_PENDING),
                replayed = false,
            )

        val result =
            service.retry(
                RetryCompanyDocumentOcrCommand(ACCOUNT_ID, DOCUMENT_ID, VERSION_ID, IDEMPOTENCY_KEY),
            )

        assertThat(result.status).isEqualTo(CompanyDocumentVersionStatus.OCR_PENDING)
        assertThat(persistence.retryCommand?.accountId).isEqualTo(ACCOUNT_ID)
        assertThat(persistence.retryCommand?.documentId).isEqualTo(DOCUMENT_ID)
        assertThat(persistence.retryCommand?.versionId).isEqualTo(VERSION_ID)
        assertThat(persistence.retryCommand?.idempotencyKey).isEqualTo(IDEMPOTENCY_KEY)
        assertThat(persistence.retryCommand?.requestedAt).isEqualTo(NOW)
    }

    @Test
    fun `다른 소유자 문서와 만료된 수동 재시도는 구분된 안전한 오류로 반환한다`() {
        persistence.snapshot = null
        assertThatThrownBy { service.get(GetCompanyDocumentProcessingCommand(ACCOUNT_ID, DOCUMENT_ID)) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(CompanyDocumentErrorCode.NOT_FOUND)
            }

        persistence.retryOutcome = CompanyDocumentOcrRetryOutcome.Expired
        assertThatThrownBy {
            service.retry(RetryCompanyDocumentOcrCommand(ACCOUNT_ID, DOCUMENT_ID, VERSION_ID, IDEMPOTENCY_KEY))
        }.isInstanceOfSatisfying(MateException::class.java) {
            assertThat(it.errorCode).isEqualTo(CompanyDocumentErrorCode.OCR_RETRY_EXPIRED)
        }
    }

    private fun snapshot(
        status: CompanyDocumentVersionStatus,
        retryExpiresAt: OffsetDateTime? = null,
        failureCode: String? = null,
        fields: BusinessRegistrationExtractedFields? = null,
        proposalId: UUID? = null,
        current: Boolean = true,
        canViewOriginal: Boolean = true,
        proposedTelephoneNumber: String? = null,
    ) = CompanyDocumentProcessingSnapshot(
        DOCUMENT_ID,
        VERSION_ID,
        1,
        CompanyDocumentType.BUSINESS_REGISTRATION,
        status,
        failureCode,
        retryExpiresAt,
        proposalId,
        NOW.minusSeconds(1),
        fields,
        current = current,
        canViewOriginal = canViewOriginal,
        proposedTelephoneNumber = proposedTelephoneNumber,
    )

    private fun CompanyDocumentProcessingSnapshot.copyWithFields(fields: BusinessRegistrationExtractedFields) =
        CompanyDocumentProcessingSnapshot(
            documentId,
            versionId,
            versionNumber,
            documentType,
            status,
            failureCode,
            retryExpiresAt,
            proposalId,
            updatedAt,
            fields,
            current = current,
            canViewOriginal = canViewOriginal,
        )

    private fun extractedFields() =
        BusinessRegistrationExtractedFields(
            "1234567891",
            "주식회사 테스트",
            "테스트대표",
            "20200101",
            "서울특별시 중구 세종대로 110",
        )

    private class FakePersistence : CompanyDocumentProcessingPersistencePort {
        var snapshot: CompanyDocumentProcessingSnapshot? = null
        var retryOutcome: CompanyDocumentOcrRetryOutcome = CompanyDocumentOcrRetryOutcome.InvalidState
        var findCommand: FindCompanyDocumentProcessingCommand? = null
        var retryCommand: RequestCompanyDocumentOcrRetryPersistenceCommand? = null
        var inProgressDocumentId: UUID? = null

        override fun findInProgressDocumentId(ownerAccountId: Long): UUID? = inProgressDocumentId.takeIf { ownerAccountId == ACCOUNT_ID }

        override fun findCurrentProcessing(command: FindCompanyDocumentProcessingCommand): CompanyDocumentProcessingSnapshot? {
            findCommand = command
            return snapshot
        }

        override fun requestManualRetry(command: RequestCompanyDocumentOcrRetryPersistenceCommand): CompanyDocumentOcrRetryOutcome {
            retryCommand = command
            return retryOutcome
        }
    }

    private companion object {
        const val ACCOUNT_ID = 42L
        val DOCUMENT_ID: UUID = UUID.fromString("10000000-0000-0000-0000-000000000074")
        val VERSION_ID: UUID = UUID.fromString("20000000-0000-0000-0000-000000000074")
        val IDEMPOTENCY_KEY: UUID = UUID.fromString("40000000-0000-0000-0000-000000000074")
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-13T12:00:00+09:00")
        val CLOCK: Clock = Clock.fixed(Instant.parse("2026-08-13T03:00:00Z"), ZoneOffset.ofHours(9))
    }
}
