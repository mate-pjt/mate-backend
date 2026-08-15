package kr.co.mate.mate_api.application.service.industry.sourcepayload

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.industry.sourcepayload.IndustrySourcePayloadIngestCommand
import kr.co.mate.mate_api.application.port.input.industry.sourcepayload.IndustrySourcePayloadIngestionUseCase
import kr.co.mate.mate_api.domain.industry.entity.enums.IndustrySourcePayloadStatus
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.time.OffsetDateTime

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class IndustrySourcePayloadIngestionServiceIntegrationTest {
    @Autowired
    private lateinit var useCase: IndustrySourcePayloadIngestionUseCase

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    private val jsonMapper = JsonMapper.builder().build()

    @BeforeEach
    fun setUp() {
        cleanupOwnedRows()
    }

    @AfterEach
    fun tearDown() {
        cleanupOwnedRows()
    }

    @Test
    @DisplayName("실제 raw payload ingest는 PROCESSED snapshot을 저장하고 업종 master와 ETC mapping을 갱신한다")
    fun ingest_validPayload_persistsProcessedSnapshotAndIndustryMaster() {
        val command = command(requestKey = "$REQUEST_KEY_PREFIX:processed")

        val result = useCase.ingest(command)

        assertThat(result.status).isEqualTo(IndustrySourcePayloadStatus.PROCESSED)
        assertThat(result.duplicate).isFalse()
        assertThat(result.receivedItemCount).isEqualTo(2)
        assertThat(result.processedItemCount).isEqualTo(2)
        assertThat(result.failedItemCount).isZero()
        assertThat(result.insertedCount).isEqualTo(2)
        assertThat(result.updatedCount).isZero()
        assertThat(result.skippedCount).isZero()
        assertThat(countSourcePayloadRows(command.requestKey)).isOne()
        assertThat(findSourcePayloadStatus(command.requestKey)).isEqualTo(IndustrySourcePayloadStatus.PROCESSED)
        assertThat(findIndustryName(ELECTRIC_INDUSTRY_CODE)).isEqualTo("전기공사업")
        assertThat(findIndustryName(ICT_INDUSTRY_CODE)).isEqualTo("정보통신공사업")
        assertThat(findActiveCategoryCodes(ELECTRIC_INDUSTRY_CODE)).containsExactly("ETC")
        assertThat(findActiveCategoryCodes(ICT_INDUSTRY_CODE)).containsExactly("ETC")
    }

    @Test
    @DisplayName("동일 requestKey 재호출은 기존 snapshot을 반환하고 source payload와 industry row를 늘리지 않는다")
    fun ingest_sameRequestKeyTwice_returnsDuplicateAndKeepsSingleRows() {
        val command = command(requestKey = "$REQUEST_KEY_PREFIX:duplicate")

        val first = useCase.ingest(command)
        val second = useCase.ingest(command)

        assertThat(first.duplicate).isFalse()
        assertThat(second.duplicate).isTrue()
        assertThat(second.sourcePayloadId).isEqualTo(first.sourcePayloadId)
        assertThat(second.status).isEqualTo(IndustrySourcePayloadStatus.PROCESSED)
        assertThat(countSourcePayloadRows(command.requestKey)).isOne()
        assertThat(countIndustriesByCodes(ELECTRIC_INDUSTRY_CODE, ICT_INDUSTRY_CODE)).isEqualTo(2)
    }

    @Test
    @DisplayName("비정상 NARA resultCode는 FAILED snapshot을 남기고 업종 row를 저장하지 않는다")
    fun ingest_naraErrorPayload_marksFailedAndDoesNotPersistIndustry() {
        val command =
            command(
                requestKey = "$REQUEST_KEY_PREFIX:nara-error",
                payloadJson = naraErrorPayload(),
            )

        val result = useCase.ingest(command)

        assertThat(result.status).isEqualTo(IndustrySourcePayloadStatus.FAILED)
        assertThat(result.duplicate).isFalse()
        assertThat(result.receivedItemCount).isZero()
        assertThat(result.processedItemCount).isZero()
        assertThat(result.failedItemCount).isZero()
        assertThat(result.insertedCount).isZero()
        assertThat(result.updatedCount).isZero()
        assertThat(result.skippedCount).isZero()
        assertThat(countSourcePayloadRows(command.requestKey)).isOne()
        assertThat(findSourcePayloadStatus(command.requestKey)).isEqualTo(IndustrySourcePayloadStatus.FAILED)
        assertThat(findSourcePayloadErrorMessage(command.requestKey)).contains("resultCode=99")
        assertThat(countIndustriesByCodes(ELECTRIC_INDUSTRY_CODE, ICT_INDUSTRY_CODE)).isZero()
    }

    private fun command(
        requestKey: String,
        payloadJson: JsonNode = validPayload(),
    ): IndustrySourcePayloadIngestCommand =
        IndustrySourcePayloadIngestCommand(
            source = "NARA",
            operation = "getIndstrytyBaseLawrgltInfoList",
            requestKey = requestKey,
            requestParams = json("""{"pageNo":1,"numOfRows":3000}"""),
            payloadJson = payloadJson,
            fetchedAt = OffsetDateTime.parse("2026-07-03T21:20:00+09:00"),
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
                        "indstrytyCd": "$ELECTRIC_INDUSTRY_CODE",
                        "indstrytyNm": "전기공사업",
                        "indstrytyClCd": "04",
                        "indstrytyClNm": "전기/통신/소방",
                        "bsisLawNm": "전기공사업법"
                      },
                      {
                        "indstrytyCd": "$ICT_INDUSTRY_CODE",
                        "indstrytyNm": "정보통신공사업",
                        "indstrytyClCd": "05",
                        "indstrytyClNm": "정보통신",
                        "bsisLawNm": "정보통신공사업법"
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

    private fun countSourcePayloadRows(requestKey: String): Int =
        jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM industry_source_payloads WHERE request_key = ?",
            Int::class.java,
            requestKey,
        ) ?: 0

    private fun findSourcePayloadStatus(requestKey: String): IndustrySourcePayloadStatus =
        IndustrySourcePayloadStatus.valueOf(
            jdbcTemplate.queryForObject(
                "SELECT status FROM industry_source_payloads WHERE request_key = ?",
                String::class.java,
                requestKey,
            ) ?: error("source payload status를 찾을 수 없습니다. requestKey=$requestKey"),
        )

    private fun findSourcePayloadErrorMessage(requestKey: String): String? =
        jdbcTemplate.queryForObject(
            "SELECT error_message FROM industry_source_payloads WHERE request_key = ?",
            String::class.java,
            requestKey,
        )

    private fun findIndustryName(code: String): String? =
        jdbcTemplate.queryForObject(
            "SELECT name FROM industries WHERE code = ?",
            String::class.java,
            code,
        )

    private fun countIndustriesByCodes(vararg codes: String): Int =
        jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM industries WHERE code IN (${codes.joinToString(",") { "?" }})",
            Int::class.java,
            *codes,
        ) ?: 0

    private fun findActiveCategoryCodes(industryCode: String): List<String> =
        jdbcTemplate.queryForList(
            """
            SELECT c.code
            FROM industry_category_mappings m
            JOIN industries i ON i.id = m.industry_id
            JOIN industry_categories c ON c.id = m.category_id
            WHERE i.code = ?
              AND m.deleted_at IS NULL
            ORDER BY c.sort_order, c.id
            """.trimIndent(),
            String::class.java,
            industryCode,
        )

    private fun cleanupOwnedRows() {
        jdbcTemplate.update(
            "DELETE FROM industry_source_payloads WHERE request_key LIKE ?",
            "$REQUEST_KEY_PREFIX%",
        )
        jdbcTemplate.update(
            """
            DELETE FROM industry_category_mappings
            WHERE industry_id IN (SELECT id FROM industries WHERE code IN (?, ?))
            """.trimIndent(),
            ELECTRIC_INDUSTRY_CODE,
            ICT_INDUSTRY_CODE,
        )
        jdbcTemplate.update(
            "DELETE FROM industries WHERE code IN (?, ?)",
            ELECTRIC_INDUSTRY_CODE,
            ICT_INDUSTRY_CODE,
        )
    }

    private fun json(value: String): JsonNode = jsonMapper.readTree(value)

    companion object {
        private const val REQUEST_KEY_PREFIX = "nara-industry-master:getIndstrytyBaseLawrgltInfoList:2026-07-03"
        private const val ELECTRIC_INDUSTRY_CODE = "9201"
        private const val ICT_INDUSTRY_CODE = "9202"
    }
}
