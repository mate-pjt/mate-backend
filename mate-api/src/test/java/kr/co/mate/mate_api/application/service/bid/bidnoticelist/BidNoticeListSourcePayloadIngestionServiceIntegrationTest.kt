package kr.co.mate.mate_api.application.service.bid.bidnoticelist

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.bid.bidnoticelist.BidNoticeListSourcePayloadIngestCommand
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.BidNoticeListSourcePayloadIngestionService
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.SourceCollectionMode
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.time.LocalDateTime
import java.time.OffsetDateTime

@SpringBootTest
@ActiveProfiles("local")
@Transactional
@Import(TestcontainersConfiguration::class)
class BidNoticeListSourcePayloadIngestionServiceIntegrationTest {
    @Autowired
    private lateinit var service: BidNoticeListSourcePayloadIngestionService

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    private val jsonMapper = JsonMapper.builder().build()

    @DisplayName("신규 BACKFILL 요청은 모든 원본 필드와 계산값을 PostgreSQL에 저장한다")
    @Test
    fun ingest_newBackfillRequest_persistsPayloadFieldsAndReturnsNewResponse() {
        val requestKey = "$REQUEST_KEY_PREFIX:new-backfill"
        val command =
            createCommand(
                requestKey = requestKey,
                collectionMode = SourceCollectionMode.BACKFILL,
                payloadJson = payloadWithItems("202606180001", "202606180002"),
                fetchedAt = "2026-06-17T18:00:00Z",
            )

        val response = service.ingest(command)
        val found = findPayloadRow(response.id)

        assertThat(response.requestKey).isEqualTo(requestKey)
        assertThat(response.status).isEqualTo(NaraSourcePayloadJobStatus.RECEIVED)
        assertThat(response.duplicate).isFalse()
        assertThat(found.source).isEqualTo("NARA")
        assertThat(found.operation).isEqualTo(NaraSourceOperation.GET_BID_PBLANC_LIST_INFO_CNSTWK)
        assertThat(found.collectionMode).isEqualTo(SourceCollectionMode.BACKFILL)
        assertThat(found.requestKey).isEqualTo(requestKey)
        assertThat(found.requestParams["pageNo"].asInt()).isEqualTo(1)
        assertThat(found.requestParams["filters"]["region"].stringValue()).isEqualTo("서울")
        assertThat(found.payloadJson["response"]["body"]["items"]["item"]).hasSize(2)
        assertThat(found.fetchedAtSeoul).isEqualTo(LocalDateTime.of(2026, 6, 18, 3, 0))
        assertThat(found.itemCount).isEqualTo(2)
    }

    @DisplayName("동일한 requestKey 요청을 두 번 호출해도 PostgreSQL row는 한 개만 존재한다")
    @Test
    fun ingest_sameRequestTwice_returnsDuplicateAndKeepsSingleRow() {
        val requestKey = "$REQUEST_KEY_PREFIX:duplicate"
        val command = createCommand(requestKey = requestKey)

        val firstResponse = service.ingest(command)
        val secondResponse = service.ingest(command)
        val rowCount = countRowsByRequestKey(requestKey)

        assertThat(firstResponse.duplicate).isFalse()
        assertThat(secondResponse.duplicate).isTrue()
        assertThat(secondResponse.id).isEqualTo(firstResponse.id)
        assertThat(secondResponse.requestKey).isEqualTo(firstResponse.requestKey)
        assertThat(rowCount).isOne()
    }

    @DisplayName("동일한 requestKey의 변경된 재요청은 최초 payloadJson과 itemCount를 덮어쓰지 않는다")
    @Test
    fun ingest_sameRequestKeyWithChangedPayload_preservesOriginalPayload() {
        val requestKey = "$REQUEST_KEY_PREFIX:immutable-original"
        val firstRequest =
            createCommand(
                requestKey = requestKey,
                payloadJson = payloadWithItems("202606180001", "202606180002"),
            )
        val changedRequest =
            createCommand(
                requestKey = requestKey,
                payloadJson = payloadWithItems("CHANGED"),
            )

        val firstResponse = service.ingest(firstRequest)
        val duplicateResponse = service.ingest(changedRequest)
        val found = findPayloadRow(firstResponse.id)

        assertThat(duplicateResponse.duplicate).isTrue()
        assertThat(duplicateResponse.id).isEqualTo(firstResponse.id)
        assertThat(found.itemCount).isEqualTo(2)
        assertThat(found.payloadJson["response"]["body"]["items"]["item"]).hasSize(2)
        assertThat(found.payloadJson["response"]["body"]["items"]["item"][0]["bidNtceNo"].stringValue())
            .isEqualTo("202606180001")
        assertThat(countRowsByRequestKey(requestKey)).isOne()
    }

