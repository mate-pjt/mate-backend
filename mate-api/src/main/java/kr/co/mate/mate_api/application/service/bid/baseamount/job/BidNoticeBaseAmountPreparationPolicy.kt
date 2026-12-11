package kr.co.mate.mate_api.application.service.bid.baseamount.job

import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeAValueSnapshot
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountCompleteSnapshotCandidate
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountNormalizeItem
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountSnapshot
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountSourcePayloadResult
import kr.co.mate.mate_api.application.service.bid.baseamount.parser.NaraBidNoticeBaseAmountEnvelope
import kr.co.mate.mate_api.application.service.bid.baseamount.parser.NaraBidNoticeBaseAmountParseResult
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPermanentException
import kr.co.mate.mate_api.domain.bid.entity.baseamount.BidNoticeBaseAmountIdentity
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountRequestScope
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountScope
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import org.springframework.stereotype.Component
import tools.jackson.databind.JsonNode
import java.time.OffsetDateTime
import java.time.ZoneOffset

/** 파싱 성공 item을 identity별 최신 DB candidate와 완전 단건 관찰 증거로 준비한다. */
@Component
class BidNoticeBaseAmountPreparationPolicy {
    /** 같은 identity/version의 모순을 거부하고 identity마다 최신 version 한 건만 선택한다. */
    fun selectValueCandidates(items: List<BidNoticeBaseAmountNormalizeItem>): List<BidNoticeBaseAmountNormalizeItem> {
        val grouped = items.groupBy { it.preparedIdentity() }
        val selected =
            grouped.entries
                .sortedBy { it.key.sortKey }
                .map { (identity, identityItems) -> selectLatest(identity, identityItems) }
        if (selected.map { it.preparedIdentity() }.distinct().size != selected.size) {
            permanentError("기초금액 DB 적용 candidate identity가 중복됩니다.")
        }
        return selected
    }

    /** 저장 requestParams와 응답 envelope가 모두 완전할 때만 whole-set 후보를 만든다. */
    fun completeSnapshot(
        saved: BidNoticeBaseAmountSourcePayloadResult,
        parsed: NaraBidNoticeBaseAmountParseResult,
    ): BidNoticeBaseAmountCompleteSnapshotCandidate? {
        if (saved.sourceOperation != BidNoticeBaseAmountSourceOperation.BASE_AMOUNT) return null
        if (saved.requestScope != BidNoticeBaseAmountRequestScope.BID_NOTICE) return null
        if (parsed.failures.isNotEmpty() || parsed.excludedItemCount != 0) return null
        val envelope = parsed.envelope ?: return null
        if (!isStructurallyComplete(saved, parsed, envelope)) return null
        return BidNoticeBaseAmountCompleteSnapshotCandidate(
            observedIdentities = parsed.items.map(BidNoticeBaseAmountNormalizeItem::identity).toSet(),
            fetchedAt = saved.fetchedAt,
            sourcePayloadId = saved.id,
            normalItemCount = parsed.items.size,
        )
    }

    /**
     * 응답이 첫 페이지이고 전체 건수를 한 번에 다 받았는지 확인한다.
     * 다른 차수 행만 온 응답을 "요청 차수 값 없음"으로 볼 때, 뒤 페이지에 요청 차수가 남아 있지 않다는 근거로 쓴다.
     */
    fun isWholeFirstPage(
        saved: BidNoticeBaseAmountSourcePayloadResult,
        parsed: NaraBidNoticeBaseAmountParseResult,
    ): Boolean = parsed.envelope?.let { isWholeFirstPage(saved, parsed, it) } ?: false

    private fun isWholeFirstPage(
        saved: BidNoticeBaseAmountSourcePayloadResult,
        parsed: NaraBidNoticeBaseAmountParseResult,
        envelope: NaraBidNoticeBaseAmountEnvelope,
    ): Boolean {
        if (!envelope.paginationValid) return false
        val requestPageNo = saved.requestParams.strictPositiveInt(PAGE_NO) ?: return false
        val requestNumOfRows = saved.requestParams.strictPositiveInt(NUM_OF_ROWS) ?: return false
        if (requestPageNo != 1 || envelope.pageNo != requestPageNo || envelope.numOfRows != requestNumOfRows) return false
        val totalCount = envelope.totalCount ?: return false
        return totalCount == saved.itemCount && totalCount == parsed.itemCount && totalCount <= requestNumOfRows
    }

