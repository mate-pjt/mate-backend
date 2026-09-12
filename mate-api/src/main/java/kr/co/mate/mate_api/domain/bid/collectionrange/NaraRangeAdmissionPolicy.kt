package kr.co.mate.mate_api.domain.bid.collectionrange

/** 최초 신규 접수만 세며 동일 요청 결과의 재응답은 이 정책에 전달하지 않는다. */
object NaraRangeAdmissionPolicy {
    /**
     * 같은 인증 주체의 짧은 시간 접수량과 아직 종료되지 않은 요청 수를 제한한다.
     * @param recentRequests 잠금 아래 읽은 최근 60초 신규 접수 수. NO_ACTION도 포함한다.
     * @param activeRequests 잠금 아래 읽은 활성 target(QUEUED/RUNNING/RETRY_WAIT)이 남은 ACCEPTED 요청 수다.
     * @param maxRecentRequests 양수인 최근 접수 한도다.
     * @param maxActiveRequests 양수인 활성 요청 한도다.
     * @return 두 한도 미만일 때만 true다. 잘못된 음수 집계나 설정도 허용하지 않는다.
     */
    fun permits(
        recentRequests: Long,
        activeRequests: Long,
        maxRecentRequests: Int,
        maxActiveRequests: Int,
    ): Boolean =
        recentRequests >= 0 &&
            activeRequests >= 0 &&
            maxRecentRequests > 0 &&
            maxActiveRequests > 0 &&
            recentRequests < maxRecentRequests &&
            activeRequests < maxActiveRequests
}
