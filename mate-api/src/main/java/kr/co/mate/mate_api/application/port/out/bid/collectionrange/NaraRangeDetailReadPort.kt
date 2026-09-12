package kr.co.mate.mate_api.application.port.out.bid.collectionrange

import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeNotice
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeOperationState

/** 조회는 호출자의 read-only RR, 초기 선택은 owner 잠금 RC 안에서 단계와 동결 membership을 읽는다. */
interface NaraRangeDetailReadPort {
    /**
     * 삭제되지 않은 실제 등록 단계를 반환한다.
     * @param runId claim으로 연결된 실행 ID다.
     * @return 저장된 단계 목록이다. 빈 결과는 호출자가 불변 계획과 비교해 손상으로 판정한다.
     * @throws kr.co.mate.mate_api.global.exception.MateException enum 또는 필수 저장값 손상은 거절한다.
     */
    fun operations(runId: Long): List<NaraRangeOperationState>

    /**
     * 실행에 기록된 공고를 keyset으로 읽으며 공고 연계 손상을 누락으로 숨기지 않는다.
     * @param runId 목록 수집이 완료된 실행 ID다.
     * @param afterBidNoticeId 이 ID보다 큰 행만 읽으며 null은 시작이다.
     * @param limit 다음 페이지 유무를 판정하기 위한 추가 한 건을 포함한 1~1001 상한이다.
     * @return ID 오름차순의 실제 membership이며 빈 결과는 더 이상 행이 없다는 뜻이다.
     * @throws kr.co.mate.mate_api.global.exception.MateException 삭제·누락 공고나 저장 key 불일치는 거절한다.
     */
    fun notices(
        runId: Long,
        afterBidNoticeId: Long?,
        limit: Int,
    ): List<NaraRangeNotice>
}