    /** 같은 instant version의 값 모순을 먼저 검증한 뒤 identity의 최신 version 하나를 선택한다. */
    private fun selectLatest(
        identity: PreparedIdentity,
        items: List<BidNoticeBaseAmountNormalizeItem>,
    ): BidNoticeBaseAmountNormalizeItem {
        val bySourceInputAt = items.groupBy { it.sourceInputAt().toInstant() }
        val deduplicated =
            bySourceInputAt.entries.map { (sourceInputInstant, sameVersion) ->
                val normalizedValues = sameVersion.map { it.normalizedValue() }.distinct()
                if (normalizedValues.size != 1) {
                    permanentError(
                        "같은 기초금액 identity와 sourceInputAt의 정규화 결과가 다릅니다. " +
                            "identity=${identity.sortKey}, sourceInputAt=$sourceInputInstant",
                    )
                }
                sameVersion.minBy(BidNoticeBaseAmountNormalizeItem::itemIndex)
            }
        return deduplicated.maxWith(
            compareBy<BidNoticeBaseAmountNormalizeItem> { it.sourceInputAt().toInstant() }
                .thenBy { -it.itemIndex },
        )
    }

    /** 요청과 응답의 페이지·건수·대상을 대조한다. 성공 응답의 0건도 재확인 증거로 인정한다. */
    private fun isStructurallyComplete(
        saved: BidNoticeBaseAmountSourcePayloadResult,
        parsed: NaraBidNoticeBaseAmountParseResult,
        envelope: NaraBidNoticeBaseAmountEnvelope,
    ): Boolean {
        if (!isWholeFirstPage(saved, parsed, envelope)) return false
        val totalCount = envelope.totalCount ?: return false
        if (saved.targetBidNoticeId == null ||
            saved.requestedBidNtceNo.isNullOrBlank() ||
            saved.requestedBidNtceOrd.isNullOrBlank()
        ) {
            return false
        }
        if (parsed.items.any { it.bidNtceNo != saved.requestedBidNtceNo || it.bidNtceOrd != saved.requestedBidNtceOrd }) return false
        if (totalCount == 0) return true
        return when (saved.businessType) {
            BidType.CONSTRUCTION -> parsed.items.size == 1 && parsed.items.single().identity == BidNoticeBaseAmountIdentity.notice()
            BidType.GOODS,
            BidType.SERVICE,
            -> parsed.items.isNotEmpty() && parsed.items.all { it.identity.scope == BidNoticeBaseAmountScope.CLASSIFICATION }
        }
    }

    private fun JsonNode.strictPositiveInt(field: String): Int? {
        val node = path(field)
        val text =
            when {
                node.isIntegralNumber -> node.numberValue().toString()
                node.isString -> node.stringValue().trim()
                else -> return null
            }
        return text.toIntOrNull()?.takeIf { it > 0 }
    }

    private fun BidNoticeBaseAmountNormalizeItem.sourceInputAt(): OffsetDateTime =
        baseAmountSnapshot?.sourceInputAt ?: aValueSnapshot?.sourceAt
            ?: permanentError("정규화 item에 source version이 없습니다. itemIndex=$itemIndex")

    private fun BidNoticeBaseAmountNormalizeItem.preparedIdentity(): PreparedIdentity = PreparedIdentity(bidNtceNo, bidNtceOrd, identity)

    /** snapshot의 모든 의미상 instant에서 offset 표기 차이를 제거하고 정규화 결과를 비교한다. */
    private fun BidNoticeBaseAmountNormalizeItem.normalizedValue(): NormalizedValue =
        NormalizedValue(
            baseAmountSnapshot?.let {
                it.copy(
                    sourceInputAt = it.sourceInputAt.withOffsetSameInstant(ZoneOffset.UTC),
                    baseAmountOpenedAt = it.baseAmountOpenedAt?.withOffsetSameInstant(ZoneOffset.UTC),
                )
            },
            aValueSnapshot?.let {
                it.copy(
                    sourceAt = it.sourceAt.withOffsetSameInstant(ZoneOffset.UTC),
                    openedAt = it.openedAt?.withOffsetSameInstant(ZoneOffset.UTC),
                )
            },
        )

    private fun permanentError(message: String): Nothing = throw NaraSourcePayloadJobPermanentException(message)

    private data class PreparedIdentity(
        val bidNtceNo: String,
        val bidNtceOrd: String,
        val identity: BidNoticeBaseAmountIdentity,
    ) {
        val sortKey: String = "$bidNtceNo:$bidNtceOrd:${identity.scope}:${identity.bidClassificationNo.orEmpty()}"
    }

    private data class NormalizedValue(
        val baseAmount: BidNoticeBaseAmountSnapshot?,
        val aValue: BidNoticeAValueSnapshot?,
    )

    private companion object {
        private const val PAGE_NO = "pageNo"
        private const val NUM_OF_ROWS = "numOfRows"
    }
}
