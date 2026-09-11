package kr.co.mate.mate_api.application.port.out.adminnotification

import java.time.Duration
import java.time.OffsetDateTime
import java.util.UUID

/** 처리 가능한 발송 조회와 유한 처리권 확보의 저장 경계다. */
interface AdminNotificationClaimPort {
    /**
     * 오래 기다린 발송부터 후보 ID만 읽는다.
     * @param now 주입 Clock의 후보 조회 기준시각. 이 시각 이하만 대상
     * @param limit 1~50의 후보 한도
     * @param budget 현재 읽기 거래의 예산
     * @return 처리 시각·ID 순의 후보. 없으면 빈 목록
     */
    fun candidates(
        now: OffsetDateTime,
        limit: Int,
        budget: AdminNotificationDbBudget,
    ): List<Long>

    /**
     * 발송을 먼저 잠그고 현재 처리 시각이 된 명단에 새 처리권을 준다.
     * @param dispatchId 확정 발송 ID
     * @param size 1~200의 묶음 한도
     * @param lease 잠금 확보 이후부터 유효한 처리권 기간
     * @param budget 현재 쓰기 거래의 예산
     * @return 확보한 계정과 처리권. 다른 작업의 잠금/종료/처리할 행 없음은 빈 accounts
     * DB/예산 실패는 rollback된다. 명단 자격은 재평가하지 않는다.
     */
    fun claim(
        dispatchId: Long,
        size: Int,
        lease: Duration,
        budget: AdminNotificationDbBudget,
    ): AdminNotificationClaim
}

/** 현재 처리권으로 서버 알림과 전달 상태를 함께 저장한다. */
interface AdminNotificationDeliveryPort {
    /**
     * 여전히 소유한 명단만 당시 문구로 전달한다.
     * @param claim commit된 처리권과 최대 200개의 확정 계정
     * @param budget 현재 독립 전달 거래 예산
     * @return 실제 DELIVERED 전이 수. 오래된/만료된 처리권이면 0이다.
     * 저장된 같은 사건의 계정·종류·자원·중복키·문구·경로·ID가 일치해야 정상 중복이다.
     * 불일치/DB 실패는 알림과 전달 상태 모두 rollback하며 읽음 값은 변경하지 않는다.
     */
    fun deliver(
        claim: AdminNotificationClaim,
        budget: AdminNotificationDbBudget,
    ): Long
}

/** 실패 또는 만료된 처리권만 회수하며 완료/새 처리권은 보존한다. */
interface AdminNotificationRecoveryPort {
    /**
     * 만료된 처리권을 제한된 수만 회수한다.
     * @param dispatchId 발송 ID
     * @param size 최대 200개의 만료 명단 한도
     * @param budget 독립 복구 거래 예산
     * @return RETRY_WAIT/FAILED로 실제 전이한 수. 잠금 경쟁/만료 없음이면 0
     * 시도 한도와 지연은 RetryPolicy를 적용하며 현재 계정 상태를 다시 검사하지 않는다.
     */
    fun expire(
        dispatchId: Long,
        size: Int,
        budget: AdminNotificationDbBudget,
    ): Long

    /**
     * 실패한 전달 거래의 아직 유효한 소유권만 실패 기록한다.
     * @param claim 실패한 묶음의 원래 처리권
     * @param budget 독립 실패 기록 거래 예산
     * @return 실제 전이 수. DELIVERED/새 token/이미 회수된 행은 0이며 되돌리지 않는다.
     * commit 후 응답 유실도 현재 상태로 구분한다. DB 실패는 lease 회수에 맡기며 성공으로 숨기지 않는다.
     */
    fun fail(
        claim: AdminNotificationClaim,
        budget: AdminNotificationDbBudget,
    ): Long
}

/** token은 이 발송의 이 묶음에만 쓰며 빈 계정 목록은 처리권을 확보하지 못한 결과다. */
data class AdminNotificationClaim(
    val dispatchId: Long,
    val token: UUID,
    val accountIds: List<Long>,
)
