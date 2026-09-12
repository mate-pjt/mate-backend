package kr.co.mate.mate_api.application.port.out.bid.collectionrange

import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import java.time.OffsetDateTime

/** 저장된 최초 선택 대상과 원문 요청 식별자를 초기 수집 서비스에 반환한다. */
data class NaraRangeInitialTargetItem(
    val targetId: Long,
    val bidNoticeId: Long,
    val bidNoticeNo: String,
    val bidNoticeOrder: String,
    val businessType: BidType,
    val sourceOperation: String,
    val requestKey: String,
)

/** 실제 선택 시각과 전체 공고·선택·미확인 수다. 0건 선택도 미선택과 다르게 보관한다. */
data class NaraRangeInitialTargetSnapshot(
    val selectedAt: OffsetDateTime,
    val noticeCount: Int,
    val selectedTargetCount: Int,
    val blockedNoticeCount: Int,
    val targets: List<NaraRangeInitialTargetItem>,
)

/** 이번 실행의 공고로 서버가 만든 최초 대상이다. 외부에서 요청 키나 선택 대상을 받지 않는다. */
data class NaraRangeInitialTargetInsert(
    val bidNoticeId: Long,
    val businessType: BidType,
    val sourceOperation: String,
    val requestKey: String,
)

/** BASE의 이번 target/worker 결과와 현재 A 판정을 같은 조회에서 연결한 사실이다. */
data class NaraRangeInitialAObservation(
    val bidNoticeId: Long,
    val baseJobStatus: String?,
    val baseExternalFailure: Boolean,
    val applicable: Boolean?,
    val acquisitionStatus: String?,
)

/** 현재 처리권을 잠근 서비스의 transaction 안에서 최초 대상 선택을 저장·복원한다. */
interface NaraRangeInitialTargetStorePort {
    /**
     * 기존 선택과 정확한 INITIAL 대상 집합을 읽는다.
     * @param collectionRunId 이번 시도에 고정된 수집 실행이다.
     * @param phase BASE_AMOUNT, A_VALUE 또는 BID_RESULT_SUMMARY 선택이다.
     * @return 미선택이면 null, 선택 0건이면 빈 targets를 가진 실제 선택 기록이다.
     * @throws kr.co.mate.mate_api.global.exception.MateException 대상 수·공고 연결·선택 시각이 손상되면 거절한다.
     */
    fun find(
        collectionRunId: Long,
        phase: String,
    ): NaraRangeInitialTargetSnapshot?

    /**
     * 기존 대상 장부와 0건을 포함한 최초 선택을 교체 없이 저장한다.
     * @param collectionRunId 현재 처리권이 잠근 수집 실행이다.
     * @param phase 서버가 확정할 최초 선택 단계다.
     * @param noticeCount 이번 실행의 전체 공고 수이며 원문 행수가 아니다.
     * @param blockedCount A 적용이 불명하거나 BASE가 실패하여 정상 제외하지 못한 공고 수다.
     * @param targets 실제 선택된 공고별 대상이다. 빈 목록도 명시 선택으로 저장한다.
     * @param selectedAt 주입된 Clock에서 얻은 선택 기준 시각이다. 재확인 예약 시각이 아니다.
     * @return 저장 직후 같은 계약으로 검산한 선택 결과다.
     * @throws kr.co.mate.mate_api.global.exception.MateException 기존 선택 충돌·대상 연결 손상은 전체 rollback한다.
     */
    fun insert(
        collectionRunId: Long,
        phase: String,
        noticeCount: Int,
        blockedCount: Int,
        targets: List<NaraRangeInitialTargetInsert>,
        selectedAt: OffsetDateTime,
    ): NaraRangeInitialTargetSnapshot

    /**
     * 이번 BASE 대상마다 실제 worker 결과와 현재 A 적용 상태를 읽는다.
     * @param collectionRunId A 선택에 앞서 BASE 종료를 검산할 실행이다.
     * @return 아직 원문이 없으면 job 상태가 null이다. 빈 목록은 BASE 대상이 없다는 뜻이다.
     * @throws kr.co.mate.mate_api.global.exception.MateException 대상의 원문·job·실행 연결 손상은 거절한다.
     */
    fun aObservations(collectionRunId: Long): List<NaraRangeInitialAObservation>
}
