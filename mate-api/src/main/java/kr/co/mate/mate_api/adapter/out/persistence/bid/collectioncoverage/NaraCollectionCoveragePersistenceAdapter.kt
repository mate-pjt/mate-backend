package kr.co.mate.mate_api.adapter.out.persistence.bid.collectioncoverage

import kr.co.mate.mate_api.application.port.out.bid.collectioncoverage.NaraCollectionCoverageCompletionPort
import kr.co.mate.mate_api.application.port.out.bid.collectioncoverage.NaraCollectionCoveragePagePort
import kr.co.mate.mate_api.application.port.out.bid.collectioncoverage.NaraCollectionCoveragePort
import kr.co.mate.mate_api.application.port.out.bid.collectioncoverage.NaraCollectionCoverageSnapshot
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageCheck
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageGroup
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageGroupAssessment
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoveragePageMetadata
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoveragePlan
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageStatus
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageVerifier
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraSourceOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraBidNoticeQueryType
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_COLLECTION_COVERAGE_GROUPS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_COLLECTION_COVERAGE_PAGES
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_COLLECTION_COVERAGE_PLANS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_COLLECTION_COVERAGE_VERIFICATIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_SOURCE_PAYLOAD_PROCESSING_JOBS
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraCollectionCoverageErrorCode
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime
import java.time.ZoneOffset

