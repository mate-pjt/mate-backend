package kr.co.mate.mate_api.adapter.out.persistence.bid.adminfacts

import kr.co.mate.mate_api.application.port.out.bid.adminnotice.result.AdminBidNoticeCurrentOperationJobs
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.ContractMethod
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_SOURCE_PAYLOADS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_USER_PUBLICATIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_COLLECTION_RUNS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_COLLECTION_RUN_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_COLLECTION_RUN_OPERATIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_SOURCE_PAYLOAD_PROCESSING_JOBS
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Component
import java.time.OffsetDateTime

/** 관리자 화면에 필요한 공고 기본 정보와 최근 수집 실행·원문 처리 상태를 읽는다. */
@Component
internal class AdminBidNoticeCoreCollectionFactsReader(
    private val dsl: DSLContext,
) {
    fun read(bidNoticeIds: Set<Long>): AdminBidNoticeCoreCollectionFacts {
        val latestRuns = findLatestRuns(bidNoticeIds)
        return AdminBidNoticeCoreCollectionFacts(
            notices = findNotices(bidNoticeIds),
            latestRuns = latestRuns,
            currentRunOperations = findCurrentRunOperations(latestRuns.values.map { it.id }.toSet()),
            currentRunJobs = findCurrentRunJobs(latestRuns.values.map { it.id }.toSet()),
            lastCollectedAt = findLastCollectedAt(bidNoticeIds),
        )
    }

    /** 관리자에게는 모든 공고를 보여주면서 각 공고에 사용자 공개 기록이 있는지도 함께 읽는다. */
    private fun findNotices(bidNoticeIds: Set<Long>): Map<Long, AdminBidNoticeCoreFacts> {
        val userPublished =
            DSL
                .field(
                    DSL
                        .exists(
                            DSL
                                .selectOne()
                                .from(BID_NOTICE_USER_PUBLICATIONS)
                                .where(BID_NOTICE_USER_PUBLICATIONS.BID_NOTICE_ID.eq(BID_NOTICES.ID)),
                        ),
                ).`as`("user_published")
        return dsl
            .select(
                BID_NOTICES.ID,
                BID_NOTICES.BID_TYPE,
                userPublished,
                BID_NOTICES.NOTICE_PUBLISHED_AT,
                BID_NOTICES.CONTRACT_METHOD,
                BID_NOTICES.ESTIMATED_PRICE,
                BID_NOTICES.VAT_AMOUNT,
                BID_NOTICES.UPDATED_AT,
            ).from(BID_NOTICES)
            .where(BID_NOTICES.ID.`in`(bidNoticeIds))
            .and(BID_NOTICES.DELETED_AT.isNull)
            .fetchMap(
                { requiredAdminFact(it[BID_NOTICES.ID], "공고 ID가 없습니다.") },
                {
                    AdminBidNoticeCoreFacts(
                        bidType = adminFactEnum(requiredAdminFact(it[BID_NOTICES.BID_TYPE], "공고 유형이 없습니다.")),
                        userPublished = requiredAdminFact(it[userPublished], "사용자 공개 여부가 없습니다."),
                        noticePublishedAt = it[BID_NOTICES.NOTICE_PUBLISHED_AT],
                        contractMethod = it[BID_NOTICES.CONTRACT_METHOD]?.let { value -> adminFactEnum<ContractMethod>(value) },
                        estimatedPrice = it[BID_NOTICES.ESTIMATED_PRICE],
                        vatAmount = it[BID_NOTICES.VAT_AMOUNT],
                        updatedAt = requiredAdminFact(it[BID_NOTICES.UPDATED_AT], "공고 수정시각이 없습니다."),
                    )
                },
            )
    }

    private fun findLatestRuns(bidNoticeIds: Set<Long>): Map<Long, AdminBidNoticeLatestRunFacts> =
        dsl
            .select(
                NARA_COLLECTION_RUN_NOTICES.BID_NOTICE_ID,
                NARA_COLLECTION_RUNS.ID,
                NARA_COLLECTION_RUNS.STATUS,
            ).distinctOn(NARA_COLLECTION_RUN_NOTICES.BID_NOTICE_ID)
            .from(NARA_COLLECTION_RUN_NOTICES)
            .join(NARA_COLLECTION_RUNS)
            .on(NARA_COLLECTION_RUNS.ID.eq(NARA_COLLECTION_RUN_NOTICES.COLLECTION_RUN_ID))
            .where(NARA_COLLECTION_RUN_NOTICES.BID_NOTICE_ID.`in`(bidNoticeIds))
            .and(NARA_COLLECTION_RUN_NOTICES.DELETED_AT.isNull)
            .and(NARA_COLLECTION_RUNS.DELETED_AT.isNull)
            .orderBy(
                NARA_COLLECTION_RUN_NOTICES.BID_NOTICE_ID.asc(),
                NARA_COLLECTION_RUN_NOTICES.COLLECTION_RUN_ID.desc(),
                NARA_COLLECTION_RUN_NOTICES.ID.desc(),
            ).fetchMap(
                { requiredAdminFact(it[NARA_COLLECTION_RUN_NOTICES.BID_NOTICE_ID], "Run 공고 ID가 없습니다.") },
                {
                    AdminBidNoticeLatestRunFacts(
                        id = requiredAdminFact(it[NARA_COLLECTION_RUNS.ID], "Collection Run ID가 없습니다."),
                        status = adminFactEnum(requiredAdminFact(it[NARA_COLLECTION_RUNS.STATUS], "Collection Run 상태가 없습니다.")),
                    )
                },
            )

    private fun findCurrentRunJobs(
        collectionRunIds: Set<Long>,
    ): Map<Long, Map<NaraCollectionRunOperation, AdminBidNoticeCurrentOperationJobs>> {
        if (collectionRunIds.isEmpty()) return emptyMap()
        val count = DSL.count()
        val rows =
            dsl
                .select(
                    NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.COLLECTION_RUN_ID,
                    NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.COLLECTION_OPERATION,
                    NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.STATUS,
                    count,
                ).from(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS)
                .where(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.COLLECTION_RUN_ID.`in`(collectionRunIds))
                .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.COLLECTION_OPERATION.`in`(CURRENT_RUN_OPERATIONS.map { it.name }))
                .and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.DELETED_AT.isNull)
                .groupBy(
                    NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.COLLECTION_RUN_ID,
                    NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.COLLECTION_OPERATION,
                    NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.STATUS,
                ).fetch()

        return rows
            .groupBy {
                requiredAdminFact(it[NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.COLLECTION_RUN_ID], "Job Run ID가 없습니다.")
            }.mapValues { (_, runRows) ->
                runRows
                    .groupBy {
                        adminFactEnum<NaraCollectionRunOperation>(
                            requiredAdminFact(it[NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.COLLECTION_OPERATION], "Job operation이 없습니다."),
                        )
                    }.mapValues { (_, operationRows) ->
                        val counts =
                            operationRows.associate {
                                adminFactEnum<NaraSourcePayloadJobStatus>(
                                    requiredAdminFact(it[NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.STATUS], "Job 상태가 없습니다."),
                                ) to requiredAdminFact(it[count], "Job 집계 수가 없습니다.")
                            }
                        AdminBidNoticeCurrentOperationJobs(
                            totalCount = counts.values.sum(),
                            failedCount = counts[NaraSourcePayloadJobStatus.FAILED] ?: 0,
                            partiallyProcessedCount = counts[NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED] ?: 0,
                            pendingCount = PENDING_JOB_STATUSES.sumOf { counts[it] ?: 0 },
                        )
                    }
            }
    }

    private fun findCurrentRunOperations(
        collectionRunIds: Set<Long>,
    ): Map<Long, Map<NaraCollectionRunOperation, AdminBidNoticeOperationFacts>> {
        if (collectionRunIds.isEmpty()) return emptyMap()
        return dsl
            .select(
                NARA_COLLECTION_RUN_OPERATIONS.COLLECTION_RUN_ID,
                NARA_COLLECTION_RUN_OPERATIONS.OPERATION,
                NARA_COLLECTION_RUN_OPERATIONS.STATUS,
                NARA_COLLECTION_RUN_OPERATIONS.UPDATED_AT,
            ).from(NARA_COLLECTION_RUN_OPERATIONS)
            .where(NARA_COLLECTION_RUN_OPERATIONS.COLLECTION_RUN_ID.`in`(collectionRunIds))
            .and(NARA_COLLECTION_RUN_OPERATIONS.DELETED_AT.isNull)
            .fetchGroups {
                requiredAdminFact(it[NARA_COLLECTION_RUN_OPERATIONS.COLLECTION_RUN_ID], "operation Run ID가 없습니다.")
            }.mapValues { (_, rows) ->
                rows.associate { row ->
                    val operation =
                        adminFactEnum<NaraCollectionRunOperation>(
                            requiredAdminFact(row[NARA_COLLECTION_RUN_OPERATIONS.OPERATION], "operation 유형이 없습니다."),
                        )
                    operation to
                        AdminBidNoticeOperationFacts(
                            status =
                                adminFactEnum(
                                    requiredAdminFact(row[NARA_COLLECTION_RUN_OPERATIONS.STATUS], "operation 상태가 없습니다."),
                                ),
                            updatedAt = requiredAdminFact(row[NARA_COLLECTION_RUN_OPERATIONS.UPDATED_AT], "operation 수정시각이 없습니다."),
                        )
                }
            }
    }

    private fun findLastCollectedAt(bidNoticeIds: Set<Long>): Map<Long, OffsetDateTime> {
        val lastFetchedAt = DSL.max(BID_NOTICE_SOURCE_PAYLOADS.FETCHED_AT)
        return dsl
            .select(NARA_COLLECTION_RUN_NOTICES.BID_NOTICE_ID, lastFetchedAt)
            .from(NARA_COLLECTION_RUN_NOTICES)
            .join(BID_NOTICE_SOURCE_PAYLOADS)
            .on(BID_NOTICE_SOURCE_PAYLOADS.ID.eq(NARA_COLLECTION_RUN_NOTICES.SOURCE_PAYLOAD_ID))
            .where(NARA_COLLECTION_RUN_NOTICES.BID_NOTICE_ID.`in`(bidNoticeIds))
            .and(NARA_COLLECTION_RUN_NOTICES.DELETED_AT.isNull)
            .and(BID_NOTICE_SOURCE_PAYLOADS.DELETED_AT.isNull)
            .groupBy(NARA_COLLECTION_RUN_NOTICES.BID_NOTICE_ID)
            .fetchMap(
                { requiredAdminFact(it[NARA_COLLECTION_RUN_NOTICES.BID_NOTICE_ID], "수집 공고 ID가 없습니다.") },
                { requiredAdminFact(it[lastFetchedAt], "최종 수집시각이 없습니다.") },
            )
    }

    private companion object {
        val CURRENT_RUN_OPERATIONS =
            setOf(
                NaraCollectionRunOperation.BID_NOTICE_LIST,
                NaraCollectionRunOperation.LICENSE_LIMIT,
                NaraCollectionRunOperation.PARTICIPATION_REGION,
            )
        val PENDING_JOB_STATUSES =
            setOf(
                NaraSourcePayloadJobStatus.RECEIVED,
                NaraSourcePayloadJobStatus.PROCESSING,
                NaraSourcePayloadJobStatus.RETRY_WAIT,
            )
    }
}

internal data class AdminBidNoticeCoreCollectionFacts(
    val notices: Map<Long, AdminBidNoticeCoreFacts>,
    val latestRuns: Map<Long, AdminBidNoticeLatestRunFacts>,
    val currentRunOperations: Map<Long, Map<NaraCollectionRunOperation, AdminBidNoticeOperationFacts>>,
    val currentRunJobs: Map<Long, Map<NaraCollectionRunOperation, AdminBidNoticeCurrentOperationJobs>>,
    val lastCollectedAt: Map<Long, OffsetDateTime>,
)

internal data class AdminBidNoticeOperationFacts(
    val status: NaraCollectionRunOperationStatus,
    val updatedAt: OffsetDateTime,
)

internal data class AdminBidNoticeCoreFacts(
    val bidType: BidType,
    val userPublished: Boolean,
    val noticePublishedAt: OffsetDateTime?,
    val contractMethod: ContractMethod?,
    val estimatedPrice: Long?,
    val vatAmount: Long?,
    val updatedAt: OffsetDateTime,
)

internal data class AdminBidNoticeLatestRunFacts(
    val id: Long,
    val status: NaraCollectionRunStatus,
)
