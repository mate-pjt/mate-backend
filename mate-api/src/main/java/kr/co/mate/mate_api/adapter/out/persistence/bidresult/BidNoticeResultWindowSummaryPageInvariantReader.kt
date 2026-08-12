package kr.co.mate.mate_api.adapter.out.persistence.bidresult

import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultRequestScope
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionMode
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_SOURCE_PAYLOADS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_SOURCE_PAYLOAD_OBSERVATIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_COLLECTION_RUNS
import org.jooq.DSLContext
import org.springframework.stereotype.Repository

/** Backfill Window 요약의 업무 유형과 page 집합이 최초 정상 관측과 일치하는지 검산한다. */
@Repository
class BidNoticeResultWindowSummaryPageInvariantReader(
    private val dsl: DSLContext,
) {
    private val expectedBackfillGroups =
        setOf(
            WindowSummaryGroup(BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_CNSTWK.name, BidType.CONSTRUCTION.name),
            WindowSummaryGroup(BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_THNG.name, BidType.GOODS.name),
            WindowSummaryGroup(BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_SERVC.name, BidType.SERVICE.name),
        )

    fun countViolations(collectionRunId: Long): Long {
        val collectionMode =
            dsl
                .select(NARA_COLLECTION_RUNS.COLLECTION_MODE)
                .from(NARA_COLLECTION_RUNS)
                .where(NARA_COLLECTION_RUNS.ID.eq(collectionRunId))
                .and(NARA_COLLECTION_RUNS.DELETED_AT.isNull)
                .fetchOne(NARA_COLLECTION_RUNS.COLLECTION_MODE)
                ?: return 0
        val rows = findRows(collectionRunId)
        if (rows.isEmpty()) return 0

        val groups = rows.groupBy(WindowPageRow::group)
        var violations = groups.values.sumOf(::countPageViolations)
        if (collectionMode == NaraCollectionMode.BACKFILL.name) {
            violations += expectedBackfillGroups.count { it !in groups }
        }
        return violations
    }

    private fun findRows(collectionRunId: Long): List<WindowPageRow> =
        dsl
            .select(
                BID_NOTICE_RESULT_SOURCE_PAYLOADS.SOURCE_OPERATION,
                BID_NOTICE_RESULT_SOURCE_PAYLOADS.BUSINESS_TYPE,
                BID_NOTICE_RESULT_SOURCE_PAYLOADS.PAGE_NO,
                BID_NOTICE_RESULT_SOURCE_PAYLOAD_OBSERVATIONS.REPORTED_NUM_OF_ROWS,
                BID_NOTICE_RESULT_SOURCE_PAYLOAD_OBSERVATIONS.REPORTED_TOTAL_COUNT,
            ).from(BID_NOTICE_RESULT_SOURCE_PAYLOADS)
            .leftJoin(BID_NOTICE_RESULT_SOURCE_PAYLOAD_OBSERVATIONS)
            .on(
                BID_NOTICE_RESULT_SOURCE_PAYLOAD_OBSERVATIONS.SOURCE_PAYLOAD_ID
                    .eq(BID_NOTICE_RESULT_SOURCE_PAYLOADS.ID),
            ).where(BID_NOTICE_RESULT_SOURCE_PAYLOADS.COLLECTION_RUN_ID.eq(collectionRunId))
            .and(BID_NOTICE_RESULT_SOURCE_PAYLOADS.REQUEST_SCOPE.eq(BidNoticeResultRequestScope.WINDOW.name))
            .and(BID_NOTICE_RESULT_SOURCE_PAYLOADS.DELETED_AT.isNull)
            .orderBy(
                BID_NOTICE_RESULT_SOURCE_PAYLOADS.SOURCE_OPERATION,
                BID_NOTICE_RESULT_SOURCE_PAYLOADS.BUSINESS_TYPE,
                BID_NOTICE_RESULT_SOURCE_PAYLOADS.PAGE_NO,
            ).fetch { row ->
                WindowPageRow(
                    group =
                        WindowSummaryGroup(
                            requireNotNull(row[BID_NOTICE_RESULT_SOURCE_PAYLOADS.SOURCE_OPERATION]),
                            requireNotNull(row[BID_NOTICE_RESULT_SOURCE_PAYLOADS.BUSINESS_TYPE]),
                        ),
                    pageNo = requireNotNull(row[BID_NOTICE_RESULT_SOURCE_PAYLOADS.PAGE_NO]),
                    reportedNumOfRows = row[BID_NOTICE_RESULT_SOURCE_PAYLOAD_OBSERVATIONS.REPORTED_NUM_OF_ROWS],
                    reportedTotalCount = row[BID_NOTICE_RESULT_SOURCE_PAYLOAD_OBSERVATIONS.REPORTED_TOTAL_COUNT],
                )
            }

    private fun countPageViolations(rows: List<WindowPageRow>): Long {
        val firstPage = rows.singleOrNull { it.pageNo == 1 } ?: return 1
        val numOfRows = firstPage.reportedNumOfRows ?: return 0
        val totalCount = firstPage.reportedTotalCount ?: return 0
        val expectedPageCount = maxOf(1L, (totalCount.toLong() + numOfRows - 1L) / numOfRows)
        val pageNumbers = rows.map(WindowPageRow::pageNo)

        var violations = 0L
        if (pageNumbers.size.toLong() != expectedPageCount ||
            pageNumbers.withIndex().any { (index, pageNo) -> pageNo != index + 1 }
        ) {
            violations++
        }
        if (rows.any { row ->
                row.reportedNumOfRows != null &&
                    (row.reportedNumOfRows != numOfRows || row.reportedTotalCount != totalCount)
            }
        ) {
            violations++
        }
        return violations
    }

    private data class WindowSummaryGroup(
        val sourceOperation: String,
        val businessType: String,
    )

    private data class WindowPageRow(
        val group: WindowSummaryGroup,
        val pageNo: Int,
        val reportedNumOfRows: Int?,
        val reportedTotalCount: Int?,
    )
}
