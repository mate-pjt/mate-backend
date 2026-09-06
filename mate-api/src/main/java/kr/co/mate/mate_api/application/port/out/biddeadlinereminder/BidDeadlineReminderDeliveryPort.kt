package kr.co.mate.mate_api.application.port.out.biddeadlinereminder

import kr.co.mate.mate_api.domain.biddeadlinereminder.BidDeadlineReminderInterval
import kr.co.mate.mate_api.domain.biddeadlinereminder.BidDeadlineReminderMessage
import java.time.OffsetDateTime

/** 공고·규칙 후보와 다음 후보 검색의 (마감, 공고 ID, 규칙 ID) 순서를 함께 표현한다. */
data class BidDeadlineReminderCandidate(
    val noticeId: Long,
    val ruleId: Long,
    val ruleRevision: Long,
    val offsetMinutes: Int,
    val deadline: OffsetDateTime,
)

/** 활성 등록 인덱스의 (등록 시각, 계정 ID) 순서다. 한 실행에서만 보유하고 다음 실행에는 초기화한다. */
data class BidDeadlineReminderRecipient(
    val accountId: Long,
    val registeredAt: OffsetDateTime,
)

/** 잠금 후 확인한 규칙 정보다. 삭제 시각이 있으면 현재 간격은 중단됐다. */
data class BidDeadlineReminderLockedRule(
    val revision: Long,
    val interval: BidDeadlineReminderInterval,
    val effectiveFrom: OffsetDateTime,
    val deletedAt: OffsetDateTime?,
)

/** 잠금 후 확인한 공고의 현재 마감과 공개 가능 상태다. */
data class BidDeadlineReminderLockedNotice(
    val title: String,
    val deadline: OffsetDateTime?,
    val eligibleFrom: OffsetDateTime?,
    val available: Boolean,
)

/** 같은 트랜잭션에서 저장할 수신자와 당시 규칙·마감·문구다. 모든 accountIds는 재확인을 통과했다. */
data class BidDeadlineReminderSaveCommand(
    val candidate: BidDeadlineReminderCandidate,
    val rule: BidDeadlineReminderLockedRule,
    val accountIds: List<Long>,
    val now: OffsetDateTime,
    val message: BidDeadlineReminderMessage,
)

/** 저장 결과다. 호출 트랜잭션이 커밋되기 전에는 실행 집계에 반영하면 안 된다. */
data class BidDeadlineReminderSaveResult(
    val inserted: Int,
    val existing: Int,
)

/** 제한된 후보·수신자 조회를 소유한다. 호출자의 짧은 읽기 전용 트랜잭션이 필요하다. */
interface BidDeadlineReminderCandidatePort {
    /**
     * 이전 후보 다음의 도래 후보를 한 개 찾는다.
     * @param now 이번 조회의 업무 시각
     * @param after 마지막 방문 후보. null은 첫 후보부터 조회한다.
     * @param budget 해당 트랜잭션의 남은 조회·잠금 시간
     * @return 현재 자격 있는 미전달 등록자가 있는 후보 또는 더 없으면 null
     * DB 조회·잠금·시간 제한 실패는 호출자에게 전파해 현재 트랜잭션을 취소한다.
     */
    fun findNext(
        now: OffsetDateTime,
        after: BidDeadlineReminderCandidate?,
        budget: BidDeadlineReminderDbBudget,
    ): BidDeadlineReminderCandidate?

    /**
     * 현재 공고·규칙에서 미전달 수신자를 등록 인덱스 순서로 읽는다.
     * @param candidate 조회 당시 공고·규칙 버전과 마감
     * @param now 조회의 업무 시각
     * @param after 직전 선택 페이지 마지막 등록 키. null이면 처음부터 찾는다.
     * @param limit 최대 200인 양수 페이지 크기
     * @param budget 해당 트랜잭션의 남은 조회·잠금 시간
     * @return 최대 limit개의 (등록 시각, 계정 ID) 오름차순 페이지. 빈 목록은 현재 남은 대상이 없음을 뜻한다.
     * DB 조회·잠금·시간 제한 실패는 호출자에게 전파해 현재 트랜잭션을 취소한다.
     */
    fun findRecipients(
        candidate: BidDeadlineReminderCandidate,
        now: OffsetDateTime,
        after: BidDeadlineReminderRecipient?,
        limit: Int,
        budget: BidDeadlineReminderDbBudget,
    ): List<BidDeadlineReminderRecipient>
}

