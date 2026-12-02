package kr.co.mate.mate_api.application.port.input.news

/** 대기 중인 최초 발행 한 건을 기존 인앱 발송 시스템에 접수하는 진입점이다. */
fun interface ProcessNewsNotificationsUseCase {
    /**
     * 실행 가능하거나 토큰이 만료된 행 하나를 처리한다. 사용자별 전달은 기존 발송 작업이 맡는다.
     * @return 처리할 행을 맡았으면 true, 없으면 false
     */
    fun processNext(): Boolean
}
