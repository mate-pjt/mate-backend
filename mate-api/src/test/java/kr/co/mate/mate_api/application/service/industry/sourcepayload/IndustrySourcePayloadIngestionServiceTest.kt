package kr.co.mate.mate_api.application.service.industry.sourcepayload

import kr.co.mate.mate_api.application.port.input.industry.IndustryMasterUseCase
import kr.co.mate.mate_api.application.port.input.industry.command.IndustryMasterUpsertCommand
import kr.co.mate.mate_api.application.port.input.industry.query.IndustrySearchQuery
import kr.co.mate.mate_api.application.port.input.industry.result.IndustryCategoryResult
import kr.co.mate.mate_api.application.port.input.industry.result.IndustryFilterCategoryListResult
import kr.co.mate.mate_api.application.port.input.industry.result.IndustryMasterResult
import kr.co.mate.mate_api.application.port.input.industry.result.IndustryMasterUpsertResult
import kr.co.mate.mate_api.application.port.input.industry.result.IndustrySearchResult
import kr.co.mate.mate_api.application.port.input.industry.sourcepayload.IndustrySourcePayloadIngestCommand
import kr.co.mate.mate_api.application.port.out.industry.sourcepayload.IndustrySourcePayloadPort
import kr.co.mate.mate_api.application.port.out.industry.sourcepayload.command.IndustrySourcePayloadInsertCommand
import kr.co.mate.mate_api.application.port.out.industry.sourcepayload.command.IndustrySourcePayloadMarkFailedCommand
import kr.co.mate.mate_api.application.port.out.industry.sourcepayload.command.IndustrySourcePayloadMarkProcessedCommand
import kr.co.mate.mate_api.application.port.out.industry.sourcepayload.result.IndustrySourcePayloadResult
import kr.co.mate.mate_api.application.service.industry.sourcepayload.parser.NaraIndustryMasterPayloadParser
import kr.co.mate.mate_api.domain.industry.entity.enums.IndustrySourcePayloadStatus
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

class IndustrySourcePayloadIngestionServiceTest {
    private val jsonMapper = JsonMapper.builder().build()
    private val clock = Clock.fixed(Instant.parse("2026-07-03T01:23:45Z"), ZoneId.of("Asia/Seoul"))

    @Test
    @DisplayName("신규 원문은 저장 후 파싱하고 업종 upsert 성공 시 PROCESSED로 갱신한다")
    fun ingest_newPayload_marksProcessedAfterIndustryUpsert() {
        val port = FakeIndustrySourcePayloadPort()
        val industryUseCase =
            FakeIndustryMasterUseCase(
                upsertResult =
                    IndustryMasterUpsertResult(
                        requestedCount = 2,
                        insertedCount = 1,
                        updatedCount = 1,
                        skippedDeletedCount = 0,
                    ),
            )
        val service = service(port = port, industryUseCase = industryUseCase)

        val result = service.ingest(command(payloadJson = validPayload()))

        assertThat(port.insertCommands).hasSize(1)
        assertThat(port.insertCommands.single().requestKey).isEqualTo(REQUEST_KEY)
        assertThat(port.insertCommands.single().itemCount).isEqualTo(2)
        assertThat(industryUseCase.upsertCommands).hasSize(2)
        assertThat(industryUseCase.upsertCommands[0].code).isEqualTo("0031")
        assertThat(industryUseCase.upsertCommands[0].categoryCodes).containsExactly("ETC")
        assertThat(industryUseCase.upsertCommands[1].code).isEqualTo("0036")
        assertThat(port.markProcessedCommands).hasSize(1)
        assertThat(port.markProcessedCommands.single().id).isEqualTo(101L)
        assertThat(port.markProcessedCommands.single().processedAt).isEqualTo(PROCESSED_AT)
        assertThat(port.markProcessedCommands.single().itemCount).isEqualTo(2)
        assertThat(port.markProcessedCommands.single().processedItemCount).isEqualTo(2)
        assertThat(port.markProcessedCommands.single().failedItemCount).isZero()
        assertThat(port.markFailedCommands).isEmpty()
        assertThat(result.sourcePayloadId).isEqualTo(101L)
        assertThat(result.status).isEqualTo(IndustrySourcePayloadStatus.PROCESSED)
        assertThat(result.receivedItemCount).isEqualTo(2)
        assertThat(result.processedItemCount).isEqualTo(2)
        assertThat(result.failedItemCount).isZero()
        assertThat(result.insertedCount).isEqualTo(1)
        assertThat(result.updatedCount).isEqualTo(1)
        assertThat(result.skippedCount).isZero()
        assertThat(result.duplicate).isFalse()
    }

