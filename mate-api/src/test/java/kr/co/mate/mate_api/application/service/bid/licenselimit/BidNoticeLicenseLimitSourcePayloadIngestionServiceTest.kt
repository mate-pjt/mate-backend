package kr.co.mate.mate_api.application.service.bid.licenselimit

import kr.co.mate.mate_api.application.port.input.bid.licenselimit.BidNoticeLicenseLimitSourcePayloadIngestCommand
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.BidNoticeLicenseLimitSourcePayloadPort
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitNormalizeCommand
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitSourcePayloadInsertCommand
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitSourcePayloadMarkFailedCommand
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.result.BidNoticeLicenseLimitNormalizeResult
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.result.BidNoticeLicenseLimitSourcePayloadResult
import kr.co.mate.mate_api.application.service.bid.licenselimit.parser.NaraBidNoticeLicenseLimitPayloadParser
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeLicenseLimitRequestScope
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeLicenseLimitSourcePayloadStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId

class BidNoticeLicenseLimitSourcePayloadIngestionServiceTest {
    private val jsonMapper = JsonMapper.builder().build()

    @Test
    @DisplayName("신규 원문 JSON 저장 데이터는 저장 후 파싱 결과를 normalize command로 전달한다")
    fun ingest_newPayload_normalizesParsedItems() {
        val port = FakePort(insertResult = sourcePayloadResult())
        val service = service(port)

        val result = service.ingest(command(payloadJson = validPayload()))

        assertThat(port.insertCommand?.requestKey).isEqualTo(REQUEST_KEY)
        assertThat(port.insertCommand?.itemCount).isEqualTo(1)
        assertThat(port.normalizeCommand?.sourcePayloadId).isEqualTo(10)
        assertThat(port.normalizeCommand?.parsedItems).hasSize(1)
        assertThat(
            port.normalizeCommand
                ?.parsedItems
                ?.single()
                ?.requiredLicense
                ?.code,
        ).isEqualTo("0037")
        assertThat(
            port.normalizeCommand
                ?.parsedItems
                ?.single()
                ?.allowedIndustries
                ?.map { it.code },
        ).containsExactly("0036")
        assertThat(result.status).isEqualTo(BidNoticeLicenseLimitSourcePayloadStatus.PROCESSED)
        assertThat(result.normalizedRequirementCount).isEqualTo(1)
        assertThat(result.duplicate).isFalse()
    }

    @Test
    @DisplayName("처리 완료된 duplicate payload는 parser와 normalize를 다시 실행하지 않는다")
    fun ingest_processedDuplicate_returnsExistingResult() {
        val port =
            FakePort(
                insertResult =
                    sourcePayloadResult(
                        status = BidNoticeLicenseLimitSourcePayloadStatus.PROCESSED,
                        duplicate = true,
                        succeededItemCount = 1,
                    ),
            )
        val service = service(port)

        val result = service.ingest(command(payloadJson = validPayload()))

        assertThat(port.normalizeCommand).isNull()
        assertThat(port.markFailedCommand).isNull()
        assertThat(result.status).isEqualTo(BidNoticeLicenseLimitSourcePayloadStatus.PROCESSED)
        assertThat(result.succeededItemCount).isEqualTo(1)
        assertThat(result.duplicate).isTrue()
    }

    @Test
    @DisplayName("RECEIVED duplicate payload는 저장된 payloadJson으로 재처리한다")
    fun ingest_receivedDuplicate_reprocessesSavedPayload() {
        val savedPayload = validPayload(licenseName = "정보통신공사업/0036")
        val port =
            FakePort(
                insertResult =
                    sourcePayloadResult(
                        payloadJson = savedPayload,
                        status = BidNoticeLicenseLimitSourcePayloadStatus.RECEIVED,
                        duplicate = true,
                    ),
            )
        val service = service(port)

        val result = service.ingest(command(payloadJson = validPayload(licenseName = "전기공사업/0037")))

        assertThat(
            port.normalizeCommand
                ?.parsedItems
                ?.single()
                ?.requiredLicense
                ?.code,
        ).isEqualTo("0036")
        assertThat(result.duplicate).isTrue()
    }

    @Test
    @DisplayName("batch parse failure는 원문 JSON 저장 데이터를 failed로 표시한다")
    fun ingest_batchParseFailure_marksBatchFailed() {
        val invalidPayload = jsonMapper.readTree("""{"response":{"body":{}}}""")
        val port =
            FakePort(
                insertResult = sourcePayloadResult(payloadJson = invalidPayload),
                markFailedResult =
                    sourcePayloadResult(
                        status = BidNoticeLicenseLimitSourcePayloadStatus.FAILED,
                        failedItemCount = 0,
                        errorMessage = "나라장터 면허제한 응답 header가 없습니다.",
                    ),
            )
        val service = service(port)

        val result = service.ingest(command(payloadJson = invalidPayload))

        assertThat(port.normalizeCommand).isNull()
        assertThat(port.markFailedCommand?.id).isEqualTo(10)
        assertThat(port.markFailedCommand?.itemCount).isZero()
        assertThat(result.status).isEqualTo(BidNoticeLicenseLimitSourcePayloadStatus.FAILED)
    }

