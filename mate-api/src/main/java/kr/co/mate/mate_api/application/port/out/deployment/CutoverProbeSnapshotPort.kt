package kr.co.mate.mate_api.application.port.out.deployment

import kr.co.mate.mate_api.application.port.input.deployment.CutoverProbeFailure

/** 쓰기 없이 schema와 업종 작업을 같은 DB snapshot에서 검산하는 경계다. */
fun interface CutoverProbeSnapshotPort {
    /**
     * legacy/v2의 RECEIVED·PROCESSING·RETRY_WAIT를 전역 집계한다. v3 및 terminal은 제외한다.
     * 알 수 없는 상태나 끊긴 연결을 제외하고 0으로 보고해서는 안 된다.
     * @param schemaVersion 승인된 pair에 대응하는 정확한 migration 버전(128 또는 129)
     * @return 이력·schema 검산이 끝난 0 이상의 고유 Job 수
     * @throws CutoverProbeFailure 미지원 schema, 모순 근거, 불완전 집계 또는 시간 제한
     */
    fun countIncompatibleNonterminal(schemaVersion: Int): Long
}
