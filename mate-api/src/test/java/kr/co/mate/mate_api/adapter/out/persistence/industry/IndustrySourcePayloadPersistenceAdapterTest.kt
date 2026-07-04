package kr.co.mate.mate_api.adapter.out.persistence.industry

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.industry.sourcepayload.IndustrySourcePayloadPort
import kr.co.mate.mate_api.application.port.out.industry.sourcepayload.command.IndustrySourcePayloadInsertCommand
import kr.co.mate.mate_api.application.port.out.industry.sourcepayload.command.IndustrySourcePayloadMarkFailedCommand
import kr.co.mate.mate_api.application.port.out.industry.sourcepayload.command.IndustrySourcePayloadMarkProcessedCommand
import kr.co.mate.mate_api.domain.industry.entity.enums.IndustrySourcePayloadStatus
import org.assertj.core.api.Assertions.assertThat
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
class IndustrySourcePayloadPersistenceAdapterTest {
    @Autowired
    private lateinit var port: IndustrySourcePayloadPort

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    private val jsonMapper = JsonMapper.builder().build()

    @BeforeEach
    fun setUp() {
        jdbcTemplate.execute("TRUNCATE TABLE industry_source_payloads RESTART IDENTITY CASCADE")
    }

    @Test
    @DisplayName("같은 requestKey를 두 번 저장해도 DB row는 하나이고 두 번째 결과는 duplicate=true이다")
    fun insertIfAbsent_sameRequestKey_returnsDuplicateAndKeepsSingleRow() {
        val first = port.insertIfAbsent(command(requestKey = "$REQUEST_KEY_PREFIX:duplicate", itemCount = 2))
        val second =
            port.insertIfAbsent(
                command(
                    requestKey = "$REQUEST_KEY_PREFIX:duplicate",
                    payloadJson = payloadWithItems("CHANGED"),
                    itemCount = 1,
                    fetchedAt = OffsetDateTime.parse("2026-07-03T22:00:00+09:00"),
                ),
            )
        val row = findPayloadRow(first.id)

        assertThat(first.duplicate).isFalse()
        assertThat(second.duplicate).isTrue()
        assertThat(second.id).isEqualTo(first.id)
        assertThat(row.requestKey).isEqualTo("$REQUEST_KEY_PREFIX:duplicate")
        assertThat(row.status).isEqualTo(IndustrySourcePayloadStatus.RECEIVED)
        assertThat(row.itemCount).isEqualTo(2)
        assertThat(row.requestParams["pageNo"].asInt()).isEqualTo(1)
        assertThat(row.payloadJson["response"]["body"]["items"]["item"]).hasSize(2)
        assertThat(countRowsByRequestKey("$REQUEST_KEY_PREFIX:duplicate")).isOne()
    }

    @Test
    @DisplayName("markProcessed는 PROCESSED 상태와 count, 처리 시각, null error를 저장한다")
    fun markProcessed_existingPayload_updatesProcessedState() {
        val saved = port.insertIfAbsent(command(requestKey = "$REQUEST_KEY_PREFIX:processed"))

        val result =
            port.markProcessed(
                IndustrySourcePayloadMarkProcessedCommand(
                    id = saved.id,
                    processedAt = PROCESSED_AT,
                    itemCount = 2,
                    processedItemCount = 2,
                    failedItemCount = 0,
                ),
            )
        val row = findPayloadRow(saved.id)

        assertThat(result.status).isEqualTo(IndustrySourcePayloadStatus.PROCESSED)
        assertThat(result.itemCount).isEqualTo(2)
        assertThat(result.processedItemCount).isEqualTo(2)
        assertThat(result.failedItemCount).isZero()
        assertThat(row.status).isEqualTo(IndustrySourcePayloadStatus.PROCESSED)
        assertThat(row.processedAt).isEqualTo(PROCESSED_AT)
        assertThat(row.updatedAt).isEqualTo(PROCESSED_AT)
        assertThat(row.errorMessage).isNull()
    }

