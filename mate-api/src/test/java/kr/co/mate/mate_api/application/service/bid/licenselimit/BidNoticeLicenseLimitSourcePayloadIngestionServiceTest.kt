package kr.co.mate.mate_api.application.service.bid.licenselimit

import kr.co.mate.mate_api.application.port.input.bid.licenselimit.BidNoticeLicenseLimitSourcePayloadIngestCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunNoticePort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunNoticeRecordCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.result.NaraCollectionRunNoticeRecordResult
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.BidNoticeLicenseLimitSourcePayloadPort
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitNormalizeCommand
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitSourcePayloadInsertCommand
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitSourcePayloadMarkFailedCommand
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.result.BidNoticeLicenseLimitNormalizeResult
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.result.BidNoticeLicenseLimitSourcePayloadResult
import kr.co.mate.mate_api.application.port.out.bid.notice.model.BidNoticeSourceKey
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
    @DisplayName("WINDOW 요청은 현재 수집 실행 공고에 속한 item만 정규화한다")
    fun ingest_windowPayload_normalizesOnlyItemsInCollectionRun() {
        val collectionRunNoticePort =
            FakeCollectionRunNoticePort(
                noticeKeys = setOf(BidNoticeSourceKey("R25BK00937461", "000")),
            )
        val port =
            FakePort(
                insertResult =
                    sourcePayloadResult(
                        requestScope = BidNoticeLicenseLimitRequestScope.WINDOW,
                        collectionRunId = 101,
                        collectionOperation = NaraCollectionRunOperation.LICENSE_LIMIT,
                    ),
            )
        val service = service(port, collectionRunNoticePort)

        service.ingest(
            command(
                payloadJson = payloadWithItems("R25BK00937461" to "000", "R25BK00999999" to "000"),
                bidNtceNo = null,
                bidNtceOrd = null,
                requestScope = BidNoticeLicenseLimitRequestScope.WINDOW,
                collectionRunId = 101,
                collectionOperation = NaraCollectionRunOperation.LICENSE_LIMIT,
            ),
        )

        assertThat(collectionRunNoticePort.requestedCollectionRunIds).containsExactly(101)
        val normalizedItem = requireNotNull(port.normalizeCommand).parsedItems.single()
        assertThat(normalizedItem.bidNtceNo).isEqualTo("R25BK00937461")
        assertThat(normalizedItem.bidNtceOrd).isEqualTo("000")
        assertThat(port.normalizeCommand?.itemCount).isEqualTo(2)
        assertThat(port.normalizeCommand?.itemFailures).isEmpty()
    }

    @Test
    @DisplayName("WINDOW 응답이 모두 현재 수집 실행 밖이면 성공과 실패 없이 처리 완료한다")
    fun ingest_windowPayload_withOnlyOutOfScopeItems_completesWithoutCounts() {
        val collectionRunNoticePort = FakeCollectionRunNoticePort()
        val port =
            FakePort(
                insertResult =
                    sourcePayloadResult(
                        requestScope = BidNoticeLicenseLimitRequestScope.WINDOW,
                        collectionRunId = 101,
                        collectionOperation = NaraCollectionRunOperation.LICENSE_LIMIT,
                    ),
                normalizeResult =
                    BidNoticeLicenseLimitNormalizeResult(
                        sourcePayloadId = 10,
                        requestKey = REQUEST_KEY,
                        status = BidNoticeLicenseLimitSourcePayloadStatus.PROCESSED,
                        itemCount = 0,
                        succeededItemCount = 0,
                        failedItemCount = 0,
                        normalizedGroupCount = 0,
                        normalizedRequirementCount = 0,
                        normalizedAllowedIndustryCount = 0,
                        indexedIndustryCount = 0,
                    ),
            )
        val service = service(port, collectionRunNoticePort)

        val result =
            service.ingest(
                command(
                    payloadJson = payloadWithItems("R25BK00999999" to "000"),
                    bidNtceNo = null,
                    bidNtceOrd = null,
                    requestScope = BidNoticeLicenseLimitRequestScope.WINDOW,
                    collectionRunId = 101,
                    collectionOperation = NaraCollectionRunOperation.LICENSE_LIMIT,
                ),
            )

        assertThat(port.normalizeCommand?.parsedItems).isEmpty()
        assertThat(port.normalizeCommand?.itemFailures).isEmpty()
        assertThat(port.normalizeCommand?.itemCount).isEqualTo(1)
        assertThat(result.status).isEqualTo(BidNoticeLicenseLimitSourcePayloadStatus.PROCESSED)
        assertThat(result.succeededItemCount).isZero()
        assertThat(result.failedItemCount).isZero()
    }

    @Test
    @DisplayName("WINDOW 요청은 범위 밖 파싱 실패를 제외하고 소속을 판별할 수 없는 실패는 유지한다")
    fun ingest_windowPayload_filtersFailuresByCollectionRunScope() {
        val collectionRunNoticePort =
            FakeCollectionRunNoticePort(
                noticeKeys = setOf(BidNoticeSourceKey("R25BK00937461", "000")),
            )
        val port =
            FakePort(
                insertResult =
                    sourcePayloadResult(
                        requestScope = BidNoticeLicenseLimitRequestScope.WINDOW,
                        collectionRunId = 101,
                        collectionOperation = NaraCollectionRunOperation.LICENSE_LIMIT,
                    ),
            )
        val service = service(port, collectionRunNoticePort)
        val payload =
            payloadWithRawItems(
                itemJson(0, "R25BK00937461", "000"),
                itemJson(1, "R25BK00999999", "000", groupNo = "invalid"),
                """{"bidNtceOrd":"000","lmtGrpNo":"1","lmtSno":"3"}""",
            )

        service.ingest(
            command(
                payloadJson = payload,
                bidNtceNo = null,
                bidNtceOrd = null,
                requestScope = BidNoticeLicenseLimitRequestScope.WINDOW,
                collectionRunId = 101,
                collectionOperation = NaraCollectionRunOperation.LICENSE_LIMIT,
            ),
        )

        val normalizeCommand = requireNotNull(port.normalizeCommand)
        assertThat(normalizeCommand.parsedItems).hasSize(1)
        assertThat(normalizeCommand.itemFailures).hasSize(1)
        assertThat(normalizeCommand.itemFailures.single().bidNtceNo).isNull()
        assertThat(normalizeCommand.itemCount).isEqualTo(3)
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

    private class FakeCollectionRunNoticePort(
        private val noticeKeys: Set<BidNoticeSourceKey> = emptySet(),
    ) : NaraCollectionRunNoticePort {
        val requestedCollectionRunIds = mutableListOf<Long>()

        override fun recordNotices(command: NaraCollectionRunNoticeRecordCommand): NaraCollectionRunNoticeRecordResult =
            error("recordNotices는 면허제한 원문 JSON 저장 service 테스트에서 사용하지 않습니다. command=$command")

        override fun findNoticeKeys(collectionRunId: Long): Set<BidNoticeSourceKey> {
            requestedCollectionRunIds += collectionRunId
            return noticeKeys
        }
    }

    private fun service(
        port: BidNoticeLicenseLimitSourcePayloadPort,
        collectionRunNoticePort: NaraCollectionRunNoticePort = FakeCollectionRunNoticePort(),
    ): BidNoticeLicenseLimitSourcePayloadIngestionService =
        BidNoticeLicenseLimitSourcePayloadIngestionService(
            sourcePayloadPort = port,
            collectionRunNoticePort = collectionRunNoticePort,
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
        requestScope: BidNoticeLicenseLimitRequestScope = BidNoticeLicenseLimitRequestScope.BID_NOTICE,
        collectionRunId: Long? = null,
        collectionOperation: NaraCollectionRunOperation? = null,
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
            requestScope = requestScope,
            collectionRunId = collectionRunId,
            collectionOperation = collectionOperation,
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

        private fun payloadWithItems(vararg bidNoticeKeys: Pair<String, String>): JsonNode {
            val items =
                bidNoticeKeys
                    .mapIndexed { index, (bidNtceNo, bidNtceOrd) ->
                        itemJson(index, bidNtceNo, bidNtceOrd)
                    }.joinToString(",")

            return jsonMapper.readTree(
                """
                {
                  "response": {
                    "header": {"resultCode": "00", "resultMsg": "NORMAL"},
                    "body": {
                      "items": {
                        "item": [
                          $items
                        ]
                      }
                    }
                  }
                }
                """.trimIndent(),
            )
        }

        private fun payloadWithRawItems(vararg items: String): JsonNode =
            jsonMapper.readTree(
                """
                {
                  "response": {
                    "header": {"resultCode": "00", "resultMsg": "NORMAL"},
                    "body": {"items": {"item": [${items.joinToString(",")} ]}}
                  }
                }
                """.trimIndent(),
            )

        private fun itemJson(
            index: Int,
            bidNtceNo: String,
            bidNtceOrd: String,
            groupNo: String = "1",
        ): String =
            """
            {
              "bidNtceNo": "$bidNtceNo",
              "bidNtceOrd": "$bidNtceOrd",
              "lmtGrpNo": "$groupNo",
              "lmtSno": "${index + 1}",
              "lcnsLmtNm": "전기공사업/0037",
              "permsnIndstrytyList": "[정보통신공사업/0036]",
              "indstrytyMfrcFldList": "[1^토공사]"
            }
            """.trimIndent()
    }
}
