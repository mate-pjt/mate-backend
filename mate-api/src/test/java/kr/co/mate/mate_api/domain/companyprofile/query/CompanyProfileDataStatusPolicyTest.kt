package kr.co.mate.mate_api.domain.companyprofile.query

import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepStatus
import kr.co.mate.mate_api.domain.companyprofile.query.CompanyProfileDataStatus.COLLECTING
import kr.co.mate.mate_api.domain.companyprofile.query.CompanyProfileDataStatus.FETCH_FAILED
import kr.co.mate.mate_api.domain.companyprofile.query.CompanyProfileDataStatus.NEW_DATA_PENDING
import kr.co.mate.mate_api.domain.companyprofile.query.CompanyProfileDataStatus.NONE
import kr.co.mate.mate_api.domain.companyprofile.query.CompanyProfileDataStatus.NO_DATA_THIS_YEAR
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset

class CompanyProfileDataStatusPolicyTest {
    private val policy = CompanyProfileDataStatusPolicy(Clock.fixed(Instant.parse("2026-12-04T01:00:00Z"), ZoneOffset.UTC))

    @Test
    fun `끝나지 않은 수집 단계는 수집 중이다`() {
        listOf(
            CompanyProfileEnrichmentStepStatus.PENDING,
            CompanyProfileEnrichmentStepStatus.PROCESSING,
            CompanyProfileEnrichmentStepStatus.TRANSIENT_FAILURE,
        ).forEach { assertThat(decide(step = it)).isEqualTo(COLLECTING) }
    }

    @Test
    fun `영구 실패와 사업자 정보 불일치는 외부 조회 실패다`() {
        listOf(
            CompanyProfileEnrichmentStepStatus.PERMANENT_FAILURE,
            CompanyProfileEnrichmentStepStatus.IDENTITY_MISMATCH,
        ).forEach { assertThat(decide(step = it)).isEqualTo(FETCH_FAILED) }
    }

    @Test
    fun `결정 대기 제안이 있으면 새 자료 도착이다`() {
        assertThat(decide(pending = true)).isEqualTo(NEW_DATA_PENDING)
    }

    @Test
    fun `올해 자료가 없거나 저장 항목이 없으면 올해 자료 없음이다`() {
        assertThat(decide(years = listOf(2025, null))).isEqualTo(NO_DATA_THIS_YEAR)
        assertThat(decide(years = emptyList())).isEqualTo(NO_DATA_THIS_YEAR)
    }

    @Test
    fun `올해 자료가 하나라도 있고 다른 신호가 없으면 NONE이다`() {
        listOf(
            null,
            CompanyProfileEnrichmentStepStatus.SUCCESS,
            CompanyProfileEnrichmentStepStatus.NO_DATA,
            CompanyProfileEnrichmentStepStatus.CANCELLED,
        ).forEach { assertThat(decide(step = it, years = listOf(2024, 2026))).isEqualTo(NONE) }
    }

    @Test
    fun `여러 조건이 겹치면 수집 중 새 자료 실패 올해 없음 순서로 고른다`() {
        assertThat(decide(step = CompanyProfileEnrichmentStepStatus.PROCESSING, pending = true, years = emptyList()))
            .isEqualTo(COLLECTING)
        assertThat(decide(step = CompanyProfileEnrichmentStepStatus.PERMANENT_FAILURE, pending = true, years = emptyList()))
            .isEqualTo(NEW_DATA_PENDING)
        assertThat(decide(step = CompanyProfileEnrichmentStepStatus.IDENTITY_MISMATCH, years = emptyList()))
            .isEqualTo(FETCH_FAILED)
    }

    @Test
    fun `올해는 한국 시간 연도다`() {
        val newYearInSeoul = CompanyProfileDataStatusPolicy(Clock.fixed(Instant.parse("2026-12-31T15:00:00Z"), ZoneOffset.UTC))

        assertThat(newYearInSeoul.currentYear()).isEqualTo(2027)
        assertThat(newYearInSeoul.decide(CompanyProfileDataSectionFacts(null, false, listOf(2026)))).isEqualTo(NO_DATA_THIS_YEAR)
    }

    @Test
    fun `시공능력평가 자료 연도는 관측일 연도를 평가연도보다 먼저 쓴다`() {
        assertThat(CompanyProfileDataStatusPolicy.capabilityDataYear(LocalDate.of(2026, 2, 20), 2025)).isEqualTo(2026)
        assertThat(CompanyProfileDataStatusPolicy.capabilityDataYear(null, 2025)).isEqualTo(2025)
        assertThat(CompanyProfileDataStatusPolicy.capabilityDataYear(null, null)).isNull()
    }

    @Test
    fun `공공 인증 자료 연도는 관측일 연도, 없으면 확정 시각의 한국 연도다`() {
        val confirmedAt = OffsetDateTime.parse("2025-12-31T16:00:00Z")

        assertThat(CompanyProfileDataStatusPolicy.certificationDataYear(LocalDate.of(2024, 6, 1), confirmedAt)).isEqualTo(2024)
        assertThat(CompanyProfileDataStatusPolicy.certificationDataYear(null, confirmedAt)).isEqualTo(2026)
    }

    private fun decide(
        step: CompanyProfileEnrichmentStepStatus? = null,
        pending: Boolean = false,
        years: List<Int?> = listOf(2026),
    ): CompanyProfileDataStatus = policy.decide(CompanyProfileDataSectionFacts(step, pending, years))
}