    @DisplayName("softDelete된 공통 Job requestKey가 재수신되면 복구하지 않고 거부한다")
    @Test
    fun ingest_softDeletedRequestKey_returnsDuplicateWithoutRestoring() {
        val requestKey = "$REQUEST_KEY_PREFIX:restore-soft-deleted"
        val firstResponse = service.ingest(createCommand(requestKey = requestKey))
        jdbcTemplate.update(
            "UPDATE bid_notice_source_payloads SET deleted_at = ? WHERE id = ?",
            OffsetDateTime.parse("2026-06-18T04:00:00+09:00"),
            firstResponse.id,
        )
        jdbcTemplate.update(
            """
            UPDATE nara_source_payload_processing_jobs
            SET deleted_at = ?
            WHERE id = (SELECT processing_job_id FROM bid_notice_source_payloads WHERE id = ?)
            """.trimIndent(),
            OffsetDateTime.parse("2026-06-18T04:00:00+09:00"),
            firstResponse.id,
        )

        assertThatThrownBy {
            service.ingest(createCommand(requestKey = requestKey, payloadJson = payloadWithItems("CHANGED")))
        }.isInstanceOf(MateException::class.java)

        val deletedAt =
            jdbcTemplate.queryForObject(
                "SELECT deleted_at FROM bid_notice_source_payloads WHERE id = ?",
                OffsetDateTime::class.java,
                firstResponse.id,
            )
        assertThat(countActiveRowsByRequestKey(requestKey)).isZero()
        assertThat(deletedAt).isNotNull()
        assertThat(countRowsByRequestKey(requestKey)).isOne()
    }

    private fun findPayloadRow(id: Long): SourcePayloadRow =
        jdbcTemplate.queryForObject(
            """
            SELECT
                id,
                source,
                operation,
                collection_mode,
                request_key,
                request_params::text AS request_params,
                payload_json::text AS payload_json,
                fetched_at AT TIME ZONE 'Asia/Seoul' AS fetched_at_seoul,
                item_count
            FROM bid_notice_source_payloads
            WHERE id = ?
            """.trimIndent(),
            { rs, _ ->
                SourcePayloadRow(
                    id = rs.getLong("id"),
                    source = rs.getString("source"),
                    operation = NaraSourceOperation.valueOf(rs.getString("operation")),
                    collectionMode = SourceCollectionMode.valueOf(rs.getString("collection_mode")),
                    requestKey = rs.getString("request_key"),
                    requestParams = jsonMapper.readTree(rs.getString("request_params")),
                    payloadJson = jsonMapper.readTree(rs.getString("payload_json")),
                    fetchedAtSeoul = rs.getTimestamp("fetched_at_seoul").toLocalDateTime(),
                    itemCount = rs.getInt("item_count"),
                )
            },
            id,
        ) ?: error("source payload row를 찾을 수 없습니다. id=$id")

    private fun countRowsByRequestKey(requestKey: String): Int =
        jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM bid_notice_source_payloads WHERE request_key = ?",
            Int::class.java,
            requestKey,
        ) ?: 0

    private fun countActiveRowsByRequestKey(requestKey: String): Int =
        jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM bid_notice_source_payloads WHERE request_key = ? AND deleted_at IS NULL",
            Int::class.java,
            requestKey,
        ) ?: 0

    private fun createCommand(
        requestKey: String,
        collectionMode: SourceCollectionMode = SourceCollectionMode.INCREMENTAL,
        payloadJson: JsonNode = payloadWithItems("202606180001", "202606180002"),
        fetchedAt: String = "2026-06-18T03:00:00+09:00",
    ): BidNoticeListSourcePayloadIngestCommand =
        BidNoticeListSourcePayloadIngestCommand(
            source = "NARA",
            operation = NaraSourceOperation.GET_BID_PBLANC_LIST_INFO_CNSTWK,
            collectionMode = collectionMode,
            requestKey = requestKey,
            requestParams =
                jsonMapper.readTree(
                    """{"inqryDiv":"1","pageNo":1,"numOfRows":100,"filters":{"region":"서울"}}""",
                ),
            payloadJson = payloadJson,
            fetchedAt = OffsetDateTime.parse(fetchedAt),
        )

    private fun payloadWithItems(vararg bidNoticeNumbers: String): JsonNode {
        val items = bidNoticeNumbers.joinToString(",") { """{"bidNtceNo":"$it"}""" }
        return jsonMapper.readTree("""{"response":{"body":{"items":{"item":[$items]}}}}""")
    }

    companion object {
        private const val REQUEST_KEY_PREFIX = "NARA:GET_BID_PBLANC_LIST_INFO_CNSTWK:20260618"
    }

    private data class SourcePayloadRow(
        val id: Long,
        val source: String,
        val operation: NaraSourceOperation,
        val collectionMode: SourceCollectionMode,
        val requestKey: String,
        val requestParams: JsonNode,
        val payloadJson: JsonNode,
        val fetchedAtSeoul: LocalDateTime,
        val itemCount: Int,
    )
}
