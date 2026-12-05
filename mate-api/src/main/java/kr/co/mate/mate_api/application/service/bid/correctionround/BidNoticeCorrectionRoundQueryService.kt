package kr.co.mate.mate_api.application.service.bid.correctionround

import kr.co.mate.mate_api.application.port.input.bid.correctionround.BidNoticeCorrectionRoundQuery
import kr.co.mate.mate_api.application.port.input.bid.correctionround.BidNoticeCorrectionRoundQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.correctionround.BidNoticeCorrectionRoundResult
import kr.co.mate.mate_api.application.port.out.bid.correctionround.BidNoticeCorrectionRoundQueryPort
import kr.co.mate.mate_api.application.service.bid.publication.BidNoticeUserPublicationGuard
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime

/** 기준 공고의 공개 여부를 확인한 뒤 같은 원본 공고번호의 공개 차수를 최신 차수부터 조합한다. */
@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
class BidNoticeCorrectionRoundQueryService(
    private val queryPort: BidNoticeCorrectionRoundQueryPort,
    private val publicationGuard: BidNoticeUserPublicationGuard,
    private val clock: Clock,
) : BidNoticeCorrectionRoundQueryUseCase {
    override fun get(query: BidNoticeCorrectionRoundQuery): BidNoticeCorrectionRoundResult {
        if (query.bidNoticeId <= 0) throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "공고 ID는 양수여야 합니다.")
        // 차수를 읽기 전에 기준 공고 공개를 확인해 미공개·삭제 공고를 공고 상세와 같은 404로 처리한다.
        publicationGuard.requirePublished(query.bidNoticeId)

        val rounds = BidNoticeCorrectionRoundOrder.newestFirst(queryPort.findPublicRounds(query.bidNoticeId))
        return BidNoticeCorrectionRoundResult(
            items =
                rounds.map { round ->
                    BidNoticeCorrectionRoundResult.Item(
                        bidNoticeId = round.bidNoticeId,
                        bidNtceNo = round.bidNtceNo,
                        bidNtceOrd = round.bidNtceOrd,
                        noticeChangedAt = round.noticeChangedAt.toServiceTime(),
                        changeReason = round.changeReason,
                        noticePublishedAt = round.noticePublishedAt.toServiceTime(),
                        current = round.bidNoticeId == query.bidNoticeId,
                    )
                },
        )
    }

    private fun OffsetDateTime?.toServiceTime() = this?.atZoneSameInstant(clock.zone)?.toLocalDateTime()
}