/** 불변 계획과 typed 증거의 jOOQ 저장소다. 완료 검증 정책은 순수 domain verifier가 소유한다. */
@Repository
class NaraCollectionCoveragePersistenceAdapter(
    private val dsl: DSLContext,
    private val reader: NaraCollectionCoverageEvidenceReader,
) : NaraCollectionCoveragePort,
    NaraCollectionCoveragePagePort,
    NaraCollectionCoverageCompletionPort {
    private val verifier = NaraCollectionCoverageVerifier()

    override fun findPlan(runId: Long): NaraCollectionCoveragePlan? {
        val p = NARA_COLLECTION_COVERAGE_PLANS
        val g = NARA_COLLECTION_COVERAGE_GROUPS
        val plan = dsl.selectFrom(p).where(p.COLLECTION_RUN_ID.eq(runId)).fetchOne() ?: return null
        val groups =
            dsl
                .selectFrom(g)
                .where(g.COLLECTION_RUN_ID.eq(runId))
                .limit(7)
                .fetch {
                    NaraCollectionCoverageGroup(
                        NaraSourceOperation.valueOf(it.sourceOperation!!),
                        NaraBidNoticeQueryType.valueOf(it.queryType!!),
                    )
                }.toSet()
        return NaraCollectionCoveragePlan(
            plan.version!!,
            plan.windowStart!!.toInstant(),
            plan.windowEndExclusive!!.toInstant(),
            plan.pageSize!!,
            groups,
        )
    }

    @Transactional(propagation = Propagation.MANDATORY)
    override fun savePlan(
        runId: Long,
        plan: NaraCollectionCoveragePlan,
    ) {
        val p = NARA_COLLECTION_COVERAGE_PLANS
        val g = NARA_COLLECTION_COVERAGE_GROUPS
        dsl
            .insertInto(p)
            .set(p.COLLECTION_RUN_ID, runId)
            .set(p.VERSION, plan.version)
            .set(
                p.WINDOW_START,
                plan.windowStart.atOffset(ZoneOffset.UTC),
            ).set(p.WINDOW_END_EXCLUSIVE, plan.windowEndExclusive.atOffset(ZoneOffset.UTC))
            .set(p.PAGE_SIZE, plan.pageSize)
            .execute()
        dsl
            .batch(
                plan.expectedGroups.map {
                    dsl
                        .insertInto(
                            g,
                        ).set(g.COLLECTION_RUN_ID, runId)
                        .set(g.SOURCE_OPERATION, it.sourceOperation.name)
                        .set(g.QUERY_TYPE, it.queryType.name)
                },
            ).execute()
    }

    override fun findSnapshot(runId: Long): NaraCollectionCoverageSnapshot {
        val plan = findPlan(runId) ?: return NaraCollectionCoverageSnapshot(null, emptyList(), null)
        val v = NARA_COLLECTION_COVERAGE_VERIFICATIONS
        val verification =
            dsl
                .select(DSL.count(), DSL.max(v.VERIFIED_AT))
                .from(v)
                .where(v.COLLECTION_RUN_ID.eq(runId))
                .fetchOne()!!
        val verifiedAt = if (verification.value1() == plan.expectedGroups.size) verification.value2() else null
        val limited = reader.exceedsLimit(runId)
        return NaraCollectionCoverageSnapshot(plan, if (limited) emptyList() else reader.read(runId), verifiedAt, limited)
    }

    @Transactional(propagation = Propagation.MANDATORY)
    override fun validatePageIdentity(
        runId: Long,
        requestKey: String,
        metadata: NaraCollectionCoveragePageMetadata,
    ) {
        if (findPlan(runId) == null) return
        val j = NARA_SOURCE_PAYLOAD_PROCESSING_JOBS
        val p = NARA_COLLECTION_COVERAGE_PAGES
        // run→operation 잠금이 잡힌 상태라 동시 접수가 이 조회와 INSERT 사이에 끼어들지 못한다.
        val existing =
            dsl
                .select(j.REQUEST_KEY, p.PAYLOAD_FINGERPRINT)
                .from(j)
                .leftJoin(p)
                .on(p.PROCESSING_JOB_ID.eq(j.ID))
                .where(j.COLLECTION_RUN_ID.eq(runId))
                .and(j.COLLECTION_OPERATION.eq("BID_NOTICE_LIST"))
                .and(j.BUSINESS_TYPE.eq(metadata.group.sourceOperation.bidType.name))
                .and(j.QUERY_TYPE.eq(metadata.group.queryType.name))
                .and(j.PAGE_NO.eq(metadata.requestPage))
                .and(j.DELETED_AT.isNull)
                .fetchOne() ?: return
        if (existing[j.REQUEST_KEY] != requestKey || existing[p.PAYLOAD_FINGERPRINT] != metadata.payloadFingerprint) {
            throw MateException(NaraCollectionCoverageErrorCode.PAGE_CONFLICT)
        }
    }

    @Transactional(propagation = Propagation.MANDATORY)
    override fun saveAcceptedPage(
        runId: Long,
        payloadId: Long,
        jobId: Long,
        metadata: NaraCollectionCoveragePageMetadata,
    ) {
        if (findPlan(runId) == null) return
        val p = NARA_COLLECTION_COVERAGE_PAGES
        dsl
            .insertInto(p)
            .set(p.PROCESSING_JOB_ID, jobId)
            .set(p.SOURCE_PAYLOAD_ID, payloadId)
            .set(p.COLLECTION_RUN_ID, runId)
            .set(p.SOURCE_OPERATION, metadata.group.sourceOperation.name)
            .set(p.QUERY_TYPE, metadata.group.queryType.name)
            .set(p.REQUEST_PAGE, metadata.requestPage)
            .set(p.REQUEST_PAGE_SIZE, metadata.requestPageSize)
            .set(
                p.WINDOW_START,
                metadata.windowStart?.atOffset(ZoneOffset.UTC),
            ).set(p.WINDOW_END_EXCLUSIVE, metadata.windowEndExclusive?.atOffset(ZoneOffset.UTC))
            .set(
                p.RESPONSE_PAGE,
                metadata.responsePage,
            ).set(p.RESPONSE_PAGE_SIZE, metadata.responsePageSize)
            .set(p.TOTAL_COUNT, metadata.totalCount)
            .set(p.ROW_IDENTITIES, metadata.rowIdentities.toTypedArray())
            .set(p.PAYLOAD_FINGERPRINT, metadata.payloadFingerprint)
            .set(p.INVALID_REASON, metadata.invalidReason?.name)
            .set(p.RESPONSE_KIND, metadata.responseKind.name)
            .execute()
    }

    @Transactional(propagation = Propagation.MANDATORY)
    override fun completeAfterOperationLock(
        runId: Long,
        completedAt: OffsetDateTime,
    ) {
        val snapshot = findSnapshot(runId)
        // 생성 이후 서버 시계가 역행해도 미래 범위를 완료 증거로 확정하지 않는다.
        if (snapshot.plan?.windowEndExclusive?.isAfter(completedAt.toInstant()) == true) {
            throw MateException(NaraCollectionCoverageErrorCode.INCOMPLETE_EVIDENCE)
        }
        val assessment = verifier.verify(snapshot.plan, snapshot.pages, snapshot.limitExceeded)
        when (assessment.status) {
            NaraCollectionCoverageStatus.LEGACY_UNVERIFIED -> return
            NaraCollectionCoverageStatus.INVALID -> throw MateException(NaraCollectionCoverageErrorCode.INVALID_EVIDENCE)
            NaraCollectionCoverageStatus.PENDING -> throw MateException(NaraCollectionCoverageErrorCode.INCOMPLETE_EVIDENCE)
            NaraCollectionCoverageStatus.VERIFIED -> Unit
        }
        saveVerifiedGroups(runId, completedAt, assessment.groups)
    }

    @Transactional(propagation = Propagation.MANDATORY)
    override fun recordVerifiedGroupsAfterOperationLock(
        runId: Long,
        failedAt: OffsetDateTime,
    ) {
        val snapshot = findSnapshot(runId)
        if (snapshot.plan?.windowEndExclusive?.isAfter(failedAt.toInstant()) == true) return
        val assessment = verifier.verify(snapshot.plan, snapshot.pages, snapshot.limitExceeded)
        val verified =
            assessment.groups.filter {
                it.queryProof == NaraCollectionCoverageCheck.COMPLETE &&
                    it.normalization == NaraCollectionCoverageCheck.COMPLETE
            }
        saveVerifiedGroups(runId, failedAt, verified)
    }

    /** 전체 실행이 실패해도 이미 완료된 그룹의 근거를 지우지 않고 첫 확정 시각을 유지한다. */
    private fun saveVerifiedGroups(
        runId: Long,
        verifiedAt: OffsetDateTime,
        groups: List<NaraCollectionCoverageGroupAssessment>,
    ) {
        if (groups.isEmpty()) return
        val v = NARA_COLLECTION_COVERAGE_VERIFICATIONS
        dsl
            .batch(
                groups.map {
                    dsl
                        .insertInto(
                            v,
                        ).set(
                            v.COLLECTION_RUN_ID,
                            runId,
                        ).set(v.SOURCE_OPERATION, it.group.sourceOperation.name)
                        .set(v.QUERY_TYPE, it.group.queryType.name)
                        .set(v.VERIFIED_AT, verifiedAt)
                        .set(v.PAGE_COUNT, it.expectedPageCount!!)
                        .set(v.TOTAL_COUNT, it.totalCount!!)
                        .onConflict(v.COLLECTION_RUN_ID, v.SOURCE_OPERATION, v.QUERY_TYPE)
                        .doNothing()
                },
            ).execute()
    }
}
