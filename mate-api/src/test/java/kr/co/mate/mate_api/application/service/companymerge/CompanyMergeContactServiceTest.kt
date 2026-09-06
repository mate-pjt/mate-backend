package kr.co.mate.mate_api.application.service.companymerge

import kr.co.mate.mate_api.application.port.input.companymerge.SubmitCompanyMergeContactCommand
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeCaseReadModel
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeCaseView
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeContactPersistenceOutcome
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeContactPersistencePort
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeManualSettingsReadModel
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeQueryPort
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeReviewerFactsReadModel
import kr.co.mate.mate_api.application.port.out.companymerge.SubmitCompanyMergeContactPersistenceCommand
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseStatus
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseType
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeContactType
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeManualSettingsDecision
import kr.co.mate.mate_api.global.exception.CompanyMergeErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.mockito.ArgumentCaptor
import org.mockito.Mockito.any
import org.mockito.Mockito.mock
import org.mockito.Mockito.reset
import org.mockito.Mockito.`when`
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

class CompanyMergeContactServiceTest {
    private val persistence = mock(CompanyMergeContactPersistencePort::class.java)
    private val queries = mock(CompanyMergeQueryPort::class.java)
    private val clock = Clock.fixed(Instant.parse("2026-08-26T00:00:00Z"), ZoneOffset.UTC)
    private val service = CompanyMergeContactService(persistence, queries, clock)

    @Test
    fun `이의제기와 문의는 정리된 문장과 요청 종류별 hash를 저장하고 최신 case를 반환한다`() {
        `when`(persistence.submit(anyContactCommand())).thenReturn(CompanyMergeContactPersistenceOutcome.Success(30L, 2L))
        `when`(queries.findCase(1L, 20L, 30L)).thenReturn(VIEW)
        val key = UUID.fromString("00000000-0000-0000-0000-000000000145")
        val command = SubmitCompanyMergeContactCommand(1L, 20L, 30L, 1L, key, "  확인해 주세요  ")

        assertThat(service.appeal(command).caseId).isEqualTo(30L)
        assertThat(service.inquire(command).caseId).isEqualTo(30L)

        val captor = ArgumentCaptor.forClass(SubmitCompanyMergeContactPersistenceCommand::class.java)
        org.mockito.Mockito
            .verify(persistence, org.mockito.Mockito.times(2))
            .submit(captor.capture() ?: contactPlaceholder())
        assertThat(captor.allValues.map { it.type }).containsExactly(CompanyMergeContactType.APPEAL, CompanyMergeContactType.INQUIRY)
        assertThat(captor.allValues).allSatisfy { saved ->
            assertThat(saved.message).isEqualTo("확인해 주세요")
            assertThat(saved.idempotencyKey).isEqualTo(key)
            assertThat(saved.requestHash).hasSize(64)
            assertThat(saved.now).isEqualTo(NOW)
        }
        assertThat(captor.allValues.map { it.requestHash }.distinct()).hasSize(2)
    }

    @Test
    fun `persistence 실패 이유와 성공 뒤 case 소실을 공개 오류로 정확히 변환한다`() {
        val command = SubmitCompanyMergeContactCommand(1L, 20L, 30L, 1L, UUID.randomUUID(), "문의")
        val failures =
            listOf(
                CompanyMergeContactPersistenceOutcome.NotFound to CompanyMergeErrorCode.CASE_NOT_FOUND,
                CompanyMergeContactPersistenceOutcome.Forbidden to CompanyMergeErrorCode.CONTACT_FORBIDDEN,
                CompanyMergeContactPersistenceOutcome.RevisionConflict to CompanyMergeErrorCode.REVISION_CONFLICT,
                CompanyMergeContactPersistenceOutcome.StateConflict to CompanyMergeErrorCode.STATE_CONFLICT,
                CompanyMergeContactPersistenceOutcome.RequestConflict to CompanyMergeErrorCode.CONTACT_REQUEST_CONFLICT,
            )
        failures.forEach { (outcome, expected) ->
            reset(persistence)
            `when`(persistence.submit(anyContactCommand())).thenReturn(outcome)
            assertError(expected) { service.appeal(command) }
        }

        reset(persistence)
        `when`(persistence.submit(anyContactCommand())).thenReturn(CompanyMergeContactPersistenceOutcome.Success(30L, 2L))
        `when`(queries.findCase(1L, 20L, 30L)).thenReturn(null)
        assertError(CompanyMergeErrorCode.CASE_NOT_FOUND) { service.inquire(command) }
    }

    @Test
    fun `식별자와 문의 문장은 persistence 호출 전에 검증한다`() {
        listOf(
            SubmitCompanyMergeContactCommand(0L, 20L, 30L, 1L, UUID.randomUUID(), "문의"),
            SubmitCompanyMergeContactCommand(1L, 20L, 30L, 1L, UUID.randomUUID(), "   "),
            SubmitCompanyMergeContactCommand(1L, 20L, 30L, 1L, UUID.randomUUID(), "문의\n내용"),
        ).forEach { command ->
            assertThatThrownBy { service.inquire(command) }
                .isInstanceOfSatisfying(MateException::class.java) { exception ->
                    assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
                }
        }
    }

    private fun assertError(
        expected: CompanyMergeErrorCode,
        action: () -> Unit,
    ) {
        assertThatThrownBy(action)
            .isInstanceOfSatisfying(MateException::class.java) { exception ->
                assertThat(exception.errorCode).isEqualTo(expected)
            }
    }

    private fun anyContactCommand(): SubmitCompanyMergeContactPersistenceCommand =
        any(SubmitCompanyMergeContactPersistenceCommand::class.java)
            ?: contactPlaceholder()

    private fun contactPlaceholder() =
        SubmitCompanyMergeContactPersistenceCommand(
            1L,
            20L,
            30L,
            1L,
            CompanyMergeContactType.INQUIRY,
            UUID.randomUUID(),
            "hash",
            "문의",
            NOW,
        )

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-26T00:00:00Z")
        val CASE =
            CompanyMergeCaseReadModel(
                30L,
                CompanyMergeCaseType.CROSS_COMPANY,
                CompanyMergeCaseStatus.REVIEW_PENDING,
                10L,
                "인증 회사",
                20L,
                "검토 회사",
                1L,
                true,
                "검토 요청",
                CompanyMergeManualSettingsDecision.SKIP,
                NOW.plusDays(1),
                null,
                null,
                null,
                null,
                null,
                null,
                null,
            )
        val VIEW =
            CompanyMergeCaseView.Reviewer(
                CASE,
                emptyList(),
                CompanyMergeManualSettingsReadModel(0, 0, 0, false),
                CompanyMergeReviewerFactsReadModel(
                    false,
                    true,
                    CompanyPermissionPresetRegistry.viewerPermissions,
                    0,
                    0,
                    emptySet(),
                    false,
                ),
            )
    }
}
