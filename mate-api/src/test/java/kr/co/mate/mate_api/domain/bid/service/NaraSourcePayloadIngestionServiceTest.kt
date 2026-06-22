package kr.co.mate.mate_api.domain.bid.service

import kr.co.mate.mate_api.domain.bid.dto.NaraSourcePayloadIngestRequest
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.SourceCollectionMode
import kr.co.mate.mate_api.domain.bid.entity.enums.SourcePayloadStatus
import kr.co.mate.mate_api.domain.bid.repository.BidNoticeSourcePayloadIngestionRepository
import kr.co.mate.mate_api.domain.bid.repository.BidNoticeSourcePayloadInsertCommand
import kr.co.mate.mate_api.domain.bid.repository.BidNoticeSourcePayloadInsertResult
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import org.junit.jupiter.params.provider.ValueSource
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId

class NaraSourcePayloadIngestionServiceTest {
    private val jsonMapper = JsonMapper.builder().build()
    private val clock = Clock.fixed(Instant.parse("2026-06-18T00:00:00Z"), ZoneId.of("Asia/Seoul"))
    private lateinit var repository: FakeBidNoticeSourcePayloadIngestionRepository
    private lateinit var service: NaraSourcePayloadIngestionService

    @BeforeEach
    fun setUp() {
        repository = FakeBidNoticeSourcePayloadIngestionRepository()
        service = NaraSourcePayloadIngestionService(repository, clock)
    }

    @DisplayName("신규 요청이면 API 요청을 저장 command로 변환해 repository에 전달한다")
    @Test
    fun ingest_newRequest_convertsRequestToInsertCommand() {
        repository.result = insertResult(duplicate = false)
        val request =
            createRequest(
                payloadJson = payloadWithItem("""[{"id":1},{"id":2}]"""),
                fetchedAt = "2026-06-17T18:00:00Z",
                collectionMode = SourceCollectionMode.BACKFILL,
            )

        val response = service.ingest(request)

        assertThat(repository.command.source).isEqualTo(request.source)
        assertThat(repository.command.operation).isEqualTo(request.operation)
        assertThat(repository.command.collectionMode).isEqualTo(SourceCollectionMode.BACKFILL)
        assertThat(repository.command.requestKey).isEqualTo(request.requestKey)
        assertThat(repository.command.requestParams).isEqualTo(request.requestParams)
        assertThat(repository.command.payloadJson).isEqualTo(request.payloadJson)
        assertThat(repository.command.itemCount).isEqualTo(2)
        assertThat(repository.command.fetchedAt).isEqualTo(OffsetDateTime.parse("2026-06-18T03:00:00+09:00"))
        assertThat(response.id).isEqualTo(11L)
        assertThat(response.requestKey).isEqualTo(REQUEST_KEY)
        assertThat(response.status).isEqualTo(SourcePayloadStatus.RECEIVED)
        assertThat(response.duplicate).isFalse()
    }

    @DisplayName("저장소가 duplicate 결과를 반환하면 서비스 응답도 duplicate 성공으로 반환한다")
    @Test
    fun ingest_duplicateResult_returnsDuplicateResponse() {
        repository.result = insertResult(id = 12L, status = SourcePayloadStatus.RECEIVED, duplicate = true)

        val response = service.ingest(createRequest())

        assertThat(response.id).isEqualTo(12L)
        assertThat(response.requestKey).isEqualTo(REQUEST_KEY)
        assertThat(response.status).isEqualTo(SourcePayloadStatus.RECEIVED)
        assertThat(response.duplicate).isTrue()
    }

    @DisplayName("기존 payload의 처리 상태는 duplicate 응답에 그대로 유지된다")
    @ParameterizedTest
    @EnumSource(
        value = SourcePayloadStatus::class,
        names = ["PROCESSED", "FAILED"],
    )
    fun ingest_duplicateResult_preservesExistingStatus(status: SourcePayloadStatus) {
        repository.result = insertResult(id = 13L, status = status, duplicate = true)

        val response = service.ingest(createRequest())

        assertThat(response.status).isEqualTo(status)
        assertThat(response.duplicate).isTrue()
    }

    @DisplayName("item이 객체이면 비어 있거나 내용이 있어도 itemCount를 1로 계산한다")
    @ParameterizedTest
    @ValueSource(strings = ["{}", """{"id":1}"""])
    fun ingest_objectItem_calculatesItemCountOne(itemJson: String) {
        service.ingest(createRequest(payloadJson = payloadWithItem(itemJson)))

        assertThat(repository.command.itemCount).isEqualTo(1)
    }

