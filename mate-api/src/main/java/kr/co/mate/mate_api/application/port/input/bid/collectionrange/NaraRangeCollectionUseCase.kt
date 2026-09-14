package kr.co.mate.mate_api.application.port.input.bid.collectionrange

/** 미리보기는 아무 예약도 저장하지 않으며 접수 시 같은 계획을 다시 확인해야 한다. */
fun interface NaraRangeCollectionPreviewUseCase {
    /**
     * 명시적 목록 범위의 실행·제외·경합 계획을 읽는다.
     * @param command 기간·그룹·모드·페이지 크기다.
     * @return 최대 2분 확인할 계획이며 실제 실행 예약은 아니다.
     * @throws kr.co.mate.mate_api.global.exception.MateException 비활성·입력·조회 상한·불변 근거 오류면 전체 거절한다.
     */
    fun preview(command: NaraRangePreviewCommand): NaraRangePreviewResult
}

/** 최초 접수와 같은 요청의 복구를 소유하며 외부 수집을 호출하지 않는다. */
fun interface NaraRangeCollectionCreateUseCase {
    /**
     * 확인된 계획을 접수하고 실제 그룹 범위를 같은 transaction에 예약·관리 등록한다.
     * @param command UUID 요청 키, 업무 본문, 일회성 확인과 인증된 service actor다.
     * @return 같은 키·본문은 최초 접수 결과다. NO_ACTION도 실제 request 식별자를 갖는다.
     * @throws kr.co.mate.mate_api.global.exception.MateException 외부 수집이 비활성인 실행 환경은 RT001로
     * 기존 요청 조회와 접수·예약·관리 범위 저장 전에 거절한다. 테스트 환경의 수집 접수가 남지 않게 하며 같은 키 재요청도 포함한다.
     * 실행 허용 환경에서는 key 본문 충돌이 현재 계획보다 우선한다.
     * 신규만 범위 기능 비활성/TTL/계획 변경/실행 불가/주체별 접수 제한을 검사한다. 일부 접수는 원선택 전체 성공이 아니다.
     */
    fun create(command: NaraRangeCreateCommand): NaraRangeRequestResult
}

/** 접수 당시 계획을 primary DB의 커밋된 이력에서 복원한다. 인증 경계는 기존 관리자 API와 같다. */
interface NaraRangeCollectionQueryUseCase {
    /**
     * 최근 접수 시각과 requestId 내림차순으로 요청을 조회한다.
     * @param query 0기준 페이지와 최대 100개 크기다.
     * @return 해당 페이지의 요청과 전체 요청 수다. 빈 목록은 실행 실패를 뜻하지 않는다.
     * @throws kr.co.mate.mate_api.global.exception.MateException 페이지 입력이 잘못되면 거절한다.
     */
    fun list(query: NaraRangePageQuery): NaraRangePageResult<NaraRangeRequestResult>

    /**
     * 실제 요청의 영속 계획과 target을 독립 페이지로 조회한다.
     * @param query 요청 ID 및 target/구간 페이지다.
     * @return 접수 당시 계획이며 아직 없는 attempt/run은 생성하지 않는다.
     * @throws kr.co.mate.mate_api.global.exception.MateException 요청 없음 또는 잘못된 페이지면 오류다.
     */
    fun find(query: NaraRangeDetailQuery): NaraRangeRequestDetailResult

    /**
     * 응답을 잃은 최초 접수를 같은 키로 찾는다.
     * @param requestKey 접수 시 사용한 canonical lowercase UUID다.
     * @return 커밋된 최초 접수 요약이다. 키를 바꾸어 재접수할 근거로 사용하지 않는다.
     * @throws kr.co.mate.mate_api.global.exception.MateException 404는 아직 최초 POST가 미커밋인 상황도 포함하며 실패 확정이 아니다.
     */
    fun findByKey(requestKey: String): NaraRangeRequestResult
}
