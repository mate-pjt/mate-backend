package kr.co.mate.mate_api.application.port.out.bid.baseamount

import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountNormalizeCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountNormalizeFailure
import kr.co.mate.mate_api.domain.bid.entity.baseamount.BidNoticeBaseAmountNotice
import kr.co.mate.mate_api.domain.bid.entity.baseamount.BidNoticeBaseAmountNoticeKey

/** 정규화에 필요한 공고 mapping과 후보·실패 증거 저장만 담당하는 output port다. */
interface BidNoticeBaseAmountNormalizationEvidencePort {
    /** 공고번호·차수 집합에 대응하는 활성 공고의 실제 업무 유형까지 조회한다. */
    fun findNotices(keys: Collection<BidNoticeBaseAmountNoticeKey>): Map<BidNoticeBaseAmountNoticeKey, BidNoticeBaseAmountNotice>

    /** 단건 재확인 target ID에 대응하는 활성 공고의 실제 업무 유형까지 조회한다. */
    fun findNotice(bidNoticeId: Long): BidNoticeBaseAmountNotice?

    /** 알려지지 않은 A 금액 필드를 검토 후보로 멱등 저장한다. */
    fun saveCandidates(command: BidNoticeBaseAmountNormalizeCommand)

    /** item별 영구 실패와 원문 조각을 payload·item index 기준으로 멱등 저장한다. */
    fun saveFailures(
        command: BidNoticeBaseAmountNormalizeCommand,
        failures: List<BidNoticeBaseAmountNormalizeFailure>,
    )
}
