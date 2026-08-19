package kr.co.mate.mate_api.application.service.bid.baseamount.job

import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeAValueSnapshot
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountNormalizeItem
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountSnapshot
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPermanentException
import kr.co.mate.mate_api.domain.bid.entity.baseamount.BidNoticeBaseAmountIdentity
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import tools.jackson.databind.json.JsonMapper
import java.time.OffsetDateTime
import java.time.ZoneOffset

class BidNoticeBaseAmountPreparationPolicyTest {
    private val policy = BidNoticeBaseAmountPreparationPolicy()

    @DisplayName("같은 identity와 source instant의 offset 표기가 달라도 같은 값이면 한 candidate로 합친다")
    @Test
    fun selectValueCandidates_sameInstantAndAmountWithDifferentOffset_deduplicates() {
        val first = item(index = 0, amount = 1_000L, sourceInputAt = SOURCE_AT)
        val sameInstant = item(index = 1, amount = 1_000L, sourceInputAt = SOURCE_AT.withOffsetSameInstant(SEOUL_OFFSET))

        val selected = policy.selectValueCandidates(listOf(sameInstant, first))

        assertThat(selected).containsExactly(first)
    }

    @DisplayName("같은 identity와 source instant의 offset 표기가 다르고 금액도 다르면 영구 실패한다")
    @Test
    fun selectValueCandidates_sameInstantWithDifferentOffsetAndAmount_failsPermanently() {
        val items =
            listOf(
                item(index = 0, amount = 1_000L, sourceInputAt = SOURCE_AT),
                item(index = 1, amount = 2_000L, sourceInputAt = SOURCE_AT.withOffsetSameInstant(SEOUL_OFFSET)),
            )

        assertThatThrownBy { policy.selectValueCandidates(items) }
            .isInstanceOf(NaraSourcePayloadJobPermanentException::class.java)
            .hasMessageContaining("같은 기초금액 identity와 sourceInputAt")
    }

    @DisplayName("같은 identity의 서로 다른 version은 local time이 아니라 instant로 최신을 선택한다")
    @Test
    fun selectValueCandidates_differentVersion_selectsLatestInstant() {
        val older = item(index = 0, amount = 1_000L, sourceInputAt = OffsetDateTime.parse("2026-08-18T10:00:00+09:00"))
        val latest = item(index = 1, amount = 2_000L, sourceInputAt = OffsetDateTime.parse("2026-08-18T03:00:00Z"))

        val selected = policy.selectValueCandidates(listOf(latest, older))

        assertThat(selected).containsExactly(latest)
    }

    @DisplayName("같은 source version의 기초금액 공개 instant과 값이 같으면 offset이 달라도 dedupe한다")
    @Test
    fun selectValueCandidates_sameBaseOpenedInstantWithDifferentOffset_deduplicates() {
        val first = item(index = 0, amount = 1_000L, baseAmountOpenedAt = OPENED_AT)
        val sameInstant =
            item(
                index = 1,
                amount = 1_000L,
                baseAmountOpenedAt = OPENED_AT.withOffsetSameInstant(SEOUL_OFFSET),
            )

        assertThat(policy.selectValueCandidates(listOf(sameInstant, first))).containsExactly(first)
    }

    @DisplayName("같은 source version의 기초금액 공개 instant가 다르면 영구 충돌한다")
    @Test
    fun selectValueCandidates_differentBaseOpenedInstant_conflicts() {
        val items =
            listOf(
                item(index = 0, amount = 1_000L, baseAmountOpenedAt = OPENED_AT),
                item(index = 1, amount = 1_000L, baseAmountOpenedAt = OPENED_AT.plusSeconds(1)),
            )

        assertThatThrownBy { policy.selectValueCandidates(items) }
            .isInstanceOf(NaraSourcePayloadJobPermanentException::class.java)
    }

    @DisplayName("같은 source version의 A 공개 instant과 값이 같으면 offset이 달라도 dedupe한다")
    @Test
    fun selectValueCandidates_sameAOpenedInstantWithDifferentOffset_deduplicates() {
        val first = aItem(index = 0, openedAt = OPENED_AT)
        val sameInstant = aItem(index = 1, openedAt = OPENED_AT.withOffsetSameInstant(SEOUL_OFFSET))

        assertThat(policy.selectValueCandidates(listOf(sameInstant, first))).containsExactly(first)
    }

    @DisplayName("같은 source version의 A 공개 instant가 다르면 영구 충돌한다")
    @Test
    fun selectValueCandidates_differentAOpenedInstant_conflicts() {
        val items = listOf(aItem(index = 0, openedAt = OPENED_AT), aItem(index = 1, openedAt = OPENED_AT.plusSeconds(1)))

        assertThatThrownBy { policy.selectValueCandidates(items) }
            .isInstanceOf(NaraSourcePayloadJobPermanentException::class.java)
    }

    private fun item(
        index: Int,
        amount: Long,
        sourceInputAt: OffsetDateTime = SOURCE_AT,
        baseAmountOpenedAt: OffsetDateTime? = null,
    ) = BidNoticeBaseAmountNormalizeItem(
        itemIndex = index,
        bidNtceNo = "R26BK000001",
        bidNtceOrd = "00",
        identity = BidNoticeBaseAmountIdentity.classification("123"),
        baseAmountSnapshot = snapshot(amount, sourceInputAt, baseAmountOpenedAt),
        aValueSnapshot = null,
        rawItemJson = JsonMapper.builder().build().readTree("{}"),
    )

    private fun snapshot(
        amount: Long,
        sourceInputAt: OffsetDateTime,
        baseAmountOpenedAt: OffsetDateTime?,
    ) = BidNoticeBaseAmountSnapshot(
        sourceInputAt = sourceInputAt,
        baseAmount = amount,
        evaluationBaseAmount = null,
        pureConstructionCost = null,
        availableAmount = null,
        baseAmountOpenedAt = baseAmountOpenedAt,
        reservePriceRangeBeginRate = null,
        reservePriceRangeEndRate = null,
        difficultyCoefficient = null,
        otherGeneralExpenseBaseRate = null,
        generalManagementBaseRate = null,
        profitBaseRate = null,
        laborCostBaseRate = null,
        environmentConservationCost = null,
        subcontractPaymentGuaranteeFee = null,
        remark1 = null,
        remark2 = null,
    )

    private fun aItem(
        index: Int,
        openedAt: OffsetDateTime,
    ) = BidNoticeBaseAmountNormalizeItem(
        itemIndex = index,
        bidNtceNo = "R26BK000001",
        bidNtceOrd = "00",
        identity = BidNoticeBaseAmountIdentity.notice(),
        baseAmountSnapshot = null,
        aValueSnapshot =
            BidNoticeAValueSnapshot(
                sourceAt = SOURCE_AT,
                openedAt = openedAt,
                isApplicable = true,
                fingerprint = "same-fingerprint",
                expectedDefinitionIds = emptySet(),
                components = emptyList(),
                isComplete = true,
            ),
        rawItemJson = JsonMapper.builder().build().readTree("{}"),
    )

    private companion object {
        val SOURCE_AT: OffsetDateTime = OffsetDateTime.parse("2026-08-18T00:00:00Z")
        val OPENED_AT: OffsetDateTime = OffsetDateTime.parse("2026-08-18T01:00:00Z")
        val SEOUL_OFFSET: ZoneOffset = ZoneOffset.ofHours(9)
    }
}
