package kr.co.mate.mate_api.adapter.input.web.bid

import kr.co.mate.mate_api.adapter.input.web.bid.request.BidNoticeAValueComponentApproveRequest
import kr.co.mate.mate_api.adapter.input.web.bid.request.BidNoticeBaseAmountSourcePayloadIngestRequest
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeAValueComponentApproveCommand
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeAValueComponentRejectCommand
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeAValueComponentReprocessResult
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeAValueComponentReprocessUseCase
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeAValueComponentReviewResult
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeAValueComponentReviewUseCase
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountSourcePayloadIngestCommand
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountSourcePayloadIngestResult
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAValueComponentInclusionMode
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAValueComponentReprocessStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAValueComponentReviewStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountRequestScope
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.http.HttpStatus
import tools.jackson.databind.exc.MismatchedInputException
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.jacksonObjectMapper
import java.time.OffsetDateTime

class BidNoticeBaseAmountInternalControllersTest {
    private val jsonMapper = JsonMapper.builder().build()

    @DisplayName("원문 접수 controller는 신규와 중복 결과를 각각 201과 200으로 반환한다")
    @Test
    fun ingest_newAndDuplicateResult_mapsHttpStatusAndCommand() {
        var captured: BidNoticeBaseAmountSourcePayloadIngestCommand? = null
        var duplicate = false
        val controller =
            BidNoticeBaseAmountSourcePayloadController { command ->
                captured = command
                ingestResult(duplicate)
            }
        val request = ingestRequest()

        val created = controller.ingest(request)
        duplicate = true
        val ok = controller.ingest(request)

        assertThat(created.statusCode).isEqualTo(HttpStatus.CREATED)
        assertThat(ok.statusCode).isEqualTo(HttpStatus.OK)
        assertThat(created.body?.data?.requestKey).isEqualTo(REQUEST_KEY)
        assertThat(requireNotNull(captured).requestedBidNtceNo).isNull()
        assertThat(requireNotNull(captured).businessType).isEqualTo(BidType.CONSTRUCTION)
        assertThat(requireNotNull(captured).payloadJson).isEqualTo(request.payload)
    }

    @DisplayName("원문 접수 요청은 따옴표 없는 소수 기초금액을 double로 거치지 않고 BigDecimal 그대로 읽는다")
    @Test
    fun ingestRequest_unquotedDecimalPayload_keepsExactDecimal() {
        val body =
            """
            {
              "requestKey":"$REQUEST_KEY",
              "collectionRunId":700,
              "collectionOperation":"BASE_AMOUNT",
              "sourceOperation":"BASE_AMOUNT",
              "requestScope":"WINDOW",
              "fetchedAt":"2026-07-25T10:00:00Z",
              "payload":{"response":{"body":{"items":{"item":{"bssamt":9007199254740992.5,"small":0.0001}}}}},
              "requestParams":{"pageNo":1,"ratio":0.1}
            }
            """.trimIndent()

        val request = jacksonObjectMapper().readValue(body, BidNoticeBaseAmountSourcePayloadIngestRequest::class.java)

        val item =
            request.payload
                .path("response")
                .path("body")
                .path("items")
                .path("item")
        assertThat(item.path("bssamt").isBigDecimal).isTrue()
        assertThat(item.path("bssamt").decimalValue().toPlainString()).isEqualTo("9007199254740992.5")
        assertThat(item.path("small").decimalValue().toPlainString()).isEqualTo("0.0001")
        // payload 뒤 필드도 이어서 읽히고, 요청 파라미터도 저장 원문과 같은 BigDecimal 형식으로 읽힌다.
        assertThat(request.requestParams.path("ratio").isBigDecimal).isTrue()
        assertThat(request.requestParams.path("pageNo").intValue()).isEqualTo(1)
    }

    @DisplayName("원문 접수 요청은 저장 뒤 다시 읽을 수 없는 자릿수의 따옴표 없는 숫자를 잘못된 요청으로 거절한다")
    @Test
    fun ingestRequest_numberBeyondPostgresNumeric_rejectsAsInvalidInput() {
        listOf("1E-20000", "1E200000", "1E2147483647", "1E-1000").forEach { number ->
            val body =
                """
                {
                  "requestKey":"$REQUEST_KEY",
                  "collectionRunId":700,
                  "collectionOperation":"BASE_AMOUNT",
                  "sourceOperation":"BASE_AMOUNT",
                  "requestScope":"WINDOW",
                  "requestParams":{"pageNo":1},
                  "fetchedAt":"2026-07-25T10:00:00Z",
                  "payload":{"response":{"body":{"items":{"item":{"bssamt":$number}}}}}
                }
                """.trimIndent()

            assertThatThrownBy { jacksonObjectMapper().readValue(body, BidNoticeBaseAmountSourcePayloadIngestRequest::class.java) }
                .describedAs(number)
                .isInstanceOf(MismatchedInputException::class.java)
        }
    }

