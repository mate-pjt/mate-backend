package kr.co.mate.mate_api.application.service.bid.adminnotice

import kr.co.mate.mate_api.application.port.input.bid.adminnotice.trace.AdminBidNoticeSourceTraceQuery
import kr.co.mate.mate_api.application.port.out.bid.adminnotice.AdminBidNoticeFactsPort
import kr.co.mate.mate_api.application.port.out.bid.adminnotice.AdminBidNoticeSourceTraceQueryPort
import kr.co.mate.mate_api.application.port.out.bid.adminnotice.query.AdminBidNoticeSourceTracePageQuery
import kr.co.mate.mate_api.application.port.out.bid.adminnotice.result.AdminBidNoticeFactsReadModel
import kr.co.mate.mate_api.application.port.out.bid.adminnotice.result.AdminBidNoticeSourceTracePageReadModel
import kr.co.mate.mate_api.application.port.out.bid.adminnotice.result.AdminBidNoticeSourceTraceReadModel
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import java.time.OffsetDateTime

class AdminBidNoticeSourceTraceQueryServiceTest {
    private val factsPort = mock(AdminBidNoticeFactsPort::class.java)
    private val tracePort = mock(AdminBidNoticeSourceTraceQueryPort::class.java)
    private val service =
        AdminBidNoticeSourceTraceQueryService(
            factsPort,
            tracePort,
            AdminBidNoticeSourceTraceErrorPolicy(),
            AdminBidNoticeSafeRequestKeyPolicy(),
        )

    @Test
    @DisplayName("trace 조회는 실패 상태를 고정된 안전 오류로 바꾸고 원문 요청 정보는 반환하지 않는다")
    fun getSourceTraces_failedJob_projectsSafeErrorMetadata() {
        val query = AdminBidNoticeSourceTraceQuery(9L, page = 1, size = 20)
        `when`(factsPort.findByBidNoticeId(9L)).thenReturn(mock(AdminBidNoticeFactsReadModel::class.java))
        `when`(tracePort.findPage(AdminBidNoticeSourceTracePageQuery(9L, 1, 20)))
            .thenReturn(AdminBidNoticeSourceTracePageReadModel(listOf(traceItem()), 1, 20, 21))

        val result = service.getSourceTraces(query)

        val item = result.items.single()
        assertThat(item.requestKey).isEqualTo("bid-notice-9-page-1")
        assertThat(item.errorCode).isEqualTo(
            kr.co.mate.mate_api.application.port.input.bid.adminnotice.trace.AdminBidNoticeSourceTraceErrorCode.SOURCE_JOB_FAILED,
        )
        assertThat(item.safeErrorSummary).isEqualTo("원천 데이터 처리 작업이 실패했습니다.")
        verify(tracePort).findPage(AdminBidNoticeSourceTracePageQuery(9L, 1, 20))
    }

    @Test
    @DisplayName("trace 조회는 부분 성공만 안전 경고를 제공하고 정상 Job에는 오류 정보를 만들지 않는다")
    fun getSourceTraces_partialAndProcessedJobs_projectStatusSpecificErrors() {
        val query = AdminBidNoticeSourceTraceQuery(12L)
        `when`(factsPort.findByBidNoticeId(12L)).thenReturn(mock(AdminBidNoticeFactsReadModel::class.java))
        `when`(tracePort.findPage(AdminBidNoticeSourceTracePageQuery(12L, 0, 20)))
            .thenReturn(
                AdminBidNoticeSourceTracePageReadModel(
                    listOf(
                        traceItem(NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED, "partial-request"),
                        traceItem(NaraSourcePayloadJobStatus.PROCESSED, "processed-request"),
                    ),
                    0,
                    20,
                    2,
                ),
            )

        val result = service.getSourceTraces(query)

        assertThat(result.items[0].errorCode?.name).isEqualTo("SOURCE_JOB_PARTIALLY_PROCESSED")
        assertThat(result.items[0].safeErrorSummary).isEqualTo("원천 데이터 일부 항목을 처리하지 못했습니다.")
        assertThat(result.items[1].errorCode).isNull()
        assertThat(result.items[1].safeErrorSummary).isNull()
    }

    @Test
    @DisplayName("trace 조회는 존재하지 않는 활성 공고를 persistence 조회 전에 거부한다")
    fun getSourceTraces_missingNotice_rejectsBeforeTraceQuery() {
        `when`(factsPort.findByBidNoticeId(10L)).thenReturn(null)

        assertThatThrownBy { service.getSourceTraces(AdminBidNoticeSourceTraceQuery(10L)) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(GlobalErrorCode.RESOURCE_NOT_FOUND)
            }
        verifyNoInteractions(tracePort)
    }

    @Test
    @DisplayName("trace 조회는 persistence의 음수 total을 내부 계약 위반으로 거부한다")
    fun getSourceTraces_negativeTotal_rejectsInternalContractViolation() {
        val query = AdminBidNoticeSourceTraceQuery(11L)
        `when`(factsPort.findByBidNoticeId(11L)).thenReturn(mock(AdminBidNoticeFactsReadModel::class.java))
        `when`(tracePort.findPage(AdminBidNoticeSourceTracePageQuery(11L, 0, 20)))
            .thenReturn(AdminBidNoticeSourceTracePageReadModel(emptyList(), 0, 20, -1))

        assertThatThrownBy { service.getSourceTraces(query) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
            }
    }

    @Test
    @DisplayName("trace 조회는 page·size 오버플로를 facts와 trace 조회 전에 거부한다")
    fun getSourceTraces_invalidPagination_rejectsBeforePorts() {
        assertThatThrownBy { service.getSourceTraces(AdminBidNoticeSourceTraceQuery(13L, page = -1, size = 20)) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
            }
        assertThatThrownBy { service.getSourceTraces(AdminBidNoticeSourceTraceQuery(13L, page = Int.MAX_VALUE, size = 100)) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
            }
        verifyNoInteractions(factsPort, tracePort)
    }

    private fun traceItem(
        status: NaraSourcePayloadJobStatus = NaraSourcePayloadJobStatus.FAILED,
        requestKey: String = "bid-notice-9-page-1",
    ) = AdminBidNoticeSourceTraceReadModel(
        operation = NaraCollectionRunOperation.BID_NOTICE_LIST,
        sourceEndpoint = "bid-notice-list",
        requestKey = requestKey,
        sourcePayloadId = 101L,
        processingJobId = 201L,
        collectionRunId = 301L,
        jobStatus = status,
        processingAttemptCount = 2,
        itemCount = 10,
        succeededItemCount = 0,
        failedItemCount = 10,
        excludedItemCount = 0,
        fetchedAt = OffsetDateTime.parse("2026-08-14T00:00:00Z"),
        updatedAt = OffsetDateTime.parse("2026-08-14T00:01:00Z"),
    )
}
