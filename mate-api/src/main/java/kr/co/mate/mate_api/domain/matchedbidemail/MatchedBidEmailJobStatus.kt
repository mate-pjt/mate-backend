package kr.co.mate.mate_api.domain.matchedbidemail

/**
 * 추천 준비와 외부 발송의 업무 상태다. CLAIMED까지는 외부 호출 전이며 SENDING부터는 접수 가능성이 있다.
 * UNKNOWN은 미접수라고 단정할 수 없어 자동 재발송하지 않는다. 같은 시도의 늦은 접수 확인만 SENT로 정리한다.
 */
enum class MatchedBidEmailJobStatus {
    /** 해당 계정의 추천을 아직 조회·저장하지 않았다. */
    PENDING,

    /** 조회 당시 추천을 저장했고 외부 발송 준비를 시작할 수 있다. */
    READY,

    /** 한 작업자가 시작 준비 권한을 얻었으나 외부 호출은 시작하지 않았다. */
    CLAIMED,

    /** 외부 호출 시작 권한과 시도를 저장했다. 접수 여부를 추정해 재발송하면 안 된다. */
    SENDING,

    /** 명확한 일시 미접수여서 제한된 재시도 시각을 기다린다. */
    RETRY_WAIT,

    /** 메일 서버 접수를 확인했다. 수신함 도착이나 읽음 확인을 뜻하지 않는다. */
    SENT,

    /** 확정 실패 또는 안전한 재시도 한도 소진으로 처리를 마쳤다. */
    FAILED,

    /** 접수 여부를 알 수 없어 자동 발송을 중단한 상태다. */
    UNKNOWN,

    /** 준비 또는 시작 확인에서 남은 추천이 없어 빈 메일을 생략했다. */
    SKIPPED_EMPTY,

    /** 수신 OFF 또는 계정·수신처 자격을 충족하지 못해 보내지 않았다. */
    INELIGIBLE,

    /** 다음 회차가 도래해 아직 시작하지 않은 외부 발송을 포기했다. */
    EXPIRED,
    ;

    /**
     * 상태 의미상 허용하는 전이인지 확인한다. 현재 작업 소유권·lease·시각 확인을 대신하지 않는다.
     * @param next 저장하려는 다음 업무 상태
     * @return 허용된 전이면 true. UNKNOWN 재발송과 완료 작업 재개 등은 false다.
     */
    fun canTransitionTo(next: MatchedBidEmailJobStatus): Boolean =
        when (this) {
            PENDING -> next in setOf(READY, SKIPPED_EMPTY, INELIGIBLE, EXPIRED, FAILED)
            // 회원 탈퇴로 수신 자격을 잃으면 발송 대기와 재시도 대기를 즉시 종료한다.
            READY, RETRY_WAIT -> next in setOf(CLAIMED, INELIGIBLE, EXPIRED)
            CLAIMED -> next in setOf(CLAIMED, SENDING, SKIPPED_EMPTY, INELIGIBLE, EXPIRED, FAILED)
            SENDING -> next in setOf(SENT, RETRY_WAIT, FAILED, UNKNOWN)
            UNKNOWN -> next == SENT
            SENT, FAILED, SKIPPED_EMPTY, INELIGIBLE, EXPIRED -> false
        }
}