/** DeliveryService의 같은 트랜잭션에서 잠금·자격 조회·원자 저장을 수행한다. SQL 오류는 호출자에게 전파해 전체 롤백한다. */
interface BidDeadlineReminderDeliveryPort {
    /**
     * 알림 INSERT의 FK가 등록 요청과 반대 순서로 잠기지 않게 계정부터 보호한다.
     * @param accountIds 최대 200개 계정. DB에서 ID 오름차순으로 잠근다.
     * @param budget 현재 트랜잭션 예산
     * @return 실제 존재하여 보호한 계정 ID. 상태 변경을 막는 잠금은 아니므로 수신 자격은 나중에 재확인한다.
     * DB 조회·잠금·시간 제한 실패는 호출자에게 전파해 현재 트랜잭션을 취소한다.
     */
    fun lockAccounts(
        accountIds: List<Long>,
        budget: BidDeadlineReminderDbBudget,
    ): List<Long>

    /**
     * 규칙 변경·삭제와 전달 저장을 직렬화한다.
     * @param ruleId 후보 규칙 ID
     * @param budget 현재 트랜잭션 예산
     * @return 현재 규칙 또는 행이 없으면 null
     * DB 조회·잠금·시간 제한 실패는 호출자에게 전파해 현재 트랜잭션을 취소한다.
     */
    fun lockRule(
        ruleId: Long,
        budget: BidDeadlineReminderDbBudget,
    ): BidDeadlineReminderLockedRule?

    /**
     * 마감·취소 변경과 전달 저장을 직렬화한다.
     * @param noticeId 후보 공고 ID
     * @param budget 현재 트랜잭션 예산
     * @return 현재 공고 또는 행이 없으면 null
     * DB 조회·잠금·시간 제한 실패는 호출자에게 전파해 현재 트랜잭션을 취소한다.
     */
    fun lockNotice(
        noticeId: Long,
        budget: BidDeadlineReminderDbBudget,
    ): BidDeadlineReminderLockedNotice?

    /**
     * 계정·규칙·공고 잠금 뒤 등록 행을 계정 ID 순으로 잠근다.
     * @param noticeId 후보 공고 ID
     * @param accountIds 앞에서 보호한 최대 200개 계정
     * @param budget 현재 트랜잭션 예산
     * DB 조회·잠금·시간 제한 실패는 호출자에게 전파해 현재 트랜잭션을 취소한다.
     */
    fun lockAlerts(
        noticeId: Long,
        accountIds: List<Long>,
        budget: BidDeadlineReminderDbBudget,
    )

    /**
     * 잠금 뒤 읽은 시각으로 활성 계정·등록과 등록 시작을 재확인한다.
     * @param candidate 최신성 검사를 통과한 공고·규칙
     * @param accountIds 잠금 대상 계정
     * @param now 모든 잠금 뒤 읽은 업무 시각
     * @param budget 현재 트랜잭션 예산
     * @return 현재 수신 자격을 충족한 계정 ID. 이미 전달된 계정도 포함하며 저장 단계가 정확한 중복 여부를 판단한다.
     * DB 조회·잠금·시간 제한 실패는 호출자에게 전파해 현재 트랜잭션을 취소한다.
     */
    fun findEligibleAccounts(
        candidate: BidDeadlineReminderCandidate,
        accountIds: List<Long>,
        now: OffsetDateTime,
        budget: BidDeadlineReminderDbBudget,
    ): List<Long>

    /**
     * 신규 알림과 전달 기록을 함께 저장하고 기존 사건의 연결을 확인한다.
     * @param command 최종 자격을 충족한 최대 200개 수신자와 당시 표시값
     * @param budget 현재 트랜잭션 예산
     * @return INSERT RETURNING으로 확인한 신규 수와 기존 알림·전달이 함께 일치한 중복 수
     * @throws IllegalStateException 기존 알림만 있거나 전달 연결·종류·공고가 다르면 실패해 전체 묶음을 롤백한다.
     * DB 조회·잠금·시간 제한 실패는 호출자에게 전파해 현재 트랜잭션을 취소한다.
     */
    fun save(
        command: BidDeadlineReminderSaveCommand,
        budget: BidDeadlineReminderDbBudget,
    ): BidDeadlineReminderSaveResult
}