    @Test
    @DisplayName("WINDOW 요청은 기준 공고번호 없이 저장 command로 전달할 수 있다")
    fun ingest_windowRequest_allowsMissingBidNoticeKey() {
        val port = FakePort(insertResult = sourcePayloadResult(bidNtceNo = null, bidNtceOrd = null))
        val service = service(port)

        service.ingest(
            command(
                payloadJson = validPayload(),
                bidNtceNo = null,
                bidNtceOrd = null,
                requestScope = BidNoticeLicenseLimitRequestScope.WINDOW,
                collectionRunId = 101,
                collectionOperation = NaraCollectionRunOperation.LICENSE_LIMIT,
            ),
        )

        assertThat(port.insertCommand?.bidNtceNo).isNull()
        assertThat(port.insertCommand?.bidNtceOrd).isNull()
        assertThat(port.insertCommand?.requestScope).isEqualTo(BidNoticeLicenseLimitRequestScope.WINDOW)
        assertThat(port.insertCommand?.collectionRunId).isEqualTo(101)
        assertThat(port.insertCommand?.collectionOperation).isEqualTo(NaraCollectionRunOperation.LICENSE_LIMIT)
    }

    @Test
    @DisplayName("BID_NOTICE 요청은 기준 공고번호와 공고차수를 반드시 요구한다")
    fun ingest_bidNoticeRequestWithoutBidNoticeKey_throwsInvalidInput() {
        val port = FakePort(insertResult = sourcePayloadResult())
        val service = service(port)

        assertThatThrownBy {
            service.ingest(
                command(
                    payloadJson = validPayload(),
                    bidNtceNo = null,
                    bidNtceOrd = null,
                    requestScope = BidNoticeLicenseLimitRequestScope.BID_NOTICE,
                ),
            )
        }.isInstanceOf(MateException::class.java)

        assertThat(port.insertCommand).isNull()
    }

    @Test
    @DisplayName("면허제한 원문 JSON 저장은 collectionOperation으로 LICENSE_LIMIT만 허용한다")
    fun ingest_collectionOperationNotLicenseLimit_throwsInvalidInput() {
        val port = FakePort(insertResult = sourcePayloadResult())
        val service = service(port)

        assertThatThrownBy {
            service.ingest(
                command(
                    payloadJson = validPayload(),
                    collectionRunId = 101,
                    collectionOperation = NaraCollectionRunOperation.BID_NOTICE_LIST,
                ),
            )
        }.isInstanceOf(MateException::class.java)

        assertThat(port.insertCommand).isNull()
    }

    @Test
    @DisplayName("collectionRunId와 collectionOperation 중 하나만 있으면 입력 오류로 거부한다")
    fun ingest_incompleteCollectionRunContext_throwsInvalidInput() {
        val port = FakePort(insertResult = sourcePayloadResult())
        val service = service(port)

        assertThatThrownBy {
            service.ingest(
                command(
                    payloadJson = validPayload(),
                    bidNtceNo = null,
                    bidNtceOrd = null,
                    requestScope = BidNoticeLicenseLimitRequestScope.WINDOW,
                    collectionRunId = 101,
                ),
            )
        }.isInstanceOf(MateException::class.java)

        assertThat(port.insertCommand).isNull()
    }

    @Test
    @DisplayName("WINDOW 요청은 수집 실행 정보가 없으면 입력 오류로 거부한다")
    fun ingest_windowRequestWithoutCollectionRunContext_throwsInvalidInput() {
        val port = FakePort(insertResult = sourcePayloadResult())
        val service = service(port)

        assertThatThrownBy {
            service.ingest(
                command(
                    payloadJson = validPayload(),
                    bidNtceNo = null,
                    bidNtceOrd = null,
                    requestScope = BidNoticeLicenseLimitRequestScope.WINDOW,
                ),
            )
        }.isInstanceOf(MateException::class.java)

        assertThat(port.insertCommand).isNull()
    }

