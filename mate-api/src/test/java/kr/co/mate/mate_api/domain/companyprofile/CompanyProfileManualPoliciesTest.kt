package kr.co.mate.mate_api.domain.companyprofile

import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileCertificationStatus
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileValueSource
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.math.BigDecimal
import java.time.OffsetDateTime
import java.util.UUID

class CompanyProfileManualPoliciesTest {
    @Test
    fun `capability 입력은 trim과 기존 normalizer를 적용하고 큰 정수와 nullable year를 허용한다`() {
        val input =
            CompanyCapabilityManualPolicy.validateCreate(
                "  지반조성ㆍ포장공사업  ",
                CompanyProfileManualLimits.MAX_CAPABILITY_AMOUNT,
                null,
                null,
                2026,
            )

        assertThat(input.subjectName).isEqualTo("지반조성ㆍ포장공사업")
        assertThat(input.normalizedSubjectName).isEqualTo("지반조성포장공사업")
        assertThat(input.values.assessmentYear).isNull()
    }

    @Test
    fun `capability는 음수 소수 overflow 미래연도 control char와 비어지는 subject를 거부한다`() {
        listOf(BigDecimal("-1"), BigDecimal("1.0"), BigDecimal("100000000000000000000")).forEach { amount ->
            assertThrows<IllegalArgumentException> {
                CompanyCapabilityManualPolicy.validateValues(amount, null, null, 2026)
            }
        }
        assertThrows<IllegalArgumentException> { CompanyCapabilityManualPolicy.validateValues(BigDecimal.ONE, 2027, null, 2026) }
        assertThrows<IllegalArgumentException> {
            CompanyCapabilityManualPolicy.validateCreate("토\t공사", BigDecimal.ONE, 2026, true, 2026)
        }
        assertThrows<IllegalArgumentException> {
            CompanyCapabilityManualPolicy.validateCreate("ㆍ · .", BigDecimal.ONE, 2026, false, 2026)
        }
    }

    @Test
    fun `capability create는 active duplicate이고 inactive는 stable version 재활성화다`() {
        val input = CompanyCapabilityManualPolicy.validateCreate("토공사", BigDecimal.TEN, 2025, true, 2026)

        assertThat(CompanyCapabilityManualPolicy.planCreate(null, input)).isInstanceOf(CompanyCapabilityCreatePlan.Insert::class.java)
        assertThat(CompanyCapabilityManualPolicy.planCreate(current(active = true), input)).isEqualTo(CompanyCapabilityCreatePlan.Duplicate)
        assertThat(CompanyCapabilityManualPolicy.planCreate(current(active = false), input))
            .isEqualTo(CompanyCapabilityCreatePlan.Reactivate(input, 4L))
    }

    @Test
    fun `capability same manual update만 no-op이고 external same value는 material ownership transfer다`() {
        val values = CompanyCapabilityManualValues(BigDecimal("100"), 2025, true)

        assertThat(CompanyCapabilityManualPolicy.planUpdate(current(), 3L, values)).isEqualTo(CompanyCapabilityUpdatePlan.NoOp)
        val representativeChanged = values.copy(representativeLicense = false)
        assertThat(CompanyCapabilityManualPolicy.planUpdate(current(), 3L, representativeChanged))
            .isEqualTo(CompanyCapabilityUpdatePlan.Update(representativeChanged, 4L))
        assertThat(
            CompanyCapabilityManualPolicy.planUpdate(
                current(source = CompanyProfileValueSource.AUTO_INITIAL),
                3L,
                values,
            ),
        ).isEqualTo(CompanyCapabilityUpdatePlan.Update(values, 4L))
        assertThat(CompanyCapabilityManualPolicy.planUpdate(current(), 2L, values))
            .isEqualTo(CompanyCapabilityUpdatePlan.VersionConflict)
    }