    @DisplayName("정의 검토 controller는 조회, 승인, 거절, 재처리 retry를 각 use case에 전달한다")
    @Test
    fun reviewEndpoints_delegateEveryOperation() {
        val reviewUseCase = RecordingReviewUseCase()
        val reprocessUseCase = RecordingReprocessUseCase()
        val controller = BidNoticeAValueComponentReviewController(reviewUseCase, reprocessUseCase)

        val targets = controller.getReviewTargets(BidNoticeAValueComponentReviewStatus.NEEDS_REVIEW, 25)
        val approved = controller.approve(41L, approveRequest())
        val rejected = controller.reject(42L)
        val retried = controller.retry(51L)

        assertThat(reviewUseCase.reviewLimit).isEqualTo(25)
        assertThat(reviewUseCase.approveCommand?.definitionId).isEqualTo(41L)
        assertThat(reviewUseCase.rejectCommand).isEqualTo(BidNoticeAValueComponentRejectCommand(42L))
        assertThat(reprocessUseCase.retryRequestId).isEqualTo(51L)
        assertThat(targets.body?.data).hasSize(1)
        assertThat(approved.body?.data?.definitionId).isEqualTo(41L)
        assertThat(rejected.body?.data?.definitionId).isEqualTo(41L)
        assertThat(retried.body?.data?.requestId).isEqualTo(51L)
    }

    private fun ingestRequest(): BidNoticeBaseAmountSourcePayloadIngestRequest =
        BidNoticeBaseAmountSourcePayloadIngestRequest(
            requestKey = REQUEST_KEY,
            collectionRunId = 700L,
            collectionOperation = NaraCollectionRunOperation.BASE_AMOUNT,
            sourceOperation = BidNoticeBaseAmountSourceOperation.BASE_AMOUNT,
            requestScope = BidNoticeBaseAmountRequestScope.WINDOW,
            pageNo = 1,
            requestParams = jsonMapper.readTree("""{"pageNo":1}"""),
            fetchedAt = CURRENT_AT,
            payload = jsonMapper.readTree("""{"response":{}}"""),
        )

    private fun approveRequest(): BidNoticeAValueComponentApproveRequest =
        BidNoticeAValueComponentApproveRequest(
            componentCode = "NEW_COST",
            componentName = "신규 비용",
            inclusionMode = BidNoticeAValueComponentInclusionMode.ALWAYS_WHEN_A_APPLIES,
            sourceFlagField = null,
            effectiveFrom = CURRENT_AT.minusDays(1),
            effectiveTo = null,
            officialSource = "공식 문서",
            officialVersion = "v1",
            approvedBy = "tester",
        )

    private fun ingestResult(duplicate: Boolean): BidNoticeBaseAmountSourcePayloadIngestResult =
        BidNoticeBaseAmountSourcePayloadIngestResult(
            sourcePayloadId = 1L,
            requestKey = REQUEST_KEY,
            status = NaraSourcePayloadJobStatus.RECEIVED,
            receivedItemCount = 0,
            succeededItemCount = 0,
            failedItemCount = 0,
            excludedItemCount = 0,
            duplicate = duplicate,
        )

    private class RecordingReviewUseCase : BidNoticeAValueComponentReviewUseCase {
        var reviewLimit: Int? = null
        var approveCommand: BidNoticeAValueComponentApproveCommand? = null
        var rejectCommand: BidNoticeAValueComponentRejectCommand? = null

        override fun getReviewTargets(limit: Int): List<BidNoticeAValueComponentReviewResult> {
            reviewLimit = limit
            return listOf(reviewResult())
        }

        override fun approve(command: BidNoticeAValueComponentApproveCommand): BidNoticeAValueComponentReviewResult {
            approveCommand = command
            return reviewResult()
        }

        override fun reject(command: BidNoticeAValueComponentRejectCommand): BidNoticeAValueComponentReviewResult {
            rejectCommand = command
            return reviewResult()
        }
    }

    private class RecordingReprocessUseCase : BidNoticeAValueComponentReprocessUseCase {
        var retryRequestId: Long? = null

        override fun processNext(): Boolean = false

        override fun retry(requestId: Long): BidNoticeAValueComponentReprocessResult {
            retryRequestId = requestId
            return BidNoticeAValueComponentReprocessResult(
                requestId = requestId,
                status = BidNoticeAValueComponentReprocessStatus.PENDING,
                lastSourcePayloadId = null,
                processedPayloadCount = 0,
                succeededItemCount = 0,
                failedItemCount = 0,
                duplicate = false,
            )
        }
    }

    companion object {
        private const val REQUEST_KEY = "base-amount:window:202607251020:1"
        private val CURRENT_AT = OffsetDateTime.parse("2026-07-25T10:30:00+09:00")

        private fun reviewResult(): BidNoticeAValueComponentReviewResult =
            BidNoticeAValueComponentReviewResult(
                definitionId = 41L,
                componentCode = null,
                sourceAmountField = "newCost",
                componentName = null,
                reviewStatus = BidNoticeAValueComponentReviewStatus.NEEDS_REVIEW,
                inclusionMode = null,
                sourceFlagField = null,
                effectiveFrom = null,
                effectiveTo = null,
                firstSeenAt = CURRENT_AT,
                reprocessRequestId = null,
                duplicate = false,
            )
    }
}
