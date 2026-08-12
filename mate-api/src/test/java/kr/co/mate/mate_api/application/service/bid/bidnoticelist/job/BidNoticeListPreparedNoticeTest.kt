package kr.co.mate.mate_api.application.service.bid.bidnoticelist.job

import kr.co.mate.mate_api.application.service.bid.BidNoticeSourceVersionConflictException
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser.NaraBidNoticeListParsedAttachment
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser.NaraBidNoticeListParsedItem
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.ContractMethod
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import tools.jackson.databind.json.JsonMapper
import java.time.OffsetDateTime

class BidNoticeListPreparedNoticeTest {
    private val jsonMapper = JsonMapper.builder().build()

    @Test
    @DisplayName("parsed item의 공고 key와 첨부파일 목록을 하나의 준비 결과로 보존한다")
    fun toPreparedNotice_withAttachments_preservesNoticeAndAttachments() {
        val parsed = parsedItem("B-2", VERSION_1, listOf(attachment(10, "마지막.pdf", 99)))

        val result = parsed.toPreparedNotice()

        assertThat(result.upsertCommand.key.bidNtceNo).isEqualTo("B-2")
        assertThat(result.attachmentReplacement.noticeKey).isEqualTo(result.upsertCommand.key)
        val attachment = result.attachmentReplacement.attachments.single()
        assertThat(attachment.fileOrder).isEqualTo(10)
        assertThat(attachment.fileName).isEqualTo("마지막.pdf")
        assertThat(attachment.fileUrl).contains("fileSeq=99")
    }

    @Test
    @DisplayName("같은 공고 key는 가장 최신 버전의 공고와 첨부파일을 함께 선택한다")
    fun consolidatePreparedNotices_sameKey_selectsLatestWholeResult() {
        val older = parsedItem("B-1", VERSION_1, listOf(attachment(1, "과거.pdf", 1))).toPreparedNotice()
        val latest = parsedItem("B-1", VERSION_2, listOf(attachment(2, "최신.pdf", 2))).toPreparedNotice()

        val result = listOf(latest, older).consolidatePreparedNotices().single()

        assertThat(result.upsertCommand.sourceVersionAt).isEqualTo(VERSION_2)
        assertThat(
            result.attachmentReplacement.attachments
                .single()
                .fileName,
        ).isEqualTo("최신.pdf")
    }

    @Test
    @DisplayName("같은 공고·같은 버전의 공고 내용이 같아도 첨부파일이 다르면 충돌로 중단한다")
    fun consolidatePreparedNotices_sameVersionDifferentAttachments_throwsConflict() {
        val first = parsedItem("B-1", VERSION_1, listOf(attachment(1, "첫.pdf", 1))).toPreparedNotice()
        val second = parsedItem("B-1", VERSION_1, listOf(attachment(1, "둘.pdf", 2))).toPreparedNotice()

        assertThatThrownBy { listOf(first, second).consolidatePreparedNotices() }
            .isInstanceOf(BidNoticeSourceVersionConflictException::class.java)
            .hasMessageContaining("첨부파일 목록")
    }

    @Test
    @DisplayName("같은 공고·같은 버전인데 상태·정정 정보가 다르면 충돌로 중단한다")
    fun consolidatePreparedNotices_sameVersionDifferentChangeMetadata_throwsConflict() {
        val first =
            parsedItem(
                "B-1",
                VERSION_1,
                status = BidNoticeStatus.MODIFIED,
                noticeChangedAt = VERSION_1,
                changeReason = "첫 사유",
            ).toPreparedNotice()
        val second =
            parsedItem(
                "B-1",
                VERSION_1,
                status = BidNoticeStatus.CANCELLED,
                noticeChangedAt = VERSION_1,
                changeReason = "둘 사유",
            ).toPreparedNotice()

        assertThatThrownBy { listOf(first, second).consolidatePreparedNotices() }
            .isInstanceOf(BidNoticeSourceVersionConflictException::class.java)
            .hasMessageContaining("같은 원본 버전")
            .hasMessageContaining("bidNtceNo=B-1")
    }

    @Test
    @DisplayName("같은 공고·같은 버전·같은 첨부파일의 중복 item은 하나로 수렴한다")
    fun consolidatePreparedNotices_identicalDuplicates_returnsSingleResult() {
        val prepared = parsedItem("B-1", VERSION_1, listOf(attachment(1, "동일.pdf", 1))).toPreparedNotice()

        val result = listOf(prepared, prepared).consolidatePreparedNotices()

        assertThat(result).containsExactly(prepared)
    }

    @Test
    @DisplayName("서로 다른 공고 결과는 공고번호와 차수 순으로 안정 정렬한다")
    fun consolidatePreparedNotices_differentKeys_sortsByNoticeKey() {
        val second = parsedItem("B-2", VERSION_1).toPreparedNotice()
        val firstOrderOne = parsedItem("B-1", VERSION_1, order = "01").toPreparedNotice()
        val firstOrderZero = parsedItem("B-1", VERSION_1, order = "00").toPreparedNotice()

        val result = listOf(second, firstOrderOne, firstOrderZero).consolidatePreparedNotices()

        assertThat(result.map { "${it.upsertCommand.key.bidNtceNo}:${it.upsertCommand.key.bidNtceOrd}" })
            .containsExactly("B-1:00", "B-1:01", "B-2:00")
    }

    private fun parsedItem(
        bidNtceNo: String,
        version: OffsetDateTime,
        attachments: List<NaraBidNoticeListParsedAttachment> = emptyList(),
        order: String = "00",
        status: BidNoticeStatus = BidNoticeStatus.NORMAL,
        noticeChangedAt: OffsetDateTime? = null,
        changeReason: String? = null,
    ): NaraBidNoticeListParsedItem =
        NaraBidNoticeListParsedItem(
            itemIndex = 0,
            bidNtceNo = bidNtceNo,
            bidNtceOrd = order,
            bidType = BidType.CONSTRUCTION,
            sourceVersionAt = version,
            noticeName = "공고",
            noticePublishedAt = version,
            qualificationRegistrationDeadlineAt = null,
            contractMethod = ContractMethod.GENERAL,
            successfulBidMethod = null,
            status = status,
            noticeChangedAt = noticeChangedAt,
            changeReason = changeReason,
            sourceItemKey = "$bidNtceNo:$order",
            attachments = attachments,
            rawItemJson =
                jsonMapper.readTree(
                    """{"bidNtceNo":"$bidNtceNo","bidNtceOrd":"$order","bidNtceNm":"공고"}""",
                ),
        )

    private fun attachment(
        fileOrder: Int,
        fileName: String,
        fileSeq: Int,
    ): NaraBidNoticeListParsedAttachment =
        NaraBidNoticeListParsedAttachment(
            fileOrder = fileOrder,
            fileName = fileName,
            fileUrl = validUrl(fileSeq),
        )

    private fun validUrl(fileSeq: Int): String =
        "https://www.g2b.go.kr/pn/pnp/pnpe/UntyAtchFile/downloadFile.do" +
            "?bidPbancNo=B-1&bidPbancOrd=00&fileSeq=$fileSeq"

    companion object {
        private val VERSION_1 = OffsetDateTime.parse("2026-08-01T10:00:00+09:00")
        private val VERSION_2 = OffsetDateTime.parse("2026-08-02T10:00:00+09:00")
    }
}
