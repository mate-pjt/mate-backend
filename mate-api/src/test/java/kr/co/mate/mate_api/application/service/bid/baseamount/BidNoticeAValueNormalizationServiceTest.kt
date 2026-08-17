package kr.co.mate.mate_api.application.service.bid.baseamount

import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeAValueStatePort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeAValueComponentValue
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeAValueSnapshot
import kr.co.mate.mate_api.domain.bid.entity.baseamount.BidNoticeAValueComponentKey
import kr.co.mate.mate_api.domain.bid.entity.baseamount.BidNoticeAValueComponentState
import kr.co.mate.mate_api.domain.bid.entity.baseamount.BidNoticeAValueState
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAValueAcquisitionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountSourceOperation
import kr.co.mate.mate_api.domain.bid.service.BidNoticeAValueComponentVersion
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import java.time.OffsetDateTime

class BidNoticeAValueNormalizationServiceTest {
    private val statePort = mock(BidNoticeAValueStatePort::class.java)
    private val service = BidNoticeAValueNormalizationService(statePort)

    @Test
    @DisplayName("기초금액 확인 전 A 전용 snapshot은 영구 실패 코드로 거부한다")
    fun decide_aValueBeforeBaseAmount_returnsFailedDecision() {
        val decision =
            service.decide(
                sourceOperation = BidNoticeBaseAmountSourceOperation.A_VALUE,
                snapshot = snapshot(),
                state = state(acquisitionStatus = BidNoticeAValueAcquisitionStatus.WAITING_BASE_AMOUNT),
                components = emptyMap(),
            )

        assertThat(decision).isInstanceOfSatisfying(BidNoticeAValueNormalizeDecision.Failed::class.java) {
            assertThat(it.errorCode).isEqualTo("A_VALUE_BEFORE_BASE_AMOUNT")
            assertThat(it.message).contains("기초금액 확인 전")
        }
    }

    @Test
    @DisplayName("같은 출처 시각의 다른 fingerprint는 공식 값 충돌 실패로 판정한다")
    fun decide_sameSourceTimeDifferentFingerprint_returnsFailedDecision() {
        val decision =
            service.decide(
                sourceOperation = BidNoticeBaseAmountSourceOperation.BASE_AMOUNT,
                snapshot = snapshot(fingerprint = "incoming"),
                state =
                    state(
                        acquisitionStatus = BidNoticeAValueAcquisitionStatus.PUBLISHED,
                        lastBaseAmountSourceAt = SOURCE_AT,
                        lastBaseAmountSourceFingerprint = "stored",
                    ),
                components = emptyMap(),
            )

        assertThat(decision).isInstanceOfSatisfying(BidNoticeAValueNormalizeDecision.Failed::class.java) {
            assertThat(it.errorCode).isEqualTo("A_VALUE_SOURCE_TIME_CONFLICT")
            assertThat(it.message).contains("출처와 시각")
        }
    }

    @Test
    @DisplayName("같은 component version의 다른 금액은 구성항목 충돌 실패로 판정한다")
    fun decide_sameComponentVersionDifferentAmount_returnsFailedDecision() {
        val componentKey = BidNoticeAValueComponentKey(A_VALUE_ID, COMPONENT_DEFINITION_ID)
        val storedComponent =
            BidNoticeAValueComponentState(
                key = componentKey,
                version =
                    BidNoticeAValueComponentVersion(
                        sourceOperation = BidNoticeBaseAmountSourceOperation.BASE_AMOUNT,
                        sourceAt = SOURCE_AT,
                        amount = 100L,
                        included = true,
                        sourceFlagValue = "Y",
                    ),
            )
        val decision =
            service.decide(
                sourceOperation = BidNoticeBaseAmountSourceOperation.BASE_AMOUNT,
                snapshot = snapshot(componentAmount = 101L),
                state = state(acquisitionStatus = BidNoticeAValueAcquisitionStatus.PUBLISHED),
                components = mapOf(componentKey to storedComponent),
            )

        assertThat(decision).isInstanceOfSatisfying(BidNoticeAValueNormalizeDecision.Failed::class.java) {
            assertThat(it.errorCode).isEqualTo("A_VALUE_COMPONENT_SOURCE_TIME_CONFLICT")
            assertThat(it.message).contains("구성항목")
        }
    }

    private fun snapshot(
        fingerprint: String = "fingerprint",
        componentAmount: Long = 100L,
    ): BidNoticeAValueSnapshot =
        BidNoticeAValueSnapshot(
            sourceAt = SOURCE_AT,
            openedAt = SOURCE_AT.minusMinutes(1),
            isApplicable = true,
            fingerprint = fingerprint,
            expectedDefinitionIds = setOf(COMPONENT_DEFINITION_ID),
            components =
                listOf(
                    BidNoticeAValueComponentValue(
                        definitionId = COMPONENT_DEFINITION_ID,
                        amount = componentAmount,
                        included = true,
                        sourceFlagValue = "Y",
                    ),
                ),
            isComplete = true,
        )

    private fun state(
        acquisitionStatus: BidNoticeAValueAcquisitionStatus,
        lastBaseAmountSourceAt: OffsetDateTime? = null,
        lastBaseAmountSourceFingerprint: String? = null,
    ): BidNoticeAValueState =
        BidNoticeAValueState(
            id = A_VALUE_ID,
            bidNoticeId = 1L,
            acquisitionStatus = acquisitionStatus,
            isApplicable = if (acquisitionStatus == BidNoticeAValueAcquisitionStatus.PUBLISHED) true else null,
            lastBaseAmountSourceAt = lastBaseAmountSourceAt,
            lastBaseAmountSourceFingerprint = lastBaseAmountSourceFingerprint,
            lastBaseAmountSourcePayloadId = null,
            lastAValueFetchedAt = null,
            lastAValueSourceFingerprint = null,
            lastAValueSourcePayloadId = null,
            aValueOpenedAt = null,
            lastSourcePayloadId = null,
            lastCheckedAt = null,
            nextCheckAt = null,
            recheckEndedAt = null,
            recheckEndReason = null,
        )

    private companion object {
        private const val A_VALUE_ID = 11L
        private const val COMPONENT_DEFINITION_ID = 21L
        private val SOURCE_AT = OffsetDateTime.parse("2026-08-18T09:30:00+09:00")
    }
}
