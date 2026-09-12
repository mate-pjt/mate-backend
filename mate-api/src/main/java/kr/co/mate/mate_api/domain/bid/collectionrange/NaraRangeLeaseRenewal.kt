package kr.co.mate.mate_api.domain.bid.collectionrange

import java.time.Instant
import java.util.UUID

/** 마지막 갱신 응답만 저장한다. sequence 0은 최초 claim이며 아직 갱신 key/시각이 없다. */
data class NaraRangeLeaseRenewalState(
    val currentLeaseExpiresAt: Instant,
    val sequence: Long,
    val lastKey: UUID?,
    val lastRenewedAt: Instant?,
)

/** 마지막 응답만 복원할 수 있으며 그보다 오래된 요청은 과거 결과를 추정하지 않는다. */
enum class NaraRangeRenewalRequestKind { REPLAY, NEXT, CONFLICT }

/** 갱신 응답 시점의 상태다. 기존 수락 이력과 구별하며 원문/정규화 저장 경계의 권한 검사를 대신하지 않는다. */
enum class NaraRangeLeaseCurrentValidity { VALID, LEASE_EXPIRED, HARD_DEADLINE, RESET, INACTIVE }

/** 갱신 순서의 한 단계 진행과 고정 전체 마감 안의 비축소 lease를 계산한다. */
object NaraRangeLeaseRenewalPolicy {
    /**
     * 저장된 마지막 요청과 다음 한 단계만 구별한다. 전체 이력 조회나 sequence 추정은 하지 않는다.
     * @param state 현재 lease와 마지막으로 수락한 갱신이다.
     * @param sequence 같은 논리 갱신 재전송에서 보존한 양수 순서다.
     * @param key 같은 순서의 전송 재시도에서 보존한 비밀이 아닌 identity다.
     * @return 완전히 같은 마지막 요청은 REPLAY, 바로 다음 순서는 NEXT, 그 외는 CONFLICT다.
     * 최댓값의 replay는 가능하지만 새 순서 계산은 하지 않아 overflow를 막는다.
     */
    fun classify(
        state: NaraRangeLeaseRenewalState,
        sequence: Long,
        key: UUID,
    ): NaraRangeRenewalRequestKind =
        when {
            sequence > 0 && sequence == state.sequence && key == state.lastKey -> NaraRangeRenewalRequestKind.REPLAY
            state.sequence != Long.MAX_VALUE && sequence == state.sequence + 1 -> NaraRangeRenewalRequestKind.NEXT
            else -> NaraRangeRenewalRequestKind.CONFLICT
        }

    /**
     * 이미 수락한 lease를 줄이지 않으면서 최초 전체 처리 마감까지만 연장한다.
     * @param state 잠금 뒤 읽은 현재 lease다.
     * @param hardDeadline 최초 claim에 고정한 전체 처리 마감이다.
     * @param asOf 잠금 뒤 서버가 읽은 현재 시각이다.
     * @param leaseSeconds 유효 범위가 검증된 설정의 초 단위 길이다.
     * @return 기존 값 이상이며 hardDeadline 이하인 기한이다. 설정 감소 시 기존 값과 같을 수 있다.
     */
    fun nextExpiry(
        state: NaraRangeLeaseRenewalState,
        hardDeadline: Instant,
        asOf: Instant,
        leaseSeconds: Int,
    ): Instant = maxOf(state.currentLeaseExpiresAt, minOf(asOf.plusSeconds(leaseSeconds.toLong()), hardDeadline))

    /**
     * 수락 이력 복원 여부와 별개로 현재 상태·reset·시간을 판단한다.
     * @param binding 최초 claim과 현재 lease를 보존한 실제 시도다.
     * @param active 현재 request/target과 모든 그룹 예약이 실행 중인가다.
     * @param resetAfterClaim 같은 그룹·실제 범위에 claim 이후 reset이 수락됐는가다.
     * @param asOf 잠금 뒤 서버 기준 시각이며 만료 경계 자체부터 무효다.
     * @return 비활성, reset, 전체 마감, lease 만료 순서로 우선하며 모두 없을 때만 VALID다.
     */
    fun validity(
        binding: NaraRangeAttemptBinding,
        active: Boolean,
        resetAfterClaim: Boolean,
        asOf: Instant,
    ): NaraRangeLeaseCurrentValidity {
        val claim = binding.claim ?: return NaraRangeLeaseCurrentValidity.INACTIVE
        val state = binding.leaseRenewal ?: return NaraRangeLeaseCurrentValidity.INACTIVE
        return when {
            !active -> NaraRangeLeaseCurrentValidity.INACTIVE
            resetAfterClaim -> NaraRangeLeaseCurrentValidity.RESET
            asOf >= claim.processingDeadlineAt -> NaraRangeLeaseCurrentValidity.HARD_DEADLINE
            asOf >= state.currentLeaseExpiresAt -> NaraRangeLeaseCurrentValidity.LEASE_EXPIRED
            else -> NaraRangeLeaseCurrentValidity.VALID
        }
    }
}
