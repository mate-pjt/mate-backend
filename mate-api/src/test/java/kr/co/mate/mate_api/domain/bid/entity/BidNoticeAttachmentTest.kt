package kr.co.mate.mate_api.domain.bid.entity

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class BidNoticeAttachmentTest {
    @Nested
    @DisplayName("생성")
    inner class Create {
        @DisplayName("BidNotice와 파일 정보로 첨부파일을 생성한다")
        @Test
        fun withBidNoticeAndFileInfo_success() {
            val bidNotice = createBidNotice()

            val attachment =
                BidNoticeAttachment(
                    bidNotice = bidNotice,
                    fileName = "공고문.pdf",
                    fileUrl = "https://example.com/files/notice.pdf",
                )

            assertThat(attachment.bidNotice).isEqualTo(bidNotice)
            assertThat(attachment.fileName).isEqualTo("공고문.pdf")
            assertThat(attachment.fileUrl).isEqualTo("https://example.com/files/notice.pdf")
            assertThat(attachment.id).isNull()
        }
    }

    private fun createBidNotice(): BidNotice =
        BidNotice(
            bidNtceNo = "202605190001",
            bidNtceOrd = "00",
            noticeName = "테스트 공고",
        )
}
