package kr.co.mate.mate_api.application.service.bid.baseamount.job

import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeAValueSnapshot
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountNormalizeFailure
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountNormalizeItem
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountSnapshot
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountSourcePayloadResult
import kr.co.mate.mate_api.application.service.bid.baseamount.parser.NaraBidNoticeBaseAmountEnvelope
import kr.co.mate.mate_api.application.service.bid.baseamount.parser.NaraBidNoticeBaseAmountParseResult
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPermanentException
import kr.co.mate.mate_api.domain.bid.entity.baseamount.BidNoticeBaseAmountIdentity
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountRequestScope
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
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

    @Test
    @DisplayName("공사·물품·용역의 정상 및 명시적 0건은 완전 단건 후보가 된다")
    fun completeSnapshot_zeroSuccess_acceptsAllBusinessTypes() {
        for (type in listOf(BidType.CONSTRUCTION, BidType.GOODS, BidType.SERVICE)) {
            for (explicitNoData in listOf(false, true)) {
                val candidate = policy.completeSnapshot(saved().copy(businessType = type), parsed(explicitNoData))
                assertThat(candidate).isNotNull
                assertThat(candidate!!.normalItemCount).isZero()
                assertThat(candidate.observedIdentities).isEmpty()
                assertThat(candidate.fetchedAt).isEqualTo(SOURCE_AT)
            }
        }
    }

    @Test
    @DisplayName("실패·제외나 불완전 요청 및 pagination 불일치는 0건이어도 후보가 아니다")
    fun completeSnapshot_incompleteZero_rejectsCandidate() {
        val saved = saved()
        val parsed = parsed(false)
        val envelope = requireNotNull(parsed.envelope)
        val failure = BidNoticeBaseAmountNormalizeFailure(0, null, null, "ERROR", null, "error", json("{}"))
        val cases =
            listOf(
                saved to parsed.copy(failures = listOf(failure)),
                saved to parsed.copy(excludedItemCount = 1),
                saved to parsed.copy(envelope = envelope.copy(paginationValid = false)),
                saved to parsed.copy(envelope = envelope.copy(pageNo = 2)),
                saved to parsed.copy(envelope = envelope.copy(numOfRows = 99)),
                saved to parsed.copy(envelope = envelope.copy(totalCount = 1)),
                saved.copy(itemCount = 1) to parsed,
                saved.copy(requestParams = json("{\"pageNo\":2,\"numOfRows\":100}")) to parsed,
                saved.copy(requestParams = json("{\"pageNo\":1}")) to parsed,
                saved.copy(targetBidNoticeId = null) to parsed,
                saved.copy(requestedBidNtceNo = null) to parsed,
                saved.copy(requestedBidNtceOrd = "") to parsed,
                saved.copy(requestScope = BidNoticeBaseAmountRequestScope.WINDOW) to parsed,
                saved.copy(sourceOperation = BidNoticeBaseAmountSourceOperation.A_VALUE) to parsed,
            )
        cases.forEach { (source, result) -> assertThat(policy.completeSnapshot(source, result)).isNull() }
    }

    @Test
    @DisplayName("다른 차수 행만 받은 응답은 첫 페이지에서 전체 건수를 다 받았을 때만 전체 응답으로 본다")
    fun isWholeFirstPage_onlyOtherOrd_requiresAllRowsOnFirstPage() {
        val saved = saved().copy(itemCount = 1)
        val parsed =
            parsed(false).copy(
                excludedItemCount = 1,
                envelope = NaraBidNoticeBaseAmountEnvelope(1, 100, 1, true, false),
            )
        val envelope = requireNotNull(parsed.envelope)

        assertThat(policy.isWholeFirstPage(saved, parsed)).isTrue()
        assertThat(policy.isWholeFirstPage(saved, parsed.copy(envelope = envelope.copy(totalCount = 2)))).isFalse()
        assertThat(policy.isWholeFirstPage(saved, parsed.copy(envelope = envelope.copy(pageNo = 2)))).isFalse()
        assertThat(policy.isWholeFirstPage(saved, parsed.copy(envelope = null))).isFalse()
    }

    private fun json(value: String) = JsonMapper.builder().build().readTree(value)

    private fun saved() =
        BidNoticeBaseAmountSourcePayloadResult(
            id = 1,
            processingJobId = 1,
            collectionRunId = 1,
            collectionOperation = NaraCollectionRunOperation.BASE_AMOUNT,
            sourceOperation = BidNoticeBaseAmountSourceOperation.BASE_AMOUNT,
            businessType = BidType.CONSTRUCTION,
            requestScope = BidNoticeBaseAmountRequestScope.BID_NOTICE,
            requestKey = "key",
            requestParams = json("{\"pageNo\":1,\"numOfRows\":100}"),
            targetBidNoticeId = 1,
            requestedBidNtceNo = "R26BK000001",
            requestedBidNtceOrd = "00",
            itemCount = 0,
            payloadJson = json("{}"),
            fetchedAt = SOURCE_AT,
        )

    private fun parsed(explicitNoData: Boolean) =
        NaraBidNoticeBaseAmountParseResult(
            items = emptyList(),
            failures = emptyList(),
            candidates = emptyList(),
            excludedItemCount = 0,
            batchFailure = null,
            envelope = NaraBidNoticeBaseAmountEnvelope(1, 100, 0, true, explicitNoData),
        )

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
        baseAmount = amount.toBigDecimal(),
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