    @Test
    @DisplayName("중복 requestKey는 parser와 industry upsert를 호출하지 않고 기존 결과를 반환한다")
    fun ingest_duplicatePayload_skipsNormalization() {
        val port =
            FakeIndustrySourcePayloadPort(
                insertResult =
                    sourcePayloadResult(
                        status = IndustrySourcePayloadStatus.PROCESSED,
                        itemCount = 2,
                        processedItemCount = 2,
                        duplicate = true,
                    ),
            )
        val industryUseCase = FakeIndustryMasterUseCase()
        val service = service(port = port, industryUseCase = industryUseCase)

        val result = service.ingest(command(payloadJson = validPayload()))

        assertThat(port.insertCommands).hasSize(1)
        assertThat(industryUseCase.upsertCommands).isEmpty()
        assertThat(port.markProcessedCommands).isEmpty()
        assertThat(port.markFailedCommands).isEmpty()
        assertThat(result.sourcePayloadId).isEqualTo(101L)
        assertThat(result.status).isEqualTo(IndustrySourcePayloadStatus.PROCESSED)
        assertThat(result.receivedItemCount).isEqualTo(2)
        assertThat(result.processedItemCount).isEqualTo(2)
        assertThat(result.duplicate).isTrue()
    }

    @Test
    @DisplayName("RECEIVED 상태의 중복 requestKey는 저장된 원문으로 정규화를 다시 시도한다")
    fun ingest_duplicateReceivedPayload_retriesNormalizationWithSavedPayload() {
        val port =
            FakeIndustrySourcePayloadPort(
                insertResult =
                    sourcePayloadResult(
                        status = IndustrySourcePayloadStatus.RECEIVED,
                        itemCount = 2,
                        payloadJson = validPayload(),
                        duplicate = true,
                    ),
            )
        val industryUseCase =
            FakeIndustryMasterUseCase(
                upsertResult =
                    IndustryMasterUpsertResult(
                        requestedCount = 2,
                        insertedCount = 0,
                        updatedCount = 2,
                        skippedDeletedCount = 0,
                    ),
            )
        val service = service(port = port, industryUseCase = industryUseCase)

        val result = service.ingest(command(payloadJson = naraErrorPayload()))

        assertThat(industryUseCase.upsertCommands).hasSize(2)
        assertThat(port.markProcessedCommands).hasSize(1)
        assertThat(port.markFailedCommands).isEmpty()
        assertThat(result.status).isEqualTo(IndustrySourcePayloadStatus.PROCESSED)
        assertThat(result.processedItemCount).isEqualTo(2)
        assertThat(result.updatedCount).isEqualTo(2)
        assertThat(result.duplicate).isTrue()
    }

    @Test
    @DisplayName("parser batch failure는 FAILED 상태로 저장하고 industry upsert를 호출하지 않는다")
    fun ingest_parseFailure_marksFailedAndSkipsIndustryUpsert() {
        val port = FakeIndustrySourcePayloadPort()
        val industryUseCase = FakeIndustryMasterUseCase()
        val service = service(port = port, industryUseCase = industryUseCase)

        val result = service.ingest(command(payloadJson = naraErrorPayload()))

        assertThat(industryUseCase.upsertCommands).isEmpty()
        assertThat(port.markProcessedCommands).isEmpty()
        assertThat(port.markFailedCommands).hasSize(1)
        assertThat(port.markFailedCommands.single().id).isEqualTo(101L)
        assertThat(port.markFailedCommands.single().processedAt).isEqualTo(PROCESSED_AT)
        assertThat(port.markFailedCommands.single().itemCount).isZero()
        assertThat(port.markFailedCommands.single().processedItemCount).isZero()
        assertThat(port.markFailedCommands.single().failedItemCount).isZero()
        assertThat(port.markFailedCommands.single().errorMessage).contains("resultCode=99")
        assertThat(result.status).isEqualTo(IndustrySourcePayloadStatus.FAILED)
        assertThat(result.duplicate).isFalse()
    }

