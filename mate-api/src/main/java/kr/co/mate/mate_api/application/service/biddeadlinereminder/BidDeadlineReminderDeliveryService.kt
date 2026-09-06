package kr.co.mate.mate_api.application.service.biddeadlinereminder

import kr.co.mate.mate_api.application.port.out.biddeadlinereminder.BidDeadlineReminderCandidate
import kr.co.mate.mate_api.application.port.out.biddeadlinereminder.BidDeadlineReminderDeliveryPort
import kr.co.mate.mate_api.application.port.out.biddeadlinereminder.BidDeadlineReminderRecipient
import kr.co.mate.mate_api.application.port.out.biddeadlinereminder.BidDeadlineReminderSaveCommand
import kr.co.mate.mate_api.domain.biddeadlinereminder.BidDeadlineReminderEligibilityPolicy
import kr.co.mate.mate_api.domain.biddeadlinereminder.BidDeadlineReminderMessage
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.OffsetDateTime

/** 커밋된 묶음 결과다. continueCandidate=false는 규칙·공고가 바뀌거나 더 이상 도래 자격이 없어 이 실행의 후보를 종료함을 뜻한다. */
data class BidDeadlineReminderBatchResult(
    val inserted: Int,
    val excluded: Int,
    val continueCandidate: Boolean,
)

/** 계정→규칙→공고→등록 잠금 뒤 현재 시각·자격을 재확인하는 짧은 쓰기 트랜잭션을 소유한다. */
@Service
class BidDeadlineReminderDeliveryService(
    private val port: BidDeadlineReminderDeliveryPort,
    private val transactions: BidDeadlineReminderTransactions,
    private val clock: Clock,
) {
    /**
     * 선택된 페이지를 재확인하고 알림·전달 기록을 원자적으로 저장한다.
     * @param candidate 조회 당시 규칙 버전·마감이 포함된 후보
     * @param recipients 등록 인덱스 순서로 선택한 최대 200명. 잠금은 별도로 계정 ID 순으로 얻는다.
     * @param remainingMillis 전체 실행에서 남은 시간
     * @return 실제 커밋이 완료된 신규 수, 재확인 제외 수와 후보 지속 여부
     * @throws RuntimeException 저장·잠금·시간 제한·무결성 실패는 전체 묶음 롤백 후 전파한다.
     */
    fun deliver(
        candidate: BidDeadlineReminderCandidate,
        recipients: List<BidDeadlineReminderRecipient>,
        remainingMillis: Long,
    ): BidDeadlineReminderBatchResult =
        transactions.execute(false, remainingMillis) { budget ->
            require(recipients.size in 1..200)
            val accountIds = recipients.map { it.accountId }.distinct().sorted()
            // FK 충돌 순서와 기존 등록 요청 순서를 맞춘 뒤 규칙·공고·등록을 고정한다.
            val accounts = port.lockAccounts(accountIds, budget)
            val rule = port.lockRule(candidate.ruleId, budget)
            val notice = port.lockNotice(candidate.noticeId, budget)
            port.lockAlerts(candidate.noticeId, accounts, budget)
            val now = OffsetDateTime.now(clock)
            if (rule == null ||
                notice == null ||
                rule.deletedAt != null ||
                rule.revision != candidate.ruleRevision ||
                rule.interval.offsetMinutes != candidate.offsetMinutes ||
                notice.deadline?.isEqual(candidate.deadline) != true ||
                !notice.available ||
                !BidDeadlineReminderEligibilityPolicy.isDue(
                    notice.deadline,
                    notice.eligibleFrom,
                    rule.effectiveFrom,
                    rule.interval.offsetMinutes,
                    now,
                )
            ) {
                BidDeadlineReminderBatchResult(0, accountIds.size, false)
            } else {
                // 계정 KEY SHARE는 활성 상태를 고정하지 않으므로 현재 수신 자격은 마지막 조회로 확정한다.
                val eligible = port.findEligibleAccounts(candidate, accounts, now, budget)
                val message = BidDeadlineReminderMessage.create(candidate.noticeId, notice.title, candidate.deadline, rule.interval)
                val result = port.save(BidDeadlineReminderSaveCommand(candidate, rule, eligible, now, message), budget)
                BidDeadlineReminderBatchResult(result.inserted, accountIds.size - eligible.size, true)
            }
        }
}
