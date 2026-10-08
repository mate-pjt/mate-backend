package kr.co.mate.mate_api.application.port.input.industry.sourcepayload

/** 불변 원문과 공통 Job을 함께 접수하고 commit 뒤 비동기 처리를 알리는 진입점이다. */
interface IndustrySourcePayloadIngestionUseCase {
    /**
     * 최초 접수는 원문/Job을 만들며 같은 key·본문의 재전송은 현재 처리 결과를 반환한다.
     * FULL 요청은 등록된 회차의 page1 metadata를 먼저 고정하며, 이후 페이지는 그 범위와 총수를 따라야 한다.
     * @param command 원문과 외부 멱등 key. syncRunId/pageNo는 모두 존재하거나 모두 null이다.
     * 재전송 fetchedAt과 표시용 snapshotDate는 최초 근거·회차 identity를 바꾸지 않는다.
     * @return 접수/현재 처리 상태. 접수 성공은 관계 게시 완료를 뜻하지 않는다.
     * @throws kr.co.mate.mate_api.global.exception.MateException 잘못된 고정 조건은 I004, 없는 회차는 I005,
     * 동일 key의 다른 내용·다른 회차 귀속·범위 불일치는 I006이다. APPLIED의 동일 원문은 저장 결과만 반환한다.
     */
    fun ingest(command: IndustrySourcePayloadIngestCommand): IndustrySourcePayloadIngestResult
}
