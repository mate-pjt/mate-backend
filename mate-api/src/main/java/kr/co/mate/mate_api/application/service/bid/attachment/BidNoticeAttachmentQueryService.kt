package kr.co.mate.mate_api.application.service.bid.attachment

import kr.co.mate.mate_api.application.port.input.bid.attachment.BidNoticeAttachmentListResult
import kr.co.mate.mate_api.application.port.input.bid.attachment.BidNoticeAttachmentQuery
import kr.co.mate.mate_api.application.port.input.bid.attachment.BidNoticeAttachmentQueryUseCase
import kr.co.mate.mate_api.application.port.out.bid.attachment.BidNoticeAttachmentQueryPort
import kr.co.mate.mate_api.application.service.bid.publication.BidNoticeUserPublicationGuard
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** 활성 공고의 일반 첨부파일 목록을 공통 파일 형식 정책과 함께 사용자 결과로 변환한다. */
@Service
@Transactional(readOnly = true)
class BidNoticeAttachmentQueryService(
    private val queryPort: BidNoticeAttachmentQueryPort,
    private val contentPolicy: BidNoticeAttachmentContentPolicy,
    private val publicationGuard: BidNoticeUserPublicationGuard,
) : BidNoticeAttachmentQueryUseCase {
    /** 원천 URL을 노출하지 않고 파일 표시 정보와 미리보기 유형만 반환한다. */
    override fun get(query: BidNoticeAttachmentQuery): BidNoticeAttachmentListResult {
        if (query.bidNoticeId <= 0) throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "공고 ID는 양수여야 합니다.")
        // 첨부 메타데이터를 읽기 전에 공고 공개를 확인해 미공개 공고를 빈 첨부 목록과 구분할 수 없게 한다.
        publicationGuard.requirePublished(query.bidNoticeId)
        val result =
            queryPort.findByBidNoticeId(query.bidNoticeId)
                ?: throw MateException(GlobalErrorCode.RESOURCE_NOT_FOUND, "입찰공고를 찾을 수 없습니다. id=${query.bidNoticeId}")
        return BidNoticeAttachmentListResult(
            bidNoticeId = result.bidNoticeId,
            attachments =
                result.attachments.map { attachment ->
                    BidNoticeAttachmentListResult.Item(
                        attachmentId = attachment.attachmentId,
                        fileOrder = attachment.fileOrder,
                        fileName = attachment.fileName,
                        previewType = contentPolicy.resolve(attachment.fileName).previewType,
                    )
                },
        )
    }
}