    @Test
    @DisplayName("item 필수값 누락 batch failure는 원문 item 수를 실패 count로 저장한다")
    fun ingest_itemLevelParseFailure_marksRawItemCountAsFailed() {
        val port = FakeIndustrySourcePayloadPort()
        val industryUseCase = FakeIndustryMasterUseCase()
        val service = service(port = port, industryUseCase = industryUseCase)

        val result = service.ingest(command(payloadJson = payloadWithMissingIndustryCode()))

        assertThat(industryUseCase.upsertCommands).isEmpty()
        assertThat(port.markFailedCommands).hasSize(1)
        assertThat(port.markFailedCommands.single().itemCount).isEqualTo(2)
        assertThat(port.markFailedCommands.single().processedItemCount).isZero()
        assertThat(port.markFailedCommands.single().failedItemCount).isEqualTo(2)
        assertThat(result.receivedItemCount).isEqualTo(2)
        assertThat(result.failedItemCount).isEqualTo(2)
    }

    @Test
    @DisplayName("industry upsert 예외는 FAILED로 기록한 뒤 원래 예외를 다시 던진다")
    fun ingest_industryUpsertException_marksFailedAndRethrows() {
        val port = FakeIndustrySourcePayloadPort()
        val exception = IllegalStateException("category mapping failed")
        val industryUseCase = FakeIndustryMasterUseCase(exception = exception)
        val service = service(port = port, industryUseCase = industryUseCase)

        assertThatThrownBy { service.ingest(command(payloadJson = validPayload())) }
            .isSameAs(exception)

        assertThat(industryUseCase.upsertCommands).hasSize(2)
        assertThat(port.markProcessedCommands).isEmpty()
        assertThat(port.markFailedCommands).hasSize(1)
        assertThat(port.markFailedCommands.single().id).isEqualTo(101L)
        assertThat(port.markFailedCommands.single().processedAt).isEqualTo(PROCESSED_AT)
        assertThat(port.markFailedCommands.single().itemCount).isEqualTo(2)
        assertThat(port.markFailedCommands.single().processedItemCount).isZero()
        assertThat(port.markFailedCommands.single().failedItemCount).isEqualTo(2)
        assertThat(port.markFailedCommands.single().errorMessage).isEqualTo("category mapping failed")
    }

    private fun service(
        port: IndustrySourcePayloadPort,
        industryUseCase: IndustryMasterUseCase,
    ): IndustrySourcePayloadIngestionService =
        IndustrySourcePayloadIngestionService(
            sourcePayloadPort = port,
            payloadParser = NaraIndustryMasterPayloadParser(),
            industryMasterUseCase = industryUseCase,
            clock = clock,
        )

    private class FakeIndustrySourcePayloadPort(
        private val insertResult: IndustrySourcePayloadResult = sourcePayloadResult(),
    ) : IndustrySourcePayloadPort {
        val insertCommands = mutableListOf<IndustrySourcePayloadInsertCommand>()
        val markProcessedCommands = mutableListOf<IndustrySourcePayloadMarkProcessedCommand>()
        val markFailedCommands = mutableListOf<IndustrySourcePayloadMarkFailedCommand>()

        override fun insertIfAbsent(command: IndustrySourcePayloadInsertCommand): IndustrySourcePayloadResult {
            insertCommands += command
            return insertResult
        }

        override fun findByRequestKey(requestKey: String): IndustrySourcePayloadResult? = null

        override fun markProcessed(command: IndustrySourcePayloadMarkProcessedCommand): IndustrySourcePayloadResult {
            markProcessedCommands += command
            return sourcePayloadResult(
                status = IndustrySourcePayloadStatus.PROCESSED,
                itemCount = command.itemCount,
                processedItemCount = command.processedItemCount,
                failedItemCount = command.failedItemCount,
            )
        }

        override fun markFailed(command: IndustrySourcePayloadMarkFailedCommand): IndustrySourcePayloadResult {
            markFailedCommands += command
            return sourcePayloadResult(
                status = IndustrySourcePayloadStatus.FAILED,
                itemCount = command.itemCount,
                processedItemCount = command.processedItemCount,
                failedItemCount = command.failedItemCount,
                errorMessage = command.errorMessage,
            )
        }
    }

