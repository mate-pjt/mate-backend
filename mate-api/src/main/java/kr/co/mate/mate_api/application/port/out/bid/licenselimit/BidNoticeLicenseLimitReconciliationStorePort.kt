package kr.co.mate.mate_api.application.port.out.bid.licenselimit

import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitReconciliationStoreCommand
import java.time.OffsetDateTime

/** 최신성 검증을 마친 업종 관계 재계산 결과만 현재 표시 목록과 fingerprint에 반영한다. */
interface BidNoticeLicenseLimitReconciliationStorePort {
    /**
     * 현재 게시의 대표 원문과 전체 선택 집합이 기대값과 같을 때 표시 업종·fingerprint를 함께 저장한다.
     * @param command 공고별 기존 게시 identity와 전체 선택 원문, 다시 계산한 업종 목록
     * @param reconciledAt 표시 행 변경에 기록할 처리 시각. 정상 수집 관측 시각은 바꾸지 않는다.
     * 게시가 교체되었거나 저장된 선택 원문 집합이 손상되면 저장을 거절한다.
     * 같은 트랜잭션에서 공고 잠금을 유지한 상태로 호출해야 하며 실패 시 부분 변경을 남기지 않는다.
     */
    fun store(
        command: BidNoticeLicenseLimitReconciliationStoreCommand,
        reconciledAt: OffsetDateTime,
    )
}