    private class FakePort(
        private val insertResult: BidNoticeLicenseLimitSourcePayloadResult,
        private val normalizeResult: BidNoticeLicenseLimitNormalizeResult =
            BidNoticeLicenseLimitNormalizeResult(
                sourcePayloadId = 10,
                requestKey = REQUEST_KEY,
                status = BidNoticeLicenseLimitSourcePayloadStatus.PROCESSED,
                itemCount = 1,
                succeededItemCount = 1,
                failedItemCount = 0,
                normalizedGroupCount = 1,
                normalizedRequirementCount = 1,
                normalizedAllowedIndustryCount = 1,
                indexedIndustryCount = 2,
            ),
        private val markFailedResult: BidNoticeLicenseLimitSourcePayloadResult = insertResult,
    ) : BidNoticeLicenseLimitSourcePayloadPort {
        var insertCommand: BidNoticeLicenseLimitSourcePayloadInsertCommand? = null
        var normalizeCommand: BidNoticeLicenseLimitNormalizeCommand? = null
        var markFailedCommand: BidNoticeLicenseLimitSourcePayloadMarkFailedCommand? = null

        override fun insertIfAbsent(command: BidNoticeLicenseLimitSourcePayloadInsertCommand): BidNoticeLicenseLimitSourcePayloadResult {
            insertCommand = command
            return insertResult
        }

        override fun normalize(command: BidNoticeLicenseLimitNormalizeCommand): BidNoticeLicenseLimitNormalizeResult {
            normalizeCommand = command
            return normalizeResult
        }

        override fun markBatchFailed(
            command: BidNoticeLicenseLimitSourcePayloadMarkFailedCommand,
        ): BidNoticeLicenseLimitSourcePayloadResult {
            markFailedCommand = command
            return markFailedResult
        }
    }

    private fun service(port: BidNoticeLicenseLimitSourcePayloadPort): BidNoticeLicenseLimitSourcePayloadIngestionService =
        BidNoticeLicenseLimitSourcePayloadIngestionService(
            sourcePayloadPort = port,
            payloadParser = NaraBidNoticeLicenseLimitPayloadParser(),
            clock = FIXED_CLOCK,
        )

    private fun command(
        payloadJson: JsonNode,
        bidNtceNo: String? = BID_NTCE_NO,
        bidNtceOrd: String? = BID_NTCE_ORD,
        requestScope: BidNoticeLicenseLimitRequestScope = BidNoticeLicenseLimitRequestScope.BID_NOTICE,
        collectionRunId: Long? = null,
        collectionOperation: NaraCollectionRunOperation? = null,
    ): BidNoticeLicenseLimitSourcePayloadIngestCommand =
        BidNoticeLicenseLimitSourcePayloadIngestCommand(
            source = "NARA",
            operation = "getBidPblancListInfoLicenseLimit",
            requestKey = REQUEST_KEY,
            bidNtceNo = bidNtceNo,
            bidNtceOrd = bidNtceOrd,
            requestParams = jsonMapper.readTree("""{"pageNo":1}"""),
            payloadJson = payloadJson,
            fetchedAt = OffsetDateTime.parse("2026-07-05T10:30:00+09:00"),
            requestScope = requestScope,
            collectionRunId = collectionRunId,
            collectionOperation = collectionOperation,
        )

    private fun sourcePayloadResult(
        bidNtceNo: String? = BID_NTCE_NO,
        bidNtceOrd: String? = BID_NTCE_ORD,
        payloadJson: JsonNode = validPayload(),
        status: BidNoticeLicenseLimitSourcePayloadStatus = BidNoticeLicenseLimitSourcePayloadStatus.RECEIVED,
        duplicate: Boolean = false,
        succeededItemCount: Int = 0,
        failedItemCount: Int = 0,
        errorMessage: String? = null,
    ): BidNoticeLicenseLimitSourcePayloadResult =
        BidNoticeLicenseLimitSourcePayloadResult(
            id = 10,
            requestKey = REQUEST_KEY,
            bidNtceNo = bidNtceNo,
            bidNtceOrd = bidNtceOrd,
            requestParams = jsonMapper.readTree("""{"pageNo":1}"""),
            payloadJson = payloadJson,
            fetchedAt = OffsetDateTime.parse("2026-07-05T10:30:00+09:00"),
            status = status,
            itemCount = 1,
            succeededItemCount = succeededItemCount,
            failedItemCount = failedItemCount,
            errorMessage = errorMessage,
            duplicate = duplicate,
        )

    companion object {
        private const val REQUEST_KEY = "nara-license-limit:2026-07-05:1"
        private const val BID_NTCE_NO = "20260700001"
        private const val BID_NTCE_ORD = "00"
        private val FIXED_CLOCK: Clock = Clock.fixed(Instant.parse("2026-07-05T01:30:00Z"), ZoneId.of("Asia/Seoul"))
        private val jsonMapper = JsonMapper.builder().build()

        private fun validPayload(licenseName: String = "전기공사업/0037"): JsonNode =
            jsonMapper.readTree(
                """
                {
                  "response": {
                    "header": {"resultCode": "00", "resultMsg": "NORMAL"},
                    "body": {
                      "items": {
                        "item": {
                          "bidNtceNo": "R25BK00937461",
                          "bidNtceOrd": "000",
                          "lmtGrpNo": "1",
                          "lmtSno": "1",
                          "lcnsLmtNm": "$licenseName",
                          "permsnIndstrytyList": "[정보통신공사업/0036]",
                          "indstrytyMfrcFldList": "[1^토공사]"
                        }
                      }
                    }
                  }
                }
                """.trimIndent(),
            )
    }
}