    @Test
    fun `capability representativeLicense explicit null 전체값 replay는 no-op이다`() {
        val values = CompanyCapabilityManualValues(BigDecimal("100"), 2025, null)

        assertThat(
            CompanyCapabilityManualPolicy.planUpdate(
                current(representativeLicense = null),
                3L,
                values,
            ),
        ).isEqualTo(CompanyCapabilityUpdatePlan.NoOp)
    }

    @Test
    fun `capability manual values는 금액과 연도를 문자열 표현에서 숨긴다`() {
        val values = CompanyCapabilityManualValues(BigDecimal("9007199254740993"), 2025, null)

        assertThat(values.toString()).isEqualTo("CompanyCapabilityManualValues(values=[REDACTED])")
    }

    @Test
    fun `capability delete는 active만 다음 version REMOVE다`() {
        assertThat(CompanyCapabilityManualPolicy.planDelete(current())).isEqualTo(CompanyCapabilityDeletePlan.Remove(4L))
        assertThat(CompanyCapabilityManualPolicy.planDelete(current(active = false))).isEqualTo(CompanyCapabilityDeletePlan.NotFound)
        assertThat(CompanyCapabilityManualPolicy.planDelete(null)).isEqualTo(CompanyCapabilityDeletePlan.NotFound)
    }

    @Test
    fun `certification boolean은 YES NO explicit null UNKNOWN이다`() {
        assertThat(CompanyCertificationManualPolicy.statusOf(true)).isEqualTo(CompanyProfileCertificationStatus.YES)
        assertThat(CompanyCertificationManualPolicy.statusOf(false)).isEqualTo(CompanyProfileCertificationStatus.NO)
        assertThat(CompanyCertificationManualPolicy.statusOf(null)).isEqualTo(CompanyProfileCertificationStatus.UNKNOWN)
    }

    @Test
    fun `certification row 부재와 inactive는 expected zero로만 create reactivation한다`() {
        assertThat(CompanyCertificationManualPolicy.plan(null, 0L, CompanyProfileCertificationStatus.YES))
            .isEqualTo(CompanyCertificationManualPlan.Insert(CompanyProfileCertificationStatus.YES))
        assertThat(CompanyCertificationManualPolicy.plan(certification(active = false), 0L, CompanyProfileCertificationStatus.NO))
            .isEqualTo(CompanyCertificationManualPlan.Reactivate(CompanyProfileCertificationStatus.NO, 4L))
        assertThat(CompanyCertificationManualPolicy.plan(certification(active = false), 3L, CompanyProfileCertificationStatus.NO))
            .isEqualTo(CompanyCertificationManualPlan.VersionConflict)
    }

    @Test
    fun `certification same manual만 no-op이고 external same 상태는 material이다`() {
        assertThat(CompanyCertificationManualPolicy.plan(certification(), 3L, CompanyProfileCertificationStatus.YES))
            .isEqualTo(CompanyCertificationManualPlan.NoOp)
        assertThat(
            CompanyCertificationManualPolicy.plan(
                certification(source = CompanyProfileValueSource.ADMIN_ACCEPTED_EXTERNAL),
                3L,
                CompanyProfileCertificationStatus.YES,
            ),
        ).isEqualTo(CompanyCertificationManualPlan.Update(CompanyProfileCertificationStatus.YES, 4L))
    }

    private fun current(
        active: Boolean = true,
        source: CompanyProfileValueSource = CompanyProfileValueSource.ADMIN_MANUAL,
        representativeLicense: Boolean? = true,
    ) = CompanyCapabilityManualCurrent(
        UUID.randomUUID(),
        1L,
        "토공사",
        "토공사",
        BigDecimal("100"),
        2025,
        representativeLicense,
        source,
        3L,
        active,
        NOW,
    )

    private fun certification(
        active: Boolean = true,
        source: CompanyProfileValueSource = CompanyProfileValueSource.ADMIN_MANUAL,
    ) = CompanyCertificationManualCurrent(
        UUID.randomUUID(),
        CompanyProfileCertificationStatus.YES,
        source,
        3L,
        active,
        NOW,
    )

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-15T10:00:00+09:00")
    }
}