    private class FakeIndustryMasterUseCase(
        private val upsertResult: IndustryMasterUpsertResult = IndustryMasterUpsertResult.empty(),
        private val exception: Exception? = null,
    ) : IndustryMasterUseCase {
        val upsertCommands = mutableListOf<IndustryMasterUpsertCommand>()

        override fun upsertAll(commands: List<IndustryMasterUpsertCommand>): IndustryMasterUpsertResult {
            upsertCommands += commands
            exception?.let { throw it }
            return upsertResult
        }

        override fun upsert(command: IndustryMasterUpsertCommand): IndustryMasterUpsertResult = upsertAll(listOf(command))

        override fun getIndustryByCode(code: String): IndustryMasterResult? = null

        override fun getCategories(): List<IndustryCategoryResult> = emptyList()

        override fun getFilterCategories(): IndustryFilterCategoryListResult = IndustryFilterCategoryListResult(emptyList())

        override fun searchIndustries(query: IndustrySearchQuery): IndustrySearchResult =
            IndustrySearchResult(
                items = emptyList(),
                totalCount = 0,
            )
    }

    private fun command(payloadJson: JsonNode): IndustrySourcePayloadIngestCommand =
        IndustrySourcePayloadIngestCommand(
            source = "NARA",
            operation = "getIndstrytyBaseLawrgltInfoList",
            requestKey = REQUEST_KEY,
            requestParams = json("""{"pageNo":1,"numOfRows":3000}"""),
            payloadJson = payloadJson,
            fetchedAt = OffsetDateTime.parse("2026-07-02T21:20:00+09:00"),
        )

    private fun validPayload(): JsonNode =
        json(
            """
            {
              "response": {
                "header": {
                  "resultCode": "00",
                  "resultMsg": "NORMAL SERVICE."
                },
                "body": {
                  "items": {
                    "item": [
                      {
                        "indstrytyCd": "0031",
                        "indstrytyNm": "전기공사업"
                      },
                      {
                        "indstrytyCd": "0036",
                        "indstrytyNm": "정보통신공사업"
                      }
                    ]
                  }
                }
              }
            }
            """.trimIndent(),
        )

    private fun naraErrorPayload(): JsonNode =
        json(
            """
            {
              "response": {
                "header": {
                  "resultCode": "99",
                  "resultMsg": "SERVICE ERROR"
                },
                "body": {
                  "items": null
                }
              }
            }
            """.trimIndent(),
        )

    private fun payloadWithMissingIndustryCode(): JsonNode =
        json(
            """
            {
              "response": {
                "header": {
                  "resultCode": "00",
                  "resultMsg": "NORMAL SERVICE."
                },
                "body": {
                  "items": {
                    "item": [
                      {
                        "indstrytyCd": "0031",
                        "indstrytyNm": "전기공사업"
                      },
                      {
                        "indstrytyNm": "정보통신공사업"
                      }
                    ]
                  }
                }
              }
            }
            """.trimIndent(),
        )

    private fun json(value: String): JsonNode = jsonMapper.readTree(value)

    private companion object {
        private const val REQUEST_KEY = "nara-industry-master:getIndstrytyBaseLawrgltInfoList:2026-07-02"
        private val PROCESSED_AT = OffsetDateTime.parse("2026-07-03T10:23:45+09:00")

        private fun sourcePayloadResult(
            status: IndustrySourcePayloadStatus = IndustrySourcePayloadStatus.RECEIVED,
            itemCount: Int = 0,
            processedItemCount: Int = 0,
            failedItemCount: Int = 0,
            errorMessage: String? = null,
            requestParams: JsonNode = JSON_MAPPER.readTree("""{"pageNo":1,"numOfRows":3000}"""),
            payloadJson: JsonNode = JSON_MAPPER.readTree("""{"response":{"header":{"resultCode":"00"},"body":{"items":null}}}"""),
            fetchedAt: OffsetDateTime = OffsetDateTime.parse("2026-07-02T21:20:00+09:00"),
            duplicate: Boolean = false,
        ): IndustrySourcePayloadResult =
            IndustrySourcePayloadResult(
                id = 101L,
                requestKey = REQUEST_KEY,
                requestParams = requestParams,
                payloadJson = payloadJson,
                fetchedAt = fetchedAt,
                status = status,
                itemCount = itemCount,
                processedItemCount = processedItemCount,
                failedItemCount = failedItemCount,
                errorMessage = errorMessage,
                duplicate = duplicate,
            )

        private val JSON_MAPPER = JsonMapper.builder().build()
    }
}
