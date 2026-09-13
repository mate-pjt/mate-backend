package kr.co.mate.mate_api.application.port.out.bid.collectionrun

/** 현재 실행 환경에서 외부 수집을 시작할 수 있는지 판정하는 런타임 경계다. */
fun interface ManualCollectionAvailabilityPort {
    /**
     * 수집 요청을 저장하기 전에 외부 실행 허용 여부를 검사한다.
     * @throws kr.co.mate.mate_api.global.exception.MateException 비활성 환경이면 작업·감사·이벤트 생성 없이 거절한다
     */
    fun requireAvailable()
}