    @Test
    @DisplayName("markFailed는 FAILED 상태와 count, 처리 시각, 1000자 이하 errorMessage를 저장한다")
    fun markFailed_existingPayload_updatesFailedStateAndTruncatesErrorMessage() {
        val saved = port.insertIfAbsent(command(requestKey = "$REQUEST_KEY_PREFIX:failed"))
        val longErrorMessage = "E".repeat(1200)

        val result =
            port.markFailed(
                IndustrySourcePayloadMarkFailedCommand(
                    id = saved.id,
                    processedAt = PROCESSED_AT,
                    itemCount = 2,
                    processedItemCount = 0,
                    failedItemCount = 2,
                    errorMessage = longErrorMessage,
                ),
            )
        val row = findPayloadRow(saved.id)

        assertThat(result.status).isEqualTo(IndustrySourcePayloadStatus.FAILED)
        assertThat(result.itemCount).isEqualTo(2)
        assertThat(result.processedItemCount).isZero()
        assertThat(result.failedItemCount).isEqualTo(2)
        assertThat(row.status).isEqualTo(IndustrySourcePayloadStatus.FAILED)
        assertThat(row.processedAt).isEqualTo(PROCESSED_AT)
        assertThat(row.updatedAt).isEqualTo(PROCESSED_AT)
        assertThat(row.errorMessage).hasSize(1000)
        assertThat(row.errorMessage).isEqualTo("E".repeat(1000))
    }

    private fun command(
        requestKey: String,
        payloadJson: JsonNode = payloadWithItems("0031", "0036"),
        itemCount: Int = 2,
        fetchedAt: OffsetDateTime = OffsetDateTime.parse("2026-07-03T21:20:00+09:00"),
    ): IndustrySourcePayloadInsertCommand =
        IndustrySourcePayloadInsertCommand(
            source = "NARA",
            operation = "getIndstrytyBaseLawrgltInfoList",
            requestKey = requestKey,
            requestParams = json("""{"pageNo":1,"numOfRows":3000}"""),
            payloadJson = payloadJson,
            fetchedAt = fetchedAt,
            itemCount = itemCount,
        )

    private fun payloadWithItems(vararg industryCodes: String): JsonNode {
        val items = industryCodes.joinToString(",") { """{"indstrytyCd":"$it","indstrytyNm":"업종-$it"}""" }
        return json("""{"response":{"body":{"items":{"item":[$items]}}}}""")
    }

    private fun findPayloadRow(id: Long): IndustrySourcePayloadRow =
        jdbcTemplate.queryForObject(
            """
            SELECT
                id,
                request_key,
                request_params::text AS request_params,
                payload_json::text AS payload_json,
                status,
                item_count,
                processed_item_count,
                failed_item_count,
                processed_at,
                updated_at,
                error_message
            FROM industry_source_payloads
            WHERE id = ?
            """.trimIndent(),
            { rs, _ ->
                IndustrySourcePayloadRow(
                    id = rs.getLong("id"),
                    requestKey = rs.getString("request_key"),
                    requestParams = jsonMapper.readTree(rs.getString("request_params")),
                    payloadJson = jsonMapper.readTree(rs.getString("payload_json")),
                    status = IndustrySourcePayloadStatus.valueOf(rs.getString("status")),
                    itemCount = rs.getInt("item_count"),
                    processedItemCount = rs.getInt("processed_item_count"),
                    failedItemCount = rs.getInt("failed_item_count"),
                    processedAt = rs.getObject("processed_at", OffsetDateTime::class.java),
                    updatedAt = rs.getObject("updated_at", OffsetDateTime::class.java),
                    errorMessage = rs.getString("error_message"),
                )
            },
            id,
        ) ?: error("industry source payload row를 찾을 수 없습니다. id=$id")

    private fun countRowsByRequestKey(requestKey: String): Int =
        jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM industry_source_payloads WHERE request_key = ?",
            Int::class.java,
            requestKey,
        ) ?: 0

    private fun json(value: String): JsonNode = jsonMapper.readTree(value)

    companion object {
        private const val REQUEST_KEY_PREFIX = "nara-industry-master:getIndstrytyBaseLawrgltInfoList:2026-07-03"
        private val PROCESSED_AT = OffsetDateTime.parse("2026-07-03T21:30:00+09:00")
    }

    private data class IndustrySourcePayloadRow(
        val id: Long,
        val requestKey: String,
        val requestParams: JsonNode,
        val payloadJson: JsonNode,
        val status: IndustrySourcePayloadStatus,
        val itemCount: Int,
        val processedItemCount: Int,
        val failedItemCount: Int,
        val processedAt: OffsetDateTime?,
        val updatedAt: OffsetDateTime,
        val errorMessage: String?,
    )
}
