package kr.co.mate.mate_api.adapter.input.web.bid

import kr.co.mate.mate_api.adapter.input.web.bid.request.BidNoticeListSourcePayloadIngestRequest
import kr.co.mate.mate_api.adapter.input.web.bid.response.BidNoticeListSourcePayloadIngestResponse
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.SourceCollectionMode
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import tools.jackson.databind.json.JsonMapper
import java.time.OffsetDateTime

class BidNoticeListSourcePayloadIngestDtoTest {
    private val jsonMapper = JsonMapper.builder().build()

    @DisplayName("request DTO는 Airflow가 전달한 모든 필드를 보존한다")
    @Test
    fun requestDto_allFields_preservesValues() {
        val requestParams = jsonMapper.readTree("""{"pageNo":1,"filters":{"region":"서울"}}""")
        val payloadJson = jsonMapper.readTree("""{"response":{"items":[{"id":10}]}}""")
        val fetchedAt = OffsetDateTime.parse("2026-06-18T03:00:00+09:00")

        val request =
            BidNoticeListSourcePayloadIngestRequest(
                source = "NARA",
                operation = NaraSourceOperation.GET_BID_PBLANC_LIST_INFO_CNSTWK,
                collectionMode = SourceCollectionMode.BACKFILL,
                requestKey = "NARA:GET_BID_PBLANC_LIST_INFO_CNSTWK:20260618:backfill",
                requestParams = requestParams,
                payloadJson = payloadJson,
                fetchedAt = fetchedAt,
            )

        assertThat(request.source).isEqualTo("NARA")
        assertThat(request.operation).isEqualTo(NaraSourceOperation.GET_BID_PBLANC_LIST_INFO_CNSTWK)
        assertThat(request.collectionMode).isEqualTo(SourceCollectionMode.BACKFILL)
        assertThat(request.requestKey).isEqualTo("NARA:GET_BID_PBLANC_LIST_INFO_CNSTWK:20260618:backfill")
        assertThat(request.requestParams).isEqualTo(requestParams)
        assertThat(request.payloadJson).isEqualTo(payloadJson)
        assertThat(request.fetchedAt).isEqualTo(fetchedAt)
    }

    @DisplayName("신규 저장 응답은 duplicate가 false이다")
    @Test
    fun responseDto_newPayload_preservesDuplicateFalse() {
        val response = createResponse(duplicate = false)

        assertThat(response.id).isEqualTo(101L)
        assertThat(response.requestKey).isEqualTo(REQUEST_KEY)
        assertThat(response.status).isEqualTo(NaraSourcePayloadJobStatus.RECEIVED)
        assertThat(response.duplicate).isFalse()
    }

    @DisplayName("중복 저장 응답은 duplicate가 true이다")
    @Test
    fun responseDto_duplicatePayload_preservesDuplicateTrue() {
        val response = createResponse(duplicate = true)

        assertThat(response.id).isEqualTo(101L)
        assertThat(response.requestKey).isEqualTo(REQUEST_KEY)
        assertThat(response.status).isEqualTo(NaraSourcePayloadJobStatus.RECEIVED)
        assertThat(response.duplicate).isTrue()
    }

    private fun createResponse(duplicate: Boolean): BidNoticeListSourcePayloadIngestResponse =
        BidNoticeListSourcePayloadIngestResponse(
            id = 101L,
            requestKey = REQUEST_KEY,
            status = NaraSourcePayloadJobStatus.RECEIVED,
            duplicate = duplicate,
        )

    companion object {
        private const val REQUEST_KEY = "NARA:GET_BID_PBLANC_LIST_INFO_CNSTWK:20260618:page=1"
    }
}
