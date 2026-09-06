package kr.co.mate.mate_api.application.service.biddeadlinereminder

import kr.co.mate.mate_api.application.port.out.biddeadlinereminder.BidDeadlineReminderCandidate
import kr.co.mate.mate_api.application.port.out.biddeadlinereminder.BidDeadlineReminderCandidatePort
import kr.co.mate.mate_api.application.port.out.biddeadlinereminder.BidDeadlineReminderRecipient
import kr.co.mate.mate_api.global.config.properties.BidDeadlineReminderProperties
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.OffsetDateTime

/** 각 조회에 독립 읽기 전용 트랜잭션과 현재 업무 시각을 제공한다. */
@Service
class BidDeadlineReminderCandidateQueryService(
    private val port: BidDeadlineReminderCandidatePort,
    private val transactions: BidDeadlineReminderTransactions,
    private val properties: BidDeadlineReminderProperties,
    private val clock: Clock,
) {
    /**
     * 다음 공고·규칙 후보를 한 개 조회한다.
     * @param after 이전 후보 마지막 키. null은 처음부터다.
     * @param remainingMillis 실행의 남은 시간
     * @return 후보 또는 더 이상 없으면 null
     * @throws RuntimeException 조회 실패·예산 소진 시 실패한다.
     */
    fun next(
        after: BidDeadlineReminderCandidate?,
        remainingMillis: Long,
    ): BidDeadlineReminderCandidate? =
        transactions
            .execute(true, remainingMillis) { budget ->
                listOfNotNull(port.findNext(OffsetDateTime.now(clock), after, budget))
            }.firstOrNull()

    /**
     * 등록 인덱스의 다음 수신자 페이지를 조회한다.
     * @param candidate 현재 공고·규칙 후보
     * @param after 이전 선택 페이지의 마지막 등록 키
     * @param remainingMillis 실행의 남은 시간
     * @return 최대 설정 묶음 크기의 페이지. 빈 목록은 현재 남은 대상이 없다는 뜻이다.
     * @throws RuntimeException 조회 실패·예산 소진 시 실패한다.
     */
    fun recipients(
        candidate: BidDeadlineReminderCandidate,
        after: BidDeadlineReminderRecipient?,
        remainingMillis: Long,
    ): List<BidDeadlineReminderRecipient> =
        transactions.execute(true, remainingMillis) { budget ->
            port.findRecipients(candidate, OffsetDateTime.now(clock), after, properties.recipientBatchSize, budget)
        }
}
