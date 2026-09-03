package kr.co.mate.mate_api.application.service.bid.publication

import kr.co.mate.mate_api.application.port.out.bid.publication.BidNoticeUserPublicationReadPort
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Component

/** 사용자 공고 조회가 공개 준비 상태를 노출하지 않고 동일한 404 경계를 사용하게 한다. */
@Component
class BidNoticeUserPublicationGuard(
    private val publicationReadPort: BidNoticeUserPublicationReadPort,
) {
    /**
     * 삭제되지 않은 공고의 사용자 공개 사실이 존재하는지 확인한다.
     *
     * 공고 미존재·삭제·미공개는 모두 같은 공고 없음 오류로 처리해 내부 수집 준비 상태를 구분할 수 없게 한다.
     *
     * @param bidNoticeId 사용자가 조회하려는 서버 내부 공고 ID
     * @throws MateException 사용자에게 공개된 활성 공고가 아닌 경우
     */
    fun requirePublished(bidNoticeId: Long) {
        if (!publicationReadPort.isPublished(bidNoticeId)) {
            throw MateException(
                GlobalErrorCode.RESOURCE_NOT_FOUND,
                "입찰공고를 찾을 수 없습니다. id=$bidNoticeId",
            )
        }
    }
}
