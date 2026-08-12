package kr.co.mate.mate_api.application.service.bid.bidnoticelist.job

import kr.co.mate.mate_api.application.port.out.bid.bidnoticelist.result.BidNoticeListSourcePayloadResult
import kr.co.mate.mate_api.application.service.bid.attachment.NaraBidNoticeAttachmentUrlPolicy
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser.NaraBidNoticeDetailUrlPolicy
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser.NaraBidNoticeListDisplayMetadataNormalizer
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser.NaraBidNoticeListMetadataNormalizer
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser.NaraBidNoticeListPayloadParser
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPermanentException
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

class BidNoticeListSourcePayloadPreparationServiceTest {
    private val jsonMapper = JsonMapper.builder().build()
    private val clock = Clock.fixed(Instant.parse("2026-07-15T00:00:00Z"), ZoneOffset.UTC)
    private val service =
        BidNoticeListSourcePayloadPreparationService(
            NaraBidNoticeListPayloadParser(
                NaraBidNoticeAttachmentUrlPolicy(),
                NaraBidNoticeListMetadataNormalizer(NaraBidNoticeDetailUrlPolicy()),
                NaraBidNoticeListDisplayMetadataNormalizer(),
            ),
            clock,
        )

    @Test
    @DisplayName("응답 전체 오류는 영구 예외가 아니라 원자적 실패 확정용 준비 결과로 만든다")
    fun prepare_invalidEnvelope_returnsBatchFailure() {
        val result = service.prepare(sourcePayload(payload = "{}", itemCount = 3), BidType.CONSTRUCTION)

        assertThat(result).isInstanceOf(BidNoticeListSourcePayloadPreparedResult.BatchFailure::class.java)
        val failure = result as BidNoticeListSourcePayloadPreparedResult.BatchFailure
        assertThat(failure.itemCount).isEqualTo(3)
        assertThat(failure.errorMessage).contains("INVALID_ENVELOPE")
    }

    @Test
    @DisplayName("저장된 item 수와 준비 결과 수가 다르면 시스템 불변식 오류로 중단한다")
    fun prepare_itemCountMismatch_throwsPermanentException() {
        val payload =
            """
            {
              "response": {
                "header": {"resultCode": "00", "resultMsg": "OK"},
                "body": {"items": {"item": [{}]}}
              }
            }
            """.trimIndent()

        assertThatThrownBy { service.prepare(sourcePayload(payload = payload, itemCount = 2), BidType.CONSTRUCTION) }
            .isInstanceOf(NaraSourcePayloadJobPermanentException::class.java)
    }

    @Test
    @DisplayName("정상 item의 공고 command와 첨부파일 교체 command는 같은 key로 함께 준비한다")
    fun prepare_validAttachment_buildsMatchingNoticeAndReplacement() {
        val payload =
            """
            {
              "response": {
                "header": {"resultCode": "00", "resultMsg": "OK"},
                "body": {"items": {"item": [{
                  "bidNtceNo":"2026000001",
                  "bidNtceOrd":"00",
                  "bidNtceNm":"첨부 공고",
                  "bidNtceDt":"2026-08-01 10:00:00",
                  "bidQlfctRgstDt":"2026-08-01 18:00:00",
                  "cntrctCnclsMthdNm":"제한경쟁",
                  "ntceKindNm":"등록공고",
                  "rgstDt":"2026-08-01 10:00:00",
                  "ntceSpecFileNm4":"공고.pdf",
                  "ntceSpecDocUrl4":"https://www.g2b.go.kr/pn/pnp/pnpe/UntyAtchFile/downloadFile.do?bidPbancNo=2026000001&bidPbancOrd=00&fileSeq=77"
                }]}}
              }
            }
            """.trimIndent()

        val result = service.prepare(sourcePayload(payload = payload, itemCount = 1), BidType.CONSTRUCTION)

        assertThat(result).isInstanceOf(BidNoticeListSourcePayloadPreparedResult.Page::class.java)
        val page = result as BidNoticeListSourcePayloadPreparedResult.Page
        assertThat(page.upsertCommands).hasSize(1)
        assertThat(page.attachmentReplacements).hasSize(1)
        assertThat(page.attachmentReplacements.single().noticeKey).isEqualTo(page.upsertCommands.single().key)
        val attachment =
            page.attachmentReplacements
                .single()
                .attachments
                .single()
        assertThat(attachment.fileOrder).isEqualTo(4)
        assertThat(attachment.fileName).isEqualTo("공고.pdf")
        assertThat(attachment.fileUrl).contains("fileSeq=77")
    }

    private fun sourcePayload(
        payload: String,
        itemCount: Int,
    ): BidNoticeListSourcePayloadResult =
        BidNoticeListSourcePayloadResult(
            id = 11L,
            processingJobId = 101L,
            requestKey = "request-key",
            payloadJson = jsonMapper.readTree(payload),
            itemCount = itemCount,
            collectionRunId = null,
            collectionOperation = null,
            duplicate = true,
        )
}
