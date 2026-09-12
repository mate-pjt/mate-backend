package kr.co.mate.mate_api.application.port.out.bid.collectionrange

import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAcceptedPageSnapshot

/** 불변 계획에 연결된 목록 접수 현황을 원문·요청 키·행 식별자 배열 없이 읽는 저장 경계다. */
fun interface NaraRangeAcceptedPageProgressPort {
    /**
     * 계획·job·원문·typed metadata를 한 시점에서 대조한 접수 페이지를 반환한다.
     * 호출자가 read-only REPEATABLE_READ transaction을 먼저 열어 모든 count와 rows의 일관성을 확보해야 한다.
     * 구현체의 MANDATORY는 기존 transaction 참여만 요구하며 격리 수준을 올려 주지 않는다.
     * @param runId 불변 V1 계획과 LIST operation을 가진 실제 실행 ID다.
     * @return 고정 그룹 순서와 pageNo 순서의 최대 60,000개 페이지다. 빈 그룹은 재호출 허가가 아니다.
     * @throws kr.co.mate.mate_api.global.exception.MateException 계획 없음·저장값 손상·연계 불일치는 NRC010,
     * 원천별 count 또는 결과 행 상한 초과는 NRC002로 전체 거절하며 일부 결과를 반환하지 않는다.
     */
    fun read(runId: Long): NaraRangeAcceptedPageSnapshot
}