    @DisplayName("item이 빈 배열이면 itemCount를 0으로 계산한다")
    @Test
    fun ingest_emptyArrayItem_calculatesItemCountZero() {
        service.ingest(createRequest(payloadJson = payloadWithItem("[]")))

        assertThat(repository.command.itemCount).isZero()
    }

    @DisplayName("item이 없거나 null 또는 scalar이면 itemCount를 0으로 계산한다")
    @ParameterizedTest
    @ValueSource(
        strings = [
            "{}",
            """{"response":{}}""",
            """{"response":{"body":{}}}""",
            """{"response":{"body":{"items":{}}}}""",
            """{"response":{"body":{"items":{"item":null}}}}""",
            """{"response":{"body":{"items":{"item":"unexpected"}}}}""",
            """{"response":{"body":{"items":{"item":37}}}}""",
            """{"response":{"body":{"items":{"item":true}}}}""",
        ],
    )
    fun ingest_nonCollectionItem_calculatesItemCountZero(payload: String) {
        service.ingest(createRequest(payloadJson = jsonMapper.readTree(payload)))

        assertThat(repository.command.itemCount).isZero()
    }

    @DisplayName("동일한 순간의 서로 다른 offset은 같은 애플리케이션 표준 시간으로 전달한다")
    @ParameterizedTest
    @ValueSource(
        strings = [
            "2026-06-18T03:00:00+09:00",
            "2026-06-17T18:00:00Z",
            "2026-06-17T14:00:00-04:00",
        ],
    )
    fun ingest_sameInstantWithDifferentOffsets_passesSameApplicationFetchedAt(fetchedAt: String) {
        service.ingest(createRequest(fetchedAt = fetchedAt))

        assertThat(repository.command.fetchedAt).isEqualTo(OffsetDateTime.parse("2026-06-18T03:00:00+09:00"))
    }

    private fun createRequest(
        payloadJson: JsonNode = payloadWithItem("[]"),
        fetchedAt: String = "2026-06-18T03:00:00+09:00",
        collectionMode: SourceCollectionMode = SourceCollectionMode.INCREMENTAL,
    ): NaraSourcePayloadIngestRequest =
        NaraSourcePayloadIngestRequest(
            source = "NARA",
            operation = NaraSourceOperation.GET_BID_PBLANC_LIST_INFO_CNSTWK,
            collectionMode = collectionMode,
            requestKey = REQUEST_KEY,
            requestParams = requestParams(),
            payloadJson = payloadJson,
            fetchedAt = OffsetDateTime.parse(fetchedAt),
        )

    private fun requestParams(): JsonNode = jsonMapper.readTree("""{"pageNo":1,"numOfRows":100}""")

    private fun payloadWithItem(itemJson: String): JsonNode = jsonMapper.readTree("""{"response":{"body":{"items":{"item":$itemJson}}}}""")

    private fun insertResult(
        id: Long = 11L,
        status: SourcePayloadStatus = SourcePayloadStatus.RECEIVED,
        duplicate: Boolean,
    ): BidNoticeSourcePayloadInsertResult =
        BidNoticeSourcePayloadInsertResult(
            id = id,
            requestKey = REQUEST_KEY,
            status = status,
            duplicate = duplicate,
        )

    private class FakeBidNoticeSourcePayloadIngestionRepository : BidNoticeSourcePayloadIngestionRepository {
        var result: BidNoticeSourcePayloadInsertResult = insertResult(duplicate = false)
        lateinit var command: BidNoticeSourcePayloadInsertCommand

        override fun insertIfAbsent(command: BidNoticeSourcePayloadInsertCommand): BidNoticeSourcePayloadInsertResult {
            this.command = command
            return result
        }
    }

    companion object {
        private const val REQUEST_KEY = "NARA:GET_BID_PBLANC_LIST_INFO_CNSTWK:20260618:page=1"

        private fun insertResult(
            id: Long = 11L,
            status: SourcePayloadStatus = SourcePayloadStatus.RECEIVED,
            duplicate: Boolean,
        ): BidNoticeSourcePayloadInsertResult =
            BidNoticeSourcePayloadInsertResult(
                id = id,
                requestKey = REQUEST_KEY,
                status = status,
                duplicate = duplicate,
            )
    }
}
