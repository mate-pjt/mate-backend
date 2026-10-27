package kr.co.mate.mate_api.application.service.bid.bidnoticelist.job

import kr.co.mate.mate_api.application.port.out.bid.bidnoticelist.BidNoticeConstructionCapabilityIndustryReferenceData
import kr.co.mate.mate_api.application.port.out.bid.bidnoticelist.BidNoticeConstructionCapabilityIndustryReferencePort
import kr.co.mate.mate_api.application.port.out.bid.bidnoticelist.result.BidNoticeListSourcePayloadResult
import kr.co.mate.mate_api.application.service.bid.attachment.NaraBidNoticeAttachmentUrlPolicy
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.BidNoticeConstructionCapabilityIndustryResolver
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.BidNoticeConstructionCapabilityLimitPreparationService
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser.NaraBidNoticeConstructionCapabilityLimitParser
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser.NaraBidNoticeDetailUrlPolicy
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser.NaraBidNoticeListDisplayMetadataNormalizer
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser.NaraBidNoticeListMetadataNormalizer
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser.NaraBidNoticeListPayloadParser
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser.NaraBidNoticeOfficialMetadataNormalizer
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
                NaraBidNoticeOfficialMetadataNormalizer(),
            ),
            BidNoticeConstructionCapabilityLimitPreparationService(
                NaraBidNoticeConstructionCapabilityLimitParser(),
                BidNoticeConstructionCapabilityIndustryResolver(
                    BidNoticeConstructionCapabilityIndustryReferencePort {
                        BidNoticeConstructionCapabilityIndustryReferenceData.EMPTY
                    },
                ),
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
        assertThat(page.upsertCommands.single().contractMethodDetailSourcePayloadId).isEqualTo(11L)
        assertThat(page.upsertCommands.single().contractMethodRaw).isEqualTo("제한경쟁")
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
        assertThat(page.constructionCapabilityLimitReplacements.single().limits).isEmpty()
    }

    @Test
    @DisplayName("시공능력 목록 entry 하나가 잘못되면 공고 본문과 첨부와 제한 모두 준비하지 않는다")
    fun prepare_malformedCapabilityEntry_excludesWholeNoticeItem() {
        val payload =
            validPayload(
                """"cnstrtnAbltyEvlAmtList":"[1^토공사업^0045^100][1^깨진업종^0046^-1]"""",
            )

        val result =
            service.prepare(sourcePayload(payload = payload, itemCount = 1), BidType.CONSTRUCTION)
                as BidNoticeListSourcePayloadPreparedResult.Page

        assertThat(result.parseResult.parsedItems).isEmpty()
        assertThat(
            result.parseResult.itemFailures
                .single()
                .errorField,
        ).isEqualTo("cnstrtnAbltyEvlAmtList")
        assertThat(result.upsertCommands).isEmpty()
        assertThat(result.attachmentReplacements).isEmpty()
        assertThat(result.constructionCapabilityLimitReplacements).isEmpty()
    }

    @Test
    @DisplayName("정상 시공능력 목록은 원문 group과 group별 순서로 공고와 함께 준비한다")
    fun prepare_validCapabilityList_buildsAtomicReplacement() {
        val payload =
            validPayload(
                """"cnstrtnAbltyEvlAmtList":"[1^토공사업^0045^100][1^포장공사업^0046^200][2^철강구조물공사업^4998^300]"""",
            )

        val result =
            service.prepare(sourcePayload(payload = payload, itemCount = 1), BidType.CONSTRUCTION)
                as BidNoticeListSourcePayloadPreparedResult.Page

        val replacement = result.constructionCapabilityLimitReplacements.single()
        assertThat(replacement.noticeKey).isEqualTo(result.upsertCommands.single().key)
        assertThat(replacement.limits.map { it.groupNo to it.sequenceNo })
            .containsExactly(1 to 1, 1 to 2, 2 to 1)
    }

    @Test
    @DisplayName("separator뿐인 업종명은 기존 공고 item failure로 안전하게 변환한다")
    fun prepare_punctuationOnlyIndustryName_returnsItemFailure() {
        val result =
            service.prepare(
                sourcePayload(validPayload(""""cnstrtnAbltyEvlAmtList":"[1^ㆍ · .^0045^100]""""), 1),
                BidType.CONSTRUCTION,
            ) as BidNoticeListSourcePayloadPreparedResult.Page

        assertThat(
            result.parseResult.itemFailures
                .single()
                .errorCode.name,
        ).isEqualTo("INVALID_CONSTRUCTION_CAPABILITY_LIMIT")
        assertThat(result.upsertCommands).isEmpty()
    }

    @Test
    @DisplayName("malformed nested limit은 그 notice만 제외하고 다른 정상 notice는 계속 준비한다")
    fun prepare_oneMalformedAndOneValidNotice_preservesOtherNotice() {
        val malformed = validItemWithCapabilityList("[1^깨진업종^0045^-1]")
        val valid = validItemWithCapabilityList("[1^정상업종^0046^200]").replace("2026000001", "2026000002")
        val payload =
            """
            {
              "response": {
                "header": {"resultCode": "00", "resultMsg": "OK"},
                "body": {"items": {"item": [$malformed,$valid]}}
              }
            }
            """.trimIndent()

        val result =
            service.prepare(sourcePayload(payload, 2), BidType.CONSTRUCTION)
                as BidNoticeListSourcePayloadPreparedResult.Page

        assertThat(result.parseResult.itemFailures).hasSize(1)
        assertThat(result.upsertCommands.map { it.bidNtceNo }).containsExactly("2026000002")
        assertThat(result.constructionCapabilityLimitReplacements.single().limits).hasSize(1)
    }

    @Test
    @DisplayName("같은 공고 원본 버전의 시공능력 목록이 다르면 원자적 conflict다")
    fun prepare_sameVersionDifferentCapabilityLimits_throwsPermanentException() {
        val first = validItemWithCapabilityList("[1^토공사업^0045^100]")
        val second = validItemWithCapabilityList("[1^토공사업^0045^200]")
        val payload =
            """
            {
              "response": {
                "header": {"resultCode": "00", "resultMsg": "OK"},
                "body": {"items": {"item": [$first,$second]}}
              }
            }
            """.trimIndent()

        assertThatThrownBy { service.prepare(sourcePayload(payload = payload, itemCount = 2), BidType.CONSTRUCTION) }
            .isInstanceOf(NaraSourcePayloadJobPermanentException::class.java)
            .hasMessageContaining("같은 버전")
    }

    @Test
    fun prepare_sameVersionDifferentContractRaw_rejectsConflictBeforeAddingProvenance() {
        val first = validItemJson("\"cnstrtnAbltyEvlAmtList\":null")
        val second = first.replace("제한경쟁", "  제한경쟁  ")
        val payload =
            """
            {"response":{"header":{"resultCode":"00","resultMsg":"OK"},
            "body":{"items":{"item":[$first,$second]}}}}
            """.trimIndent()
        assertThatThrownBy { service.prepare(sourcePayload(payload, 2), BidType.CONSTRUCTION) }
            .isInstanceOf(NaraSourcePayloadJobPermanentException::class.java)
            .hasMessageContaining("같은 버전")
    }

    private fun validPayload(extraField: String): String =
        """
        {
          "response": {
            "header": {"resultCode": "00", "resultMsg": "OK"},
            "body": {"items": {"item": ${validItemJson(extraField)}}}
          }
        }
        """.trimIndent()

    private fun validItemWithCapabilityList(capabilityList: String): String =
        validItemJson(""""cnstrtnAbltyEvlAmtList":"$capabilityList"""")

    private fun validItemJson(extraField: String): String =
        """
        {
          "bidNtceNo":"2026000001",
          "bidNtceOrd":"00",
          "bidNtceNm":"시공능력 공고",
          "bidNtceDt":"2026-08-01 10:00:00",
          "cntrctCnclsMthdNm":"제한경쟁",
          "ntceKindNm":"등록공고",
          "rgstDt":"2026-08-01 10:00:00",
          $extraField
        }
        """.trimIndent()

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
