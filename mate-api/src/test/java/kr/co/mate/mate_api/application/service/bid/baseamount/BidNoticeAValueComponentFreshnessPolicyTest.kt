package kr.co.mate.mate_api.application.service.bid.baseamount

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAValueCalculationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountSourceOperation
import kr.co.mate.mate_api.domain.bid.service.BidNoticeAValueComponentFreshnessDecision
import kr.co.mate.mate_api.domain.bid.service.BidNoticeAValueComponentFreshnessPolicy
import kr.co.mate.mate_api.domain.bid.service.BidNoticeAValueComponentVersion
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import java.time.OffsetDateTime

class BidNoticeAValueComponentFreshnessPolicyTest {
    @Test
    @DisplayName("A 계산 상태 계약은 미요청, 계산완료, 계산실패를 모두 제공한다")
    fun calculationStatus_containsAllLifecycleStates() {
        assertThat(BidNoticeAValueCalculationStatus.entries)
            .containsExactly(
                BidNoticeAValueCalculationStatus.NOT_REQUESTED,
                BidNoticeAValueCalculationStatus.CALCULATED,
                BidNoticeAValueCalculationStatus.CALCULATION_FAILED,
            )
    }

    @Test
    @DisplayName("A 전용 API 값은 더 늦게 도착한 BASE_AMOUNT보다 구성항목 우선순위가 높다")
    fun decide_existingAValueAndIncomingBaseAmount_keepsAValue() {
        val existing =
            version(
                operation = BidNoticeBaseAmountSourceOperation.A_VALUE,
                sourceAt = SOURCE_AT,
                amount = 5_000L,
            )
        val incoming =
            version(
                operation = BidNoticeBaseAmountSourceOperation.BASE_AMOUNT,
                sourceAt = SOURCE_AT.plusHours(1),
                amount = 4_000L,
            )

        assertThat(BidNoticeAValueComponentFreshnessPolicy.decide(existing, incoming))
            .isEqualTo(BidNoticeAValueComponentFreshnessDecision.KEEP)
    }

    @Test
    @DisplayName("같은 출처와 시각에 다른 값이 오면 비결정적 충돌로 판단한다")
    fun decide_sameSourceTimeDifferentValue_returnsConflict() {
        val existing = version(BidNoticeBaseAmountSourceOperation.BASE_AMOUNT, SOURCE_AT, 4_000L)
        val incoming = version(BidNoticeBaseAmountSourceOperation.BASE_AMOUNT, SOURCE_AT, 5_000L)

        assertThat(BidNoticeAValueComponentFreshnessPolicy.decide(existing, incoming))
            .isEqualTo(BidNoticeAValueComponentFreshnessDecision.CONFLICT)
    }

    @Test
    @DisplayName("기존 구성항목이 없으면 출처와 시각에 관계없이 새 값을 반영한다")
    fun decide_noExistingValue_appliesIncomingValue() {
        val incoming = version(BidNoticeBaseAmountSourceOperation.BASE_AMOUNT, SOURCE_AT, 4_000L)

        assertThat(BidNoticeAValueComponentFreshnessPolicy.decide(null, incoming))
            .isEqualTo(BidNoticeAValueComponentFreshnessDecision.APPLY)
    }

    @Test
    @DisplayName("같은 출처에서는 최신 시각만 반영하고 과거 시각은 유지한다")
    fun decide_sameSourceDifferentTime_appliesOnlyNewerValue() {
        val existing = version(BidNoticeBaseAmountSourceOperation.BASE_AMOUNT, SOURCE_AT, 4_000L)

        assertThat(
            BidNoticeAValueComponentFreshnessPolicy.decide(
                existing,
                version(BidNoticeBaseAmountSourceOperation.BASE_AMOUNT, SOURCE_AT.plusNanos(1), 5_000L),
            ),
        ).isEqualTo(BidNoticeAValueComponentFreshnessDecision.APPLY)
        assertThat(
            BidNoticeAValueComponentFreshnessPolicy.decide(
                existing,
                version(BidNoticeBaseAmountSourceOperation.BASE_AMOUNT, SOURCE_AT.minusNanos(1), 5_000L),
            ),
        ).isEqualTo(BidNoticeAValueComponentFreshnessDecision.KEEP)
    }

    @Test
    @DisplayName("같은 출처와 시각의 동일 값은 flag의 공백과 대소문자를 정규화해 멱등 처리한다")
    fun decide_sameSourceTimeEquivalentValue_keepsIdempotently() {
        val existing =
            version(
                operation = BidNoticeBaseAmountSourceOperation.A_VALUE,
                sourceAt = SOURCE_AT,
                amount = null,
                included = false,
                sourceFlagValue = " n ",
            )
        val incoming =
            version(
                operation = BidNoticeBaseAmountSourceOperation.A_VALUE,
                sourceAt = SOURCE_AT,
                amount = null,
                included = false,
                sourceFlagValue = "N",
            )

        assertThat(BidNoticeAValueComponentFreshnessPolicy.decide(existing, incoming))
            .isEqualTo(BidNoticeAValueComponentFreshnessDecision.KEEP)
    }

    @Test
    @DisplayName("같은 출처와 시각에서 금액, 포함 여부 또는 flag가 다르면 모두 충돌한다")
    fun decide_sameSourceTimeDifferentCoreValue_returnsConflict() {
        val existing =
            version(
                operation = BidNoticeBaseAmountSourceOperation.A_VALUE,
                sourceAt = SOURCE_AT,
                amount = 4_000L,
                included = true,
                sourceFlagValue = "Y",
            )
        val conflicts =
            listOf(
                version(BidNoticeBaseAmountSourceOperation.A_VALUE, SOURCE_AT, 5_000L, true, "Y"),
                version(BidNoticeBaseAmountSourceOperation.A_VALUE, SOURCE_AT, 4_000L, false, "Y"),
                version(BidNoticeBaseAmountSourceOperation.A_VALUE, SOURCE_AT, 4_000L, true, "N"),
            )

        conflicts.forEach { incoming ->
            assertThat(BidNoticeAValueComponentFreshnessPolicy.decide(existing, incoming))
                .isEqualTo(BidNoticeAValueComponentFreshnessDecision.CONFLICT)
        }
    }

    @Test
    @DisplayName("A 전용 API는 더 오래된 fetchedAt이어도 BASE_AMOUNT 구성항목보다 우선한다")
    fun decide_incomingOlderAValue_overridesBaseAmountBySourcePriority() {
        val existing = version(BidNoticeBaseAmountSourceOperation.BASE_AMOUNT, SOURCE_AT, 4_000L)
        val incoming = version(BidNoticeBaseAmountSourceOperation.A_VALUE, SOURCE_AT.minusDays(1), 5_000L)

        assertThat(BidNoticeAValueComponentFreshnessPolicy.decide(existing, incoming))
            .isEqualTo(BidNoticeAValueComponentFreshnessDecision.APPLY)
    }

    private fun version(
        operation: BidNoticeBaseAmountSourceOperation,
        sourceAt: OffsetDateTime,
        amount: Long?,
        included: Boolean = true,
        sourceFlagValue: String? = null,
    ): BidNoticeAValueComponentVersion =
        BidNoticeAValueComponentVersion(
            sourceOperation = operation,
            sourceAt = sourceAt,
            amount = amount,
            included = included,
            sourceFlagValue = sourceFlagValue,
        )

    private companion object {
        private val SOURCE_AT = OffsetDateTime.parse("2026-07-27T10:00:00+09:00")
    }
}
