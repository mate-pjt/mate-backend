package kr.co.mate.mate_api.application.service.bid.attachment

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAttachmentPreviewType
import kr.co.mate.mate_api.global.config.properties.BidNoticeAttachmentContentProperties
import org.springframework.stereotype.Component
import java.util.Locale

/** 첨부파일명으로 미리보기 유형, 안전한 MIME과 inline 크기 제한을 일관되게 결정한다. */
@Component
class BidNoticeAttachmentContentPolicy(
    private val properties: BidNoticeAttachmentContentProperties,
) {
    /** 목록과 본문 API가 함께 사용하는 파일 형식 정책을 반환한다. */
    fun resolve(fileName: String): Decision =
        when (fileName.substringAfterLast('.', missingDelimiterValue = "").lowercase(Locale.ROOT)) {
            "pdf" -> Decision(BidNoticeAttachmentPreviewType.PDF, "application/pdf", properties.pdfPreviewMaxBytes)
            "png" -> Decision(BidNoticeAttachmentPreviewType.IMAGE, "image/png", properties.imagePreviewMaxBytes)
            "jpg", "jpeg" -> Decision(BidNoticeAttachmentPreviewType.IMAGE, "image/jpeg", properties.imagePreviewMaxBytes)
            "webp" -> Decision(BidNoticeAttachmentPreviewType.IMAGE, "image/webp", properties.imagePreviewMaxBytes)
            "hwpx" -> Decision(BidNoticeAttachmentPreviewType.HWPX, "application/vnd.hancom.hwpx", properties.hwpxPreviewMaxBytes)
            "xlsx" ->
                Decision(
                    BidNoticeAttachmentPreviewType.SPREADSHEET,
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                    properties.spreadsheetPreviewMaxBytes,
                )
            else -> Decision(BidNoticeAttachmentPreviewType.NONE, "application/octet-stream", null)
        }

    /** 파일 형식에 따라 Backend가 안전하게 구성할 본문 응답 정책이다. */
    data class Decision(
        val previewType: BidNoticeAttachmentPreviewType,
        val contentType: String,
        val inlineMaxBytes: Long?,
    )
}
