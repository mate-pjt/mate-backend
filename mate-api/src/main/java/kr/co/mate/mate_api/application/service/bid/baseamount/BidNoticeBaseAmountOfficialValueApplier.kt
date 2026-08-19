package kr.co.mate.mate_api.application.service.bid.baseamount

import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountOfficialValuePort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountClassificationMembershipDecision
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountNormalizeCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountNormalizeItem
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountOfficialValueSaveCommand
import kr.co.mate.mate_api.domain.bid.entity.baseamount.BidNoticeBaseAmountCollectionState
import kr.co.mate.mate_api.domain.bid.entity.baseamount.BidNoticeBaseAmountNotice
import kr.co.mate.mate_api.domain.bid.entity.baseamount.BidNoticeBaseAmountNoticeKey
import kr.co.mate.mate_api.domain.bid.entity.baseamount.BidNoticeBaseAmountOfficialValueKey
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountScope
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Component

/** identity별 값 최신성과 원문 관찰 시각에 따른 분류 membership 결정을 공식 값 저장 경계에 전달한다. */
@Component
class BidNoticeBaseAmountOfficialValueApplier(
    private val officialValuePort: BidNoticeBaseAmountOfficialValuePort,
) {
    /** 잠긴 state와 payload 시각으로 membership을 정한 뒤 공식 값을 저장하고 실제 활성 공고만 반환한다. */
    fun apply(
        command: BidNoticeBaseAmountNormalizeCommand,
        notices: Map<BidNoticeBaseAmountNoticeKey, BidNoticeBaseAmountNotice>,
        candidates: List<BidNoticeBaseAmountNormalizeItem>,
        states: Map<Long, BidNoticeBaseAmountCollectionState>,
    ): Set<Long> {
        val baseCandidates = candidates.filter { it.baseAmountSnapshot != null }
        val noticeIds = baseCandidates.map { requiredNotice(notices, it).id }.distinct().sorted()
        val locked = officialValuePort.lockValues(noticeIds).toMutableMap()
        val publishedNoticeIds = linkedSetOf<Long>()
        baseCandidates
            .sortedWith(
                compareBy({ requiredNotice(notices, it).id }, { it.identity.scope.name }, { it.identity.bidClassificationNo.orEmpty() }),
            ).forEach { item ->
                val notice = requiredNotice(notices, item)
                val snapshot = requireNotNull(item.baseAmountSnapshot)
                val key = BidNoticeBaseAmountOfficialValueKey(notice.id, item.identity)
                val current = locked[key]
                val membershipDecision = decideClassificationMembership(command, item, requiredState(states, notice.id))
                val activatesDeletedClassification =
                    item.identity.scope == BidNoticeBaseAmountScope.CLASSIFICATION &&
                        membershipDecision == BidNoticeBaseAmountClassificationMembershipDecision.ACTIVATE &&
                        current?.deletedAt != null
                val effectiveValue =
                    if (current == null || snapshot.sourceInputAt.isAfter(current.sourceInputAt) || activatesDeletedClassification) {
                        val outcome =
                            officialValuePort
                                .saveValue(
                                    BidNoticeBaseAmountOfficialValueSaveCommand(
                                        bidNoticeId = notice.id,
                                        identity = item.identity,
                                        sourcePayloadId = command.sourcePayloadId,
                                        snapshot = snapshot,
                                        classificationMembershipDecision = membershipDecision,
                                        savedAt = command.normalizedAt,
                                    ),
                                    current,
                                )
                        locked[key] = outcome.value
                        outcome.value
                    } else {
                        current
                    }
                if (effectiveValue.deletedAt == null) publishedNoticeIds += notice.id
            }
        return publishedNoticeIds
    }

    /** classification 관찰 payload가 마지막 complete보다 최신일 때만 개별 membership 활성화를 허용한다. */
    private fun decideClassificationMembership(
        command: BidNoticeBaseAmountNormalizeCommand,
        item: BidNoticeBaseAmountNormalizeItem,
        state: BidNoticeBaseAmountCollectionState,
    ): BidNoticeBaseAmountClassificationMembershipDecision {
        if (item.identity.scope != BidNoticeBaseAmountScope.CLASSIFICATION) {
            return BidNoticeBaseAmountClassificationMembershipDecision.PRESERVE
        }
        val lastCompleteSnapshotAt = state.lastCompleteSnapshotAt
        return if (
            lastCompleteSnapshotAt == null ||
            command.sourcePayloadFetchedAt.toInstant().isAfter(lastCompleteSnapshotAt.toInstant())
        ) {
            BidNoticeBaseAmountClassificationMembershipDecision.ACTIVATE
        } else {
            BidNoticeBaseAmountClassificationMembershipDecision.PRESERVE
        }
    }

    /** 값 적용 대상 공고의 state가 선행 잠금 결과에 반드시 포함됐는지 검증한다. */
    private fun requiredState(
        states: Map<Long, BidNoticeBaseAmountCollectionState>,
        bidNoticeId: Long,
    ): BidNoticeBaseAmountCollectionState =
        states[bidNoticeId]
            ?: throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "DB 적용 candidate의 collection state가 없습니다.")

    private fun requiredNotice(
        notices: Map<BidNoticeBaseAmountNoticeKey, BidNoticeBaseAmountNotice>,
        item: BidNoticeBaseAmountNormalizeItem,
    ): BidNoticeBaseAmountNotice =
        notices[BidNoticeBaseAmountNoticeKey(item.bidNtceNo, item.bidNtceOrd)]
            ?: throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "DB 적용 candidate의 활성 공고를 찾을 수 없습니다.")
}
