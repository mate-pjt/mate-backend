package kr.co.mate.mate_api.application.port.out.account

import java.time.OffsetDateTime

/** 계정과 함께 커밋한 예약 시각을 이전 작업이 덮어쓰지 못하도록 비교에 사용한다. */
class WithdrawnPhotoCleanup(
    val accountId: Long,
    val withdrawnAt: OffsetDateTime,
    val scheduledAt: OffsetDateTime,
)

interface WithdrawnPhotoCleanupPort {
    /** @return 탈퇴가 확정된 계정의 가장 이른 예약. 대기 작업이 없으면 null */
    fun firstPending(): WithdrawnPhotoCleanup?

    /**
     * @param task 조회한 예약과 여전히 일치할 때만 변경한다.
     * @param next 재시도 또는 재검사 시각. 정리를 마쳤으면 null
     */
    fun reschedule(
        task: WithdrawnPhotoCleanup,
        next: OffsetDateTime?,
    )
}

fun interface WithdrawnPhotoStoragePort {
    /**
     * @param accountId 탈퇴한 계정의 번호. 직접 올린 개인 사진과 임시 파일에만 적용한다.
     * @return 과거 버전까지 삭제하고 빈 상태를 확인했으면 참. 실패하면 다시 호출할 수 있다.
     */
    fun purge(accountId: Long): Boolean
}
