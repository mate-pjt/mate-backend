package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.application.port.out.bid.publication.BidNoticeUserPublicationEvidenceKind
import kr.co.mate.mate_api.application.port.out.bid.publication.BidNoticeUserPublicationFact
import kr.co.mate.mate_api.application.port.out.bid.publication.BidNoticeUserPublicationRequirementType
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_USER_PUBLICATIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_USER_PUBLICATION_REQUIREMENTS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_COLLECTION_RUNS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime

/** 공고별 필수 수집 기록을 만들고 검증된 최초 시도와 사용자 공개 상태를 저장한다. */
@Repository
internal class BidNoticeUserPublicationStore(
    private val dsl: DSLContext,
    private val clock: Clock,
) {
    /**
     * 저장된 활성 공고의 업무 유형에 맞는 필수 수집 확인 기록을 중복 없이 만든다.
     *
     * 이미 기록이 있으면 아무것도 바꾸지 않아 기존 최초 시도와 공개 이력을 보존하며, 공고를 저장한 시각을 그대로 사용한다.
     *
     * @param notices 필수 수집 기록이 필요한 활성 공고 ID, 업무 유형, 최초 저장 시각
     */
    @Transactional(propagation = Propagation.MANDATORY)
    fun ensureRequirements(notices: List<BidNoticePublicationChecklistSeed>) {
        val queries =
            notices.flatMap { notice ->
                requirementTypes(notice.bidType).map { requirementType ->
                    dsl
                        .insertInto(BID_NOTICE_USER_PUBLICATION_REQUIREMENTS)
                        .set(BID_NOTICE_USER_PUBLICATION_REQUIREMENTS.BID_NOTICE_ID, notice.bidNoticeId)
                        .set(BID_NOTICE_USER_PUBLICATION_REQUIREMENTS.REQUIREMENT_TYPE, requirementType.name)
                        .set(BID_NOTICE_USER_PUBLICATION_REQUIREMENTS.CREATED_AT, notice.noticeCreatedAt)
                        .set(BID_NOTICE_USER_PUBLICATION_REQUIREMENTS.UPDATED_AT, notice.noticeCreatedAt)
                        .onConflict(
                            BID_NOTICE_USER_PUBLICATION_REQUIREMENTS.BID_NOTICE_ID,
                            BID_NOTICE_USER_PUBLICATION_REQUIREMENTS.REQUIREMENT_TYPE,
                        ).doNothing()
                }
            }
        if (queries.isNotEmpty()) dsl.batch(queries).execute()
    }

    /**
     * 실제 수집이 끝났다고 검증한 내용을 최초 시도가 비어 있는 항목에만 기록하고 모든 필수 항목이 채워진 공고를 공개한다.
     *
     * 공고 ID 순서로 공고를 먼저 잠그고 필수 수집 종류 순서로 관련 기록을 잠가 여러 완료가 하나씩 반영되게 한다.
     * 잠근 뒤 필수 항목을 다시 확인하므로 마지막 작업은 앞에서 끝난 수집까지 보고 공개 상태를 만들 수 있다.
     *
     * @param facts 원본 기록 검증을 마친 공고별 실제 수집 완료 사실
     * @return 입력 공고 중 저장 뒤 현재 공개 상태인 공고 ID. 재처리 전에 이미 공개된 공고도 포함한다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    fun project(facts: List<BidNoticeUserPublicationFact>): Set<Long> {
        validateFacts(facts)
        val noticeIds = facts.map(BidNoticeUserPublicationFact::bidNoticeId).distinct().sorted()
        validateCollectionRuns(facts)

        val lockedNotices = lockActiveNotices(noticeIds)
        if (lockedNotices.size != noticeIds.size) {
            invalidInput("활성 상태가 아닌 공고가 최초 시도 사실에 포함되어 있습니다.")
        }

        val lockedRequirements =
            dsl
                .selectFrom(BID_NOTICE_USER_PUBLICATION_REQUIREMENTS)
                .where(BID_NOTICE_USER_PUBLICATION_REQUIREMENTS.BID_NOTICE_ID.`in`(noticeIds))
                .orderBy(
                    BID_NOTICE_USER_PUBLICATION_REQUIREMENTS.BID_NOTICE_ID.asc(),
                    requirementOrderField().asc(),
                ).forUpdate()
                .fetch()

        validateLockedChecklists(lockedNotices, lockedRequirements.map { it.bidNoticeId to it.requirementType })
        val lockedKeys =
            lockedRequirements
                .map { requirement ->
                    required(requirement.bidNoticeId, "잠근 공개 확인 항목의 공고 ID가 없습니다.") to
                        required(requirement.requirementType, "잠근 공개 확인 항목의 필수 수집 종류가 없습니다.")
                }.toSet()
        facts.forEach { fact ->
            if ((fact.bidNoticeId to fact.requirementType.name) !in lockedKeys) {
                invalidInput("공고에 필요한 공개 확인 항목이 없습니다. bidNoticeId=${fact.bidNoticeId}, requirementType=${fact.requirementType}")
            }
        }

        // 다시 확인한 공고는 대부분 최초 시도가 이미 있으므로, 잠근 기록에서 비어 있던 항목만 저장한다.
        val unattemptedKeys = lockedRequirements.filter { it.firstAttemptedAt == null }.map { it.bidNoticeId to it.requirementType }.toSet()
        recordFirstAttempts(facts.filter { (it.bidNoticeId to it.requirementType.name) in unattemptedKeys })
        createPublicationsWhenComplete(noticeIds)
        return findPublishedNoticeIds(noticeIds)
    }

    /** 공개 처리와 사건 생성이 같은 공고를 서로 다른 순서로 기다리지 않도록 공고 ID가 작은 순서로 먼저 잠근다. */
    private fun lockActiveNotices(noticeIds: List<Long>): List<Pair<Long, String>> =
        dsl
            .select(BID_NOTICES.ID, BID_NOTICES.BID_TYPE)
            .from(BID_NOTICES)
            .where(BID_NOTICES.ID.`in`(noticeIds))
            .and(BID_NOTICES.DELETED_AT.isNull)
            .orderBy(BID_NOTICES.ID.asc())
            .forUpdate()
            .fetch { row ->
                required(row[BID_NOTICES.ID], "사용자 공개를 확인할 공고 ID가 없습니다.") to
                    required(row[BID_NOTICES.BID_TYPE], "사용자 공개를 확인할 업무 유형이 없습니다.")
            }

    /** 업무 유형별 필수 수집 종류는 새 공고 저장과 기존 공고 데이터 보정에서 같은 규칙을 사용한다. */
    private fun requirementTypes(bidType: BidType): List<BidNoticeUserPublicationRequirementType> =
        when (bidType) {
            BidType.CONSTRUCTION -> COMMON_REQUIREMENTS
            BidType.GOODS, BidType.SERVICE -> COMMON_REQUIREMENTS + BidNoticeUserPublicationRequirementType.PURCHASE_ITEM
        }

    /** 잘못된 ID, 중복 항목, 필수 수집 종류와 실제 기록이 맞지 않는 입력은 잠금을 잡기 전에 같은 입력 오류로 거부한다. */
    private fun validateFacts(facts: List<BidNoticeUserPublicationFact>) {
        if (facts.isEmpty()) invalidInput("사용자 공개에 반영할 최초 시도 사실이 없습니다.")
        if (facts.any { it.bidNoticeId <= 0L || it.evidenceCollectionRunId <= 0L }) {
            invalidInput("공고 ID와 수집 실행 ID는 양수여야 합니다.")
        }
        if (facts.map { it.bidNoticeId to it.requirementType }.distinct().size != facts.size) {
            invalidInput("한 요청에 같은 공고와 요구사항의 시도 사실이 중복되어 있습니다.")
        }
        facts.forEach { fact ->
            if (fact.evidenceKind !in allowedEvidenceKinds(fact.requirementType)) {
                invalidInput("요구사항과 원본 근거 종류가 맞지 않습니다. requirementType=${fact.requirementType}, evidenceKind=${fact.evidenceKind}")
            }
        }
    }

    /** 전달된 수집 실행 ID가 모두 실제로 저장되어 있는지 먼저 확인해, 잘못된 입력을 같은 오류로 처리한다. */
    private fun validateCollectionRuns(facts: List<BidNoticeUserPublicationFact>) {
        val runIds = facts.map(BidNoticeUserPublicationFact::evidenceCollectionRunId).distinct().sorted()
        val existingRunIds =
            dsl
                .select(NARA_COLLECTION_RUNS.ID)
                .from(NARA_COLLECTION_RUNS)
                .where(NARA_COLLECTION_RUNS.ID.`in`(runIds))
                .and(NARA_COLLECTION_RUNS.DELETED_AT.isNull)
                .fetchSet(NARA_COLLECTION_RUNS.ID)
        if (existingRunIds.size != runIds.size) invalidInput("존재하지 않는 수집 실행이 최초 시도 근거에 포함되어 있습니다.")
    }

    /** 잠근 기록이 활성 공고에 필요한 필수 수집 종류와 정확히 일치할 때만 최초 시도를 기록한다. */
    private fun validateLockedChecklists(
        activeNotices: List<Pair<Long, String>>,
        lockedRequirementValues: List<Pair<Long?, String?>>,
    ) {
        val lockedTypesByNotice =
            lockedRequirementValues.groupBy(
                keySelector = { required(it.first, "잠근 공개 확인 항목의 공고 ID가 없습니다.") },
                valueTransform = { required(it.second, "잠근 공개 확인 항목의 필수 수집 종류가 없습니다.") },
            )
        activeNotices.forEach { (noticeId, storedBidType) ->
            val bidType = storedBidType.toBidType()
            val expectedTypes = requirementTypes(bidType).map { it.name }.toSet()
            val lockedTypes = lockedTypesByNotice[noticeId].orEmpty().toSet()
            if (lockedTypes != expectedTypes) {
                invalidInput(
                    "공고의 공개 확인 항목이 업무 유형과 맞지 않습니다. " +
                        "bidNoticeId=$noticeId, expected=$expectedTypes, actual=$lockedTypes",
                )
            }
        }
    }

    /** 각 필수 수집 종류에 맞는 실제 기록만 받아 작업 전체의 실패가 공고별 시도로 잘못 섞이지 않게 한다. */
    private fun allowedEvidenceKinds(requirementType: BidNoticeUserPublicationRequirementType): Set<BidNoticeUserPublicationEvidenceKind> =
        when (requirementType) {
            BidNoticeUserPublicationRequirementType.LICENSE_LIMIT,
            BidNoticeUserPublicationRequirementType.PARTICIPATION_REGION,
            -> setOf(BidNoticeUserPublicationEvidenceKind.ENRICHMENT_STATUS)
            BidNoticeUserPublicationRequirementType.PURCHASE_ITEM ->
                setOf(BidNoticeUserPublicationEvidenceKind.PURCHASE_ITEM_TARGET)
            BidNoticeUserPublicationRequirementType.BASE_AMOUNT ->
                setOf(
                    BidNoticeUserPublicationEvidenceKind.BASE_AMOUNT_TARGET,
                    BidNoticeUserPublicationEvidenceKind.SOURCE_PAYLOAD_JOB,
                )
        }

    /**
     * 최초 시도 정보가 모두 비어 있을 때만 한 번 기록해 같은 요청의 재전달이나 후속 재수집이 처음 기록을 덮어쓰지 못하게 한다.
     *
     * 한 완료 요청에 공고가 100건까지 들어오므로 공고마다 DB를 왕복하지 않고 한 묶음으로 보낸다.
     */
    private fun recordFirstAttempts(facts: List<BidNoticeUserPublicationFact>) {
        if (facts.isEmpty()) return
        val updates =
            facts.map { fact ->
                dsl
                    .update(BID_NOTICE_USER_PUBLICATION_REQUIREMENTS)
                    .set(BID_NOTICE_USER_PUBLICATION_REQUIREMENTS.FIRST_ATTEMPTED_AT, fact.sourceAttemptedAt)
                    .set(BID_NOTICE_USER_PUBLICATION_REQUIREMENTS.FIRST_OUTCOME, fact.outcome.name)
                    .set(BID_NOTICE_USER_PUBLICATION_REQUIREMENTS.EVIDENCE_KIND, fact.evidenceKind.name)
                    .set(BID_NOTICE_USER_PUBLICATION_REQUIREMENTS.EVIDENCE_COLLECTION_RUN_ID, fact.evidenceCollectionRunId)
                    .set(BID_NOTICE_USER_PUBLICATION_REQUIREMENTS.UPDATED_AT, fact.sourceAttemptedAt)
                    .where(BID_NOTICE_USER_PUBLICATION_REQUIREMENTS.BID_NOTICE_ID.eq(fact.bidNoticeId))
                    .and(BID_NOTICE_USER_PUBLICATION_REQUIREMENTS.REQUIREMENT_TYPE.eq(fact.requirementType.name))
                    .and(BID_NOTICE_USER_PUBLICATION_REQUIREMENTS.FIRST_ATTEMPTED_AT.isNull)
            }
        dsl.batch(updates).execute()
    }

    /** 필수 수집을 모두 시도했지만 아직 공개되지 않은 공고에 시도 근거 시각과 실제 공개 기록 작성 시각을 각각 한 번만 남긴다. */
    private fun createPublicationsWhenComplete(noticeIds: List<Long>) {
        val publishedAt = DSL.max(BID_NOTICE_USER_PUBLICATION_REQUIREMENTS.FIRST_ATTEMPTED_AT)
        val completed =
            dsl
                .select(BID_NOTICE_USER_PUBLICATION_REQUIREMENTS.BID_NOTICE_ID, publishedAt)
                .from(BID_NOTICE_USER_PUBLICATION_REQUIREMENTS)
                .where(BID_NOTICE_USER_PUBLICATION_REQUIREMENTS.BID_NOTICE_ID.`in`(noticeIds))
                .andNotExists(
                    dsl
                        .selectOne()
                        .from(BID_NOTICE_USER_PUBLICATIONS)
                        .where(BID_NOTICE_USER_PUBLICATIONS.BID_NOTICE_ID.eq(BID_NOTICE_USER_PUBLICATION_REQUIREMENTS.BID_NOTICE_ID)),
                ).groupBy(BID_NOTICE_USER_PUBLICATION_REQUIREMENTS.BID_NOTICE_ID)
                .having(DSL.count().eq(DSL.count(BID_NOTICE_USER_PUBLICATION_REQUIREMENTS.FIRST_ATTEMPTED_AT)))
                .orderBy(BID_NOTICE_USER_PUBLICATION_REQUIREMENTS.BID_NOTICE_ID.asc())
                .fetch()
        if (completed.isEmpty()) return

        // 회차 후보 복사가 끝날 때까지 기다린 다음 시각을 읽어, 복사 뒤 저장된 공고가 앞 구간에 끼어 누락되지 않게 한다.
        // 공고 → 필수 수집 기록의 기존 잠금 순서는 유지하고, 후보 복사 쪽에서는 이 두 행을 잠그지 않는다.
        dsl.execute("LOCK TABLE bid_notice_user_publications IN ROW EXCLUSIVE MODE")
        val firstAvailableAt = OffsetDateTime.now(clock)
        dsl
            .insertInto(
                BID_NOTICE_USER_PUBLICATIONS,
                BID_NOTICE_USER_PUBLICATIONS.BID_NOTICE_ID,
                BID_NOTICE_USER_PUBLICATIONS.PUBLISHED_AT,
                BID_NOTICE_USER_PUBLICATIONS.FIRST_AVAILABLE_AT,
            ).valuesOfRows(completed.map { DSL.row(it.value1(), it.value2(), firstAvailableAt) })
            .onConflict(BID_NOTICE_USER_PUBLICATIONS.BID_NOTICE_ID)
            .doNothing()
            .execute()
    }

    /** 이번 입력에 속한 공고 중 공개 행이 있는 ID를 돌려줘 완료 요청 재처리에서도 보류 사건을 다시 전달하게 한다. */
    private fun findPublishedNoticeIds(noticeIds: List<Long>): Set<Long> =
        dsl
            .select(BID_NOTICE_USER_PUBLICATIONS.BID_NOTICE_ID)
            .from(BID_NOTICE_USER_PUBLICATIONS)
            .where(BID_NOTICE_USER_PUBLICATIONS.BID_NOTICE_ID.`in`(noticeIds))
            .orderBy(BID_NOTICE_USER_PUBLICATIONS.BID_NOTICE_ID.asc())
            .fetch(BID_NOTICE_USER_PUBLICATIONS.BID_NOTICE_ID)
            .filterNotNull()
            .toSet()

    /** 동시에 처리되는 수집끼리 잠금 순서가 엇갈리지 않도록 공고 ID와 필수 수집 종류의 정렬 순서를 고정한다. */
    private fun requirementOrderField() =
        DSL
            .choose(BID_NOTICE_USER_PUBLICATION_REQUIREMENTS.REQUIREMENT_TYPE)
            .`when`(BidNoticeUserPublicationRequirementType.LICENSE_LIMIT.name, 0)
            .`when`(BidNoticeUserPublicationRequirementType.PARTICIPATION_REGION.name, 1)
            .`when`(BidNoticeUserPublicationRequirementType.BASE_AMOUNT.name, 2)
            .`when`(BidNoticeUserPublicationRequirementType.PURCHASE_ITEM.name, 3)
            .otherwise(4)

    /** 데이터베이스 필수값이 없으면 저장 상태가 잘못된 것으로 보고 공개 여부 반영을 중단한다. */
    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    /** 저장된 업무 유형 문자열을 필수 수집 규칙에 사용하는 값으로 바꾸고 지원하지 않는 값은 입력 오류로 처리한다. */
    private fun String.toBidType(): BidType =
        try {
            BidType.valueOf(this)
        } catch (_: IllegalArgumentException) {
            invalidInput("공고 업무 유형이 올바르지 않습니다. bidType=$this")
        }

    /** 호출자가 제공한 공고·필수 수집 종류·실제 기록이 서로 맞지 않으면 같은 입력 오류로 반환한다. */
    private fun invalidInput(message: String): Nothing = throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, message)

    /** 저장소에서 읽은 필수 상태나 집계 결과가 성립하지 않으면 내부 저장 오류로 중단한다. */
    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private companion object {
        val COMMON_REQUIREMENTS =
            listOf(
                BidNoticeUserPublicationRequirementType.LICENSE_LIMIT,
                BidNoticeUserPublicationRequirementType.PARTICIPATION_REGION,
                BidNoticeUserPublicationRequirementType.BASE_AMOUNT,
            )
    }
}

/**
 * 공고를 저장하는 작업에서 필수 수집 확인 기록을 만들 때 사용하는 공고 정보다.
 *
 * @property bidNoticeId 서버에 저장된 활성 공고 ID
 * @property bidType 공고에 필요한 필수 수집 종류를 결정하는 업무 유형
 * @property noticeCreatedAt 필수 수집 기록의 생성·수정 시각으로 사용할 공고 최초 저장 시각
 */
internal data class BidNoticePublicationChecklistSeed(
    val bidNoticeId: Long,
    val bidType: BidType,
    val noticeCreatedAt: OffsetDateTime,
)
