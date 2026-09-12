package kr.co.mate.mate_api.adapter.out.persistence.bid.collectioncoverage

import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageGroup
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoveragePageEvidence
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoveragePageMetadata
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageReason
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageResponseKind
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraSourceOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraBidNoticeQueryType
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_SOURCE_PAYLOADS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_COLLECTION_COVERAGE_PAGES
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_SOURCE_PAYLOAD_PROCESSING_JOBS
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository

/** 현재 Job과 그 Job에 실제 연결된 원문·metadata만 읽는다. 다른 실행의 페이지는 섞지 않는다. */
@Repository
class NaraCollectionCoverageEvidenceReader(
    private val dsl: DSLContext,
) {
    /**
     * 큰 배열을 materialize하기 전에 페이지 수와 식별자 수를 집계한다.
     * @param runId 명시적 증거 계획이 있는 실행이다.
     * @return 60,000 페이지 또는 100,000 식별자를 넘으면 true이며 호출자는 분할 재수집을 요구한다.
     */
    fun exceedsLimit(runId: Long): Boolean {
        val p = NARA_COLLECTION_COVERAGE_PAGES
        val identities = DSL.field("coalesce(sum(cardinality({0})), 0)", Long::class.javaObjectType, p.ROW_IDENTITIES)
        val count =
            dsl
                .select(DSL.count(), identities)
                .from(p)
                .where(p.COLLECTION_RUN_ID.eq(runId))
                .fetchOne()!!
        val jobs =
            dsl.fetchCount(
                NARA_SOURCE_PAYLOAD_PROCESSING_JOBS,
                NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.COLLECTION_RUN_ID
                    .eq(
                        runId,
                    ).and(NARA_SOURCE_PAYLOAD_PROCESSING_JOBS.PAYLOAD_TYPE.eq("BID_NOTICE_LIST")),
            )
        return jobs > 60_000 || count.value1() > 60_000 || count.value2() > 100_000
    }

    /**
     * 삭제되거나 연결이 깨진 원문도 Job을 기준으로 남겨 잘못된 완료 인증을 막는다.
     * @param runId 조회 대상 실행이다. 호출자는 먼저 exceedsLimit로 메모리 한도를 확인한다.
     * @return 현재 Job 상태와 typed 증거이며 metadata가 없는 Job도 포함한다.
     */
    fun read(runId: Long): List<NaraCollectionCoveragePageEvidence> {
        val j = NARA_SOURCE_PAYLOAD_PROCESSING_JOBS
        val raw = BID_NOTICE_SOURCE_PAYLOADS
        val p = NARA_COLLECTION_COVERAGE_PAGES
        return dsl
            .select(*j.fields(), raw.ID, *p.fields())
            .from(j)
            .leftJoin(raw)
            .on(raw.PROCESSING_JOB_ID.eq(j.ID).and(raw.DELETED_AT.isNull))
            .leftJoin(
                p,
            ).on(
                p.PROCESSING_JOB_ID
                    .eq(j.ID)
                    .and(p.SOURCE_PAYLOAD_ID.eq(raw.ID))
                    .and(p.COLLECTION_RUN_ID.eq(j.COLLECTION_RUN_ID)),
            ).where(j.COLLECTION_RUN_ID.eq(runId))
            .and(j.COLLECTION_OPERATION.eq("BID_NOTICE_LIST"))
            .and(j.PAYLOAD_TYPE.eq("BID_NOTICE_LIST"))
            .and(j.DELETED_AT.isNull)
            .orderBy(j.ID)
            .limit(60_001)
            .fetch { record ->
                val group =
                    NaraCollectionCoverageGroup(
                        NaraSourceOperation.entries.single {
                            it.bidType.name == record[j.BUSINESS_TYPE]
                        },
                        NaraBidNoticeQueryType.valueOf(record[j.QUERY_TYPE]!!),
                    )
                val metadata =
                    if (record[p.PROCESSING_JOB_ID] == null) {
                        null
                    } else {
                        NaraCollectionCoveragePageMetadata(
                            NaraCollectionCoverageGroup(
                                NaraSourceOperation.valueOf(record[p.SOURCE_OPERATION]!!),
                                NaraBidNoticeQueryType.valueOf(record[p.QUERY_TYPE]!!),
                            ),
                            record[p.REQUEST_PAGE]!!,
                            record[p.REQUEST_PAGE_SIZE],
                            record[p.WINDOW_START]?.toInstant(),
                            record[p.WINDOW_END_EXCLUSIVE]?.toInstant(),
                            record[p.RESPONSE_PAGE],
                            record[p.RESPONSE_PAGE_SIZE],
                            record[p.TOTAL_COUNT],
                            record[p.ROW_IDENTITIES]!!.filterNotNull(),
                            record[p.PAYLOAD_FINGERPRINT]!!,
                            record[p.INVALID_REASON]?.let(NaraCollectionCoverageReason::valueOf),
                            NaraCollectionCoverageResponseKind.valueOf(record[p.RESPONSE_KIND]!!),
                        )
                    }
                NaraCollectionCoveragePageEvidence(
                    record[j.ID]!!,
                    record[raw.ID],
                    group,
                    record[j.PAGE_NO]!!,
                    metadata,
                    NaraSourcePayloadJobStatus.valueOf(record[j.STATUS]!!),
                    record[j.ITEM_COUNT]!!,
                    record[j.SUCCEEDED_ITEM_COUNT]!!,
                    record[j.FAILED_ITEM_COUNT]!!,
                    record[j.EXCLUDED_ITEM_COUNT]!!,
                )
            }
    }
}
