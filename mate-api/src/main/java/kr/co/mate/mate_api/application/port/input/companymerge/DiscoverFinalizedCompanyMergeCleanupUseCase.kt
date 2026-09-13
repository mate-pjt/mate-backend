package kr.co.mate.mate_api.application.port.input.companymerge

/** 과거 성공 사건의 빠진 원본 정리 예약을 유한 batch로 보완한다. */
interface DiscoverFinalizedCompanyMergeCleanupUseCase {
    /**
     * @param limit 이번 호출에서 검사할 최대 후보 수, 1~1000
     * @return 새 작업 등록 건수. 이미 등록되었거나 후보가 없으면 0이며 한 후보 실패는 다음 후보를 막지 않는다
     * @throws IllegalArgumentException limit가 허용 범위를 벗어나면 탐색 전에 거절한다
     */
    fun discoverBatch(limit: Int): Int
}
