package kr.co.mate.mate_api.application.port.input.bid.collectionrange

import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import java.time.OffsetDateTime

/** 기존 재확인 예약과 구분하는 최초 상세 선택 단계다. A는 BASE worker 완료 뒤 별도로 확정한다. */
enum class NaraRangeInitialTargetPhase { BASE_AMOUNT, A_VALUE, BID_RESULT_SUMMARY }

/** 원래 bound identity만 받으며 공고 ID·원천 key·선택 시각을 외부 입력에서 만들지 않는다. */
data class NaraRangeInitialTargetCommand(
    val identity: NaraRangeOperationCommand,
    val phase: NaraRangeInitialTargetPhase,
)

/** 선택 0건도 실제 marker로 기록하며 blocked는 미관측/적용 불명이지 정상 제외가 아니다. */
data class NaraRangeInitialTargetResult(
    val collectionRunId: Long,
    val operation: NaraCollectionRunOperation,
    val phase: NaraRangeInitialTargetPhase,
    val selectedAt: OffsetDateTime,
    val selectedTargetCount: Int,
    val blockedNoticeCount: Int,
    val targets: List<NaraRangeInitialTarget>,
    val duplicate: Boolean,
)

/** INITIAL ledger에 고정한 원천 대상이다. RECHECK nextCheckAt을 합성하지 않는다. */
data class NaraRangeInitialTarget(
    val targetId: Long,
    val bidNoticeId: Long,
    val bidNoticeNo: String,
    val bidNoticeOrder: String,
    val businessType: BidType,
    val baseSourceOperation: BidNoticeBaseAmountSourceOperation?,
    val resultSourceOperation: BidNoticeResultSourceOperation?,
    val requestKey: String,
)

fun interface NaraRangeInitialTargetUseCase {
    /**
     * 완료된 LIST membership으로 초기 대상 또는 BASE 이후 A 대상을 같은 transaction에 고정한다.
     * @param command 원래 request/target/attempt/run 처리권과 서버가 지원하는 phase다.
     * @return 기존 marker면 같은 선택을 반환한다. 0건과 미선택, blocked를 구분한다.
     * @throws kr.co.mate.mate_api.global.exception.MateException 현재 owner·단계·선행 worker 검산 실패는 저장하지 않는다.
     */
    fun create(command: NaraRangeInitialTargetCommand): NaraRangeInitialTargetResult
}
