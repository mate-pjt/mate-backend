package kr.co.mate.mate_api.adapter.out.persistence.bidresult

import kr.co.mate.mate_api.adapter.out.persistence.bid.classification.BidNoticeClassificationSqlOrder
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultParticipantPageCondition
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultParticipantPageReadModel
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultPublicQueryPort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultSectionCondition
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultSectionReadModel
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeSectionCollectionFacts
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultRecheckPhase
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultRecheckStatus
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.service.BidNoticeResultClassificationIdentityPolicy
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_PARTICIPANTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_RECHECK_STATES
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.Field
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime

/** 활성 공고의 공개 개찰·낙찰 section과 최신 결과의 참여업체 page를 조회한다. */
@Repository
internal class BidNoticeResultPublicQueryPersistenceAdapter(
    private val dsl: DSLContext,
    private val factsReader: BidNoticeResultCollectionFactsReader,
) : BidNoticeResultPublicQueryPort {
    /** active 공고 업무유형을 검산하고 selection에 해당하는 latest 결과 section을 조회한다. */
    override fun findSection(condition: BidNoticeResultSectionCondition): BidNoticeResultSectionReadModel? {
        val notice = findActiveNotice(condition.bidNoticeId) ?: return null
        validateBusinessType(notice, condition.businessType)
        val collectionFacts =
            factsReader.read(setOf(condition.bidNoticeId))[condition.bidNoticeId]?.collectionFacts
                ?: BidNoticeSectionCollectionFacts(false)
        val latestResults = findLatestResults(condition.bidNoticeId, condition.bidClsfcNo, condition.businessType)
        val hasAnyNoticeResults =
            latestResults.isNotEmpty() ||
                (condition.bidClsfcNo != null && hasAnyActiveResult(condition.bidNoticeId))
        if (latestResults.isEmpty()) {
            return BidNoticeResultSectionReadModel(
                bidNoticeId = condition.bidNoticeId,
                collectionFacts = collectionFacts,
                noticePlannedOpenAt = notice.plannedOpenAt,
                noticeRecheck = if (hasAnyNoticeResults) null else findNoticeRecheck(condition.bidNoticeId),
                results = emptyList(),
                hasAnyNoticeResults = hasAnyNoticeResults,
            )
        }

        val resultIds = latestResults.map(ResultRow::id)
        val firstPlaces = findOpeningFirstPlaces(resultIds)
        val rechecks = findResultRechecks(resultIds)
        val previousRebids = findPreviousRebids(resultIds)
        return BidNoticeResultSectionReadModel(
            bidNoticeId = condition.bidNoticeId,
            collectionFacts = collectionFacts,
            noticePlannedOpenAt = notice.plannedOpenAt,
            noticeRecheck = null,
            results =
                latestResults.map { result ->
                    result.toReadModel(
                        firstPlace = firstPlaces[result.id],
                        recheck = rechecks[result.id to result.status.recheckPhase()],
                        previousRebid = previousRebids[result.id],
                    )
                },
            hasAnyNoticeResults = true,
        )
    }

    /** active 공고에서 업무유형을 읽고 latest result 소유권을 검산해 참여업체 page를 조회한다. */
    override fun findParticipants(condition: BidNoticeResultParticipantPageCondition): BidNoticeResultParticipantPageReadModel? {
        val notice = findActiveNotice(condition.bidNoticeId) ?: return null
        val latestResult =
            findLatestResults(condition.bidNoticeId, null, notice.businessType)
                .singleOrNull { it.id == condition.bidResultId } ?: return null
        val totalElements =
            dsl
                .selectCount()
                .from(BID_NOTICE_RESULT_PARTICIPANTS)
                .where(BID_NOTICE_RESULT_PARTICIPANTS.BID_RESULT_ID.eq(condition.bidResultId))
                .and(BID_NOTICE_RESULT_PARTICIPANTS.DELETED_AT.isNull)
                .fetchOne(0, Long::class.java)
                ?: persistenceError("활성 참여업체 수를 조회할 수 없습니다.")
        val participants =
            dsl
                .select(
                    BID_NOTICE_RESULT_PARTICIPANTS.OPENING_RANK,
                    BID_NOTICE_RESULT_PARTICIPANTS.PARTICIPANT_NAME,
                    BID_NOTICE_RESULT_PARTICIPANTS.PARTICIPANT_CEO_NAME,
                    BID_NOTICE_RESULT_PARTICIPANTS.BID_AT,
                    BID_NOTICE_RESULT_PARTICIPANTS.BID_RATE,
                    BID_NOTICE_RESULT_PARTICIPANTS.BID_AMOUNT,
                    BID_NOTICE_RESULT_PARTICIPANTS.RESULT_REMARK,
                ).from(BID_NOTICE_RESULT_PARTICIPANTS)
                .where(BID_NOTICE_RESULT_PARTICIPANTS.BID_RESULT_ID.eq(condition.bidResultId))
                .and(BID_NOTICE_RESULT_PARTICIPANTS.DELETED_AT.isNull)
                .orderBy(
                    numericOpeningRank().asc().nullsLast(),
                    BID_NOTICE_RESULT_PARTICIPANTS.SOURCE_ROW_ORDER,
                    BID_NOTICE_RESULT_PARTICIPANTS.ID,
                ).offset(condition.offset)
                .limit(condition.size)
                .fetch { row ->
                    BidNoticeResultParticipantPageReadModel.Participant(
                        rank = row[BID_NOTICE_RESULT_PARTICIPANTS.OPENING_RANK],
                        companyName = row[BID_NOTICE_RESULT_PARTICIPANTS.PARTICIPANT_NAME],
                        ceoName = row[BID_NOTICE_RESULT_PARTICIPANTS.PARTICIPANT_CEO_NAME],
                        bidAt = row[BID_NOTICE_RESULT_PARTICIPANTS.BID_AT],
                        bidRate = row[BID_NOTICE_RESULT_PARTICIPANTS.BID_RATE],
                        bidAmount = row[BID_NOTICE_RESULT_PARTICIPANTS.BID_AMOUNT],
                        resultRemark = row[BID_NOTICE_RESULT_PARTICIPANTS.RESULT_REMARK],
                    )
                }
        return BidNoticeResultParticipantPageReadModel(
            bidNoticeId = condition.bidNoticeId,
            bidResultId = latestResult.id,
            bidClassificationNo = latestResult.bidClassificationNo,
            rebidNo = latestResult.rebidNo,
            participants = participants,
            totalElements = totalElements,
        )
    }

    /** 결과 요약과 participant가 같은 latest 선택을 사용하고 최종 결과는 canonical 분류 순서로 반환한다. */
    private fun findLatestResults(
        bidNoticeId: Long,
        bidClsfcNo: String?,
        businessType: BidType,
    ): List<ResultRow> {
        val newerResult = BID_NOTICE_RESULTS.`as`("newer_result")
        return dsl
            .select(
                BID_NOTICE_RESULTS.ID,
                BID_NOTICE_RESULTS.BID_CLSFC_NO,
                BID_NOTICE_RESULTS.RBID_NO,
                BID_NOTICE_RESULTS.RESULT_STATUS,
                BID_NOTICE_RESULTS.PLANNED_OPEN_AT,
                BID_NOTICE_RESULTS.ACTUAL_OPEN_AT,
                BID_NOTICE_RESULTS.PARTICIPANT_COUNT,
                BID_NOTICE_RESULTS.OPENING_RESULT_MESSAGE,
                BID_NOTICE_RESULTS.WINNER_NAME,
                BID_NOTICE_RESULTS.WINNER_BUSINESS_NO,
                BID_NOTICE_RESULTS.WINNER_CEO_NAME,
                BID_NOTICE_RESULTS.WINNER_ADDRESS,
                BID_NOTICE_RESULTS.WINNER_PHONE,
                BID_NOTICE_RESULTS.SUCCESSFUL_BID_AMOUNT,
                BID_NOTICE_RESULTS.SUCCESSFUL_BID_RATE,
                BID_NOTICE_RESULTS.SUCCESSFUL_BID_DATE,
                BID_NOTICE_RESULTS.FAILING_REASON,
                BID_NOTICE_RESULTS.REBID_REASON,
                BID_NOTICE_RESULTS.REBID_DEADLINE_AT,
                BID_NOTICE_RESULTS.REBID_OPEN_AT,
            ).from(BID_NOTICE_RESULTS)
            .where(BID_NOTICE_RESULTS.BID_NOTICE_ID.eq(bidNoticeId))
            .and(bidClsfcNo?.let(BID_NOTICE_RESULTS.BID_CLSFC_NO::eq) ?: DSL.noCondition())
            .and(BID_NOTICE_RESULTS.DELETED_AT.isNull)
            .andNotExists(
                dsl
                    .selectOne()
                    .from(newerResult)
                    .where(newerResult.BID_NOTICE_ID.eq(BID_NOTICE_RESULTS.BID_NOTICE_ID))
                    .and(newerResult.BID_CLSFC_NO.eq(BID_NOTICE_RESULTS.BID_CLSFC_NO))
                    .and(newerResult.DELETED_AT.isNull)
                    .and(
                        newerResult.RBID_NO.gt(BID_NOTICE_RESULTS.RBID_NO).or(
                            newerResult.RBID_NO
                                .eq(BID_NOTICE_RESULTS.RBID_NO)
                                .and(newerResult.ID.gt(BID_NOTICE_RESULTS.ID)),
                        ),
                    ),
            ).orderBy(BidNoticeClassificationSqlOrder.ascending(BID_NOTICE_RESULTS.BID_CLSFC_NO))
            .fetch { row ->
                ResultRow(
                    id = required(row[BID_NOTICE_RESULTS.ID], "공개 결과 ID가 없습니다."),
                    bidClassificationNo =
                        resultClassificationNo(
                            value = row[BID_NOTICE_RESULTS.BID_CLSFC_NO],
                            businessType = businessType,
                        ),
                    rebidNo = required(row[BID_NOTICE_RESULTS.RBID_NO], "공개 결과 재입찰번호가 없습니다."),
                    status = enumValue(row[BID_NOTICE_RESULTS.RESULT_STATUS], "공개 결과 상태"),
                    plannedOpenAt = row[BID_NOTICE_RESULTS.PLANNED_OPEN_AT],
                    actualOpenAt = row[BID_NOTICE_RESULTS.ACTUAL_OPEN_AT],
                    participantCount = row[BID_NOTICE_RESULTS.PARTICIPANT_COUNT],
                    openingResultMessage = row[BID_NOTICE_RESULTS.OPENING_RESULT_MESSAGE],
                    winnerName = row[BID_NOTICE_RESULTS.WINNER_NAME],
                    winnerBusinessNo = row[BID_NOTICE_RESULTS.WINNER_BUSINESS_NO],
                    winnerCeoName = row[BID_NOTICE_RESULTS.WINNER_CEO_NAME],
                    winnerAddress = row[BID_NOTICE_RESULTS.WINNER_ADDRESS],
                    winnerPhone = row[BID_NOTICE_RESULTS.WINNER_PHONE],
                    successfulBidAmount = row[BID_NOTICE_RESULTS.SUCCESSFUL_BID_AMOUNT],
                    successfulBidRate = row[BID_NOTICE_RESULTS.SUCCESSFUL_BID_RATE],
                    successfulBidDate = row[BID_NOTICE_RESULTS.SUCCESSFUL_BID_DATE],
                    failingReason = row[BID_NOTICE_RESULTS.FAILING_REASON],
                    rebidReason = row[BID_NOTICE_RESULTS.REBID_REASON],
                    rebidDeadlineAt = row[BID_NOTICE_RESULTS.REBID_DEADLINE_AT],
                    rebidOpenAt = row[BID_NOTICE_RESULTS.REBID_OPEN_AT],
                )
            }
    }

    /** selected 결과 유무와 분리해 공고 전체 active 결과 존재 여부만 확인한다. */
    private fun hasAnyActiveResult(bidNoticeId: Long): Boolean =
        dsl.fetchExists(
            dsl
                .selectOne()
                .from(BID_NOTICE_RESULTS)
                .where(BID_NOTICE_RESULTS.BID_NOTICE_ID.eq(bidNoticeId))
                .and(BID_NOTICE_RESULTS.DELETED_AT.isNull),
        )

    /** soft-delete되지 않은 공고의 업무유형과 예정 개찰시각을 조회한다. */
    private fun findActiveNotice(bidNoticeId: Long): NoticeRow? =
        dsl
            .select(BID_NOTICES.ID, BID_NOTICES.BID_TYPE, BID_NOTICES.OPEN_DATE)
            .from(BID_NOTICES)
            .where(BID_NOTICES.ID.eq(bidNoticeId))
            .and(BID_NOTICES.DELETED_AT.isNull)
            .fetchOne { row ->
                NoticeRow(
                    id = required(row[BID_NOTICES.ID], "공개 결과 공고 ID가 없습니다."),
                    businessType = enumValue(row[BID_NOTICES.BID_TYPE], "공개 결과 공고 업무 유형"),
                    plannedOpenAt = row[BID_NOTICES.OPEN_DATE],
                )
            }

    /** resolver가 전달한 업무유형과 같은 read snapshot의 active 공고 업무유형을 검산한다. */
    private fun validateBusinessType(
        notice: NoticeRow,
        expected: BidType,
    ) {
        if (notice.businessType != expected) {
            persistenceError(
                "공개 결과 공고 업무 유형이 selection과 일치하지 않습니다. " +
                    "bidNoticeId=${notice.id}, expected=$expected, actual=${notice.businessType}",
            )
        }
    }

    private fun findNoticeRecheck(bidNoticeId: Long): BidNoticeResultSectionReadModel.Recheck? =
        dsl
            .select(
                BID_NOTICE_RESULT_RECHECK_STATES.PHASE,
                BID_NOTICE_RESULT_RECHECK_STATES.RECHECK_STATUS,
                BID_NOTICE_RESULT_RECHECK_STATES.NEXT_CHECK_AT,
            ).from(BID_NOTICE_RESULT_RECHECK_STATES)
            .where(BID_NOTICE_RESULT_RECHECK_STATES.BID_NOTICE_ID.eq(bidNoticeId))
            .and(BID_NOTICE_RESULT_RECHECK_STATES.BID_RESULT_ID.isNull)
            .and(BID_NOTICE_RESULT_RECHECK_STATES.PHASE.eq(BidNoticeResultRecheckPhase.OPENING_RESULT.name))
            .and(BID_NOTICE_RESULT_RECHECK_STATES.DELETED_AT.isNull)
            .fetchOne { row -> row.toRecheck() }

    private fun findResultRechecks(
        resultIds: List<Long>,
    ): Map<Pair<Long, BidNoticeResultRecheckPhase>, BidNoticeResultSectionReadModel.Recheck> =
        dsl
            .select(
                BID_NOTICE_RESULT_RECHECK_STATES.BID_RESULT_ID,
                BID_NOTICE_RESULT_RECHECK_STATES.PHASE,
                BID_NOTICE_RESULT_RECHECK_STATES.RECHECK_STATUS,
                BID_NOTICE_RESULT_RECHECK_STATES.NEXT_CHECK_AT,
            ).from(BID_NOTICE_RESULT_RECHECK_STATES)
            .where(BID_NOTICE_RESULT_RECHECK_STATES.BID_RESULT_ID.`in`(resultIds))
            .and(BID_NOTICE_RESULT_RECHECK_STATES.DELETED_AT.isNull)
            .fetch()
            .associate { row ->
                val resultId = required(row[BID_NOTICE_RESULT_RECHECK_STATES.BID_RESULT_ID], "result recheck의 result ID가 없습니다.")
                val recheck = row.toRecheck()
                (resultId to recheck.phase) to recheck
            }

    private fun findOpeningFirstPlaces(resultIds: List<Long>): Map<Long, BidNoticeResultSectionReadModel.Participant> =
        dsl
            .select(
                BID_NOTICE_RESULT_PARTICIPANTS.BID_RESULT_ID,
                BID_NOTICE_RESULT_PARTICIPANTS.OPENING_RANK,
                BID_NOTICE_RESULT_PARTICIPANTS.PARTICIPANT_NAME,
                BID_NOTICE_RESULT_PARTICIPANTS.PARTICIPANT_CEO_NAME,
                BID_NOTICE_RESULT_PARTICIPANTS.BID_AT,
                BID_NOTICE_RESULT_PARTICIPANTS.BID_RATE,
                BID_NOTICE_RESULT_PARTICIPANTS.BID_AMOUNT,
                BID_NOTICE_RESULT_PARTICIPANTS.RESULT_REMARK,
            ).distinctOn(BID_NOTICE_RESULT_PARTICIPANTS.BID_RESULT_ID)
            .from(BID_NOTICE_RESULT_PARTICIPANTS)
            .where(BID_NOTICE_RESULT_PARTICIPANTS.BID_RESULT_ID.`in`(resultIds))
            .and(BID_NOTICE_RESULT_PARTICIPANTS.DELETED_AT.isNull)
            .and(numericOpeningRank().eq(1))
            .orderBy(
                BID_NOTICE_RESULT_PARTICIPANTS.BID_RESULT_ID,
                BID_NOTICE_RESULT_PARTICIPANTS.SOURCE_ROW_ORDER,
                BID_NOTICE_RESULT_PARTICIPANTS.ID,
            ).fetch()
            .associate { row ->
                required(row[BID_NOTICE_RESULT_PARTICIPANTS.BID_RESULT_ID], "개찰 1위 result ID가 없습니다.") to
                    BidNoticeResultSectionReadModel.Participant(
                        rank = row[BID_NOTICE_RESULT_PARTICIPANTS.OPENING_RANK],
                        companyName = row[BID_NOTICE_RESULT_PARTICIPANTS.PARTICIPANT_NAME],
                        ceoName = row[BID_NOTICE_RESULT_PARTICIPANTS.PARTICIPANT_CEO_NAME],
                        bidAt = row[BID_NOTICE_RESULT_PARTICIPANTS.BID_AT],
                        bidRate = row[BID_NOTICE_RESULT_PARTICIPANTS.BID_RATE],
                        bidAmount = row[BID_NOTICE_RESULT_PARTICIPANTS.BID_AMOUNT],
                        resultRemark = row[BID_NOTICE_RESULT_PARTICIPANTS.RESULT_REMARK],
                    )
            }

    private fun findPreviousRebids(resultIds: List<Long>): Map<Long, BidNoticeResultSectionReadModel.Rebid> {
        val current = BID_NOTICE_RESULTS.`as`("current_result")
        val previous = BID_NOTICE_RESULTS.`as`("previous_result")
        return dsl
            .select(
                current.ID,
                previous.ID,
                previous.RBID_NO,
                previous.REBID_REASON,
                previous.REBID_DEADLINE_AT,
                previous.REBID_OPEN_AT,
            ).distinctOn(current.ID)
            .from(current)
            .join(previous)
            .on(previous.BID_NOTICE_ID.eq(current.BID_NOTICE_ID))
            .and(previous.BID_CLSFC_NO.eq(current.BID_CLSFC_NO))
            .and(previous.RBID_NO.lt(current.RBID_NO))
            .and(previous.RESULT_STATUS.eq(BidNoticeResultStatus.REBID.name))
            .and(previous.DELETED_AT.isNull)
            .where(current.ID.`in`(resultIds))
            .and(current.DELETED_AT.isNull)
            .orderBy(current.ID, previous.RBID_NO.desc(), previous.ID.desc())
            .fetch()
            .mapNotNull { row ->
                val currentResultId = required(row[current.ID], "현재 재입찰 결과 ID가 없습니다.")
                val deadlineAt = row[previous.REBID_DEADLINE_AT]
                val openAt = row[previous.REBID_OPEN_AT]
                if (deadlineAt == null && openAt == null) return@mapNotNull null
                currentResultId to
                    rebidReadModel(
                        resultId = required(row[previous.ID], "직전 재입찰 결과 ID가 없습니다."),
                        rebidNo = required(row[previous.RBID_NO], "직전 재입찰번호가 없습니다."),
                        reason = row[previous.REBID_REASON],
                        deadlineAt = deadlineAt,
                        openAt = openAt,
                    )
            }.toMap()
    }

    private fun ResultRow.toReadModel(
        firstPlace: BidNoticeResultSectionReadModel.Participant?,
        recheck: BidNoticeResultSectionReadModel.Recheck?,
        previousRebid: BidNoticeResultSectionReadModel.Rebid?,
    ): BidNoticeResultSectionReadModel.ResultSummary {
        val winner = winner()
        val currentRebid =
            if (status == BidNoticeResultStatus.REBID && (rebidDeadlineAt != null || rebidOpenAt != null)) {
                rebidReadModel(id, rebidNo, rebidReason, rebidDeadlineAt, rebidOpenAt)
            } else {
                null
            }
        return BidNoticeResultSectionReadModel.ResultSummary(
            bidResultId = id,
            bidClassificationNo = bidClassificationNo,
            rebidNo = rebidNo,
            resultStatus = status,
            plannedOpenAt = plannedOpenAt,
            actualOpenAt = actualOpenAt,
            participantCount = participantCount,
            openingResultMessage = openingResultMessage,
            openingFirstPlace = firstPlace,
            winner = winner,
            failingReason = failingReason,
            rebid = if (status == BidNoticeResultStatus.REBID) currentRebid else previousRebid,
            recheck = recheck,
        )
    }

    private fun ResultRow.winner(): BidNoticeResultSectionReadModel.Winner? {
        val hasName = winnerName != null
        val hasBusinessNo = winnerBusinessNo != null
        if (hasName != hasBusinessNo) persistenceError("낙찰업체 식별값이 부분적으로만 저장되어 있습니다. resultId=$id")
        if (!hasName) {
            if (status == BidNoticeResultStatus.AWARDED) persistenceError("AWARDED 결과에 낙찰업체가 없습니다. resultId=$id")
            return null
        }
        if (status != BidNoticeResultStatus.AWARDED) persistenceError("AWARDED가 아닌 결과에 낙찰업체가 있습니다. resultId=$id")
        return BidNoticeResultSectionReadModel.Winner(
            companyName = requireNotNull(winnerName),
            businessNo = requireNotNull(winnerBusinessNo),
            ceoName = winnerCeoName,
            address = winnerAddress,
            phone = winnerPhone,
            successfulBidAmount = successfulBidAmount,
            successfulBidRate = successfulBidRate,
            successfulBidDate = successfulBidDate,
        )
    }

    private fun rebidReadModel(
        resultId: Long,
        rebidNo: String,
        reason: String?,
        deadlineAt: OffsetDateTime?,
        openAt: OffsetDateTime?,
    ): BidNoticeResultSectionReadModel.Rebid =
        BidNoticeResultSectionReadModel.Rebid(
            previousBidResultId = resultId,
            previousRebidNo = rebidNo,
            reason = reason,
            bidDeadlineAt = deadlineAt ?: persistenceError("REBID 결과에 입찰마감시각이 없습니다. resultId=$resultId"),
            openAt = openAt ?: persistenceError("REBID 결과에 다음 개찰시각이 없습니다. resultId=$resultId"),
        )

    private fun org.jooq.Record.toRecheck(): BidNoticeResultSectionReadModel.Recheck {
        val phase = enumValue<BidNoticeResultRecheckPhase>(this[BID_NOTICE_RESULT_RECHECK_STATES.PHASE], "재확인 phase")
        val status = enumValue<BidNoticeResultRecheckStatus>(this[BID_NOTICE_RESULT_RECHECK_STATES.RECHECK_STATUS], "재확인 상태")
        val nextCheckAt = this[BID_NOTICE_RESULT_RECHECK_STATES.NEXT_CHECK_AT]
        if ((status == BidNoticeResultRecheckStatus.ACTIVE) != (nextCheckAt != null)) {
            persistenceError("재확인 상태와 nextCheckAt이 일치하지 않습니다. phase=$phase, status=$status")
        }
        return BidNoticeResultSectionReadModel.Recheck(phase, status, nextCheckAt)
    }

    private fun BidNoticeResultStatus.recheckPhase(): BidNoticeResultRecheckPhase =
        when (this) {
            BidNoticeResultStatus.NOT_PUBLISHED,
            BidNoticeResultStatus.UNSUCCESSFUL,
            BidNoticeResultStatus.REBID,
            -> BidNoticeResultRecheckPhase.OPENING_RESULT

            BidNoticeResultStatus.OPENED,
            BidNoticeResultStatus.AWARD_PENDING,
            BidNoticeResultStatus.AWARDED,
            -> BidNoticeResultRecheckPhase.FINAL_AWARD
        }

    private fun numericOpeningRank(): Field<Int> =
        DSL.`when`(
            BID_NOTICE_RESULT_PARTICIPANTS.OPENING_RANK.likeRegex("^[1-9][0-9]*$"),
            BID_NOTICE_RESULT_PARTICIPANTS.OPENING_RANK.cast(Int::class.java),
        )

    /** 저장된 결과 분류번호가 공사 원천 key 또는 물품·용역 canonical identity인지 검산한다. */
    private fun resultClassificationNo(
        value: String?,
        businessType: BidType,
    ): String {
        if (!BidNoticeResultClassificationIdentityPolicy.isValid(businessType, value)) {
            persistenceError(
                "공개 결과 입찰분류번호가 업무 유형과 일치하지 않습니다. " +
                    "businessType=$businessType, value=$value",
            )
        }
        return requireNotNull(value)
    }

    private inline fun <reified T : Enum<T>> enumValue(
        value: String?,
        label: String,
    ): T =
        try {
            enumValueOf(required(value, "$label 값이 없습니다."))
        } catch (_: IllegalArgumentException) {
            persistenceError("지원하지 않는 $label 값입니다. value=$value")
        }

    private fun <T> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private data class NoticeRow(
        val id: Long,
        val businessType: BidType,
        val plannedOpenAt: OffsetDateTime?,
    )

    private data class ResultRow(
        val id: Long,
        val bidClassificationNo: String,
        val rebidNo: String,
        val status: BidNoticeResultStatus,
        val plannedOpenAt: OffsetDateTime?,
        val actualOpenAt: OffsetDateTime?,
        val participantCount: Int?,
        val openingResultMessage: String?,
        val winnerName: String?,
        val winnerBusinessNo: String?,
        val winnerCeoName: String?,
        val winnerAddress: String?,
        val winnerPhone: String?,
        val successfulBidAmount: BigDecimal?,
        val successfulBidRate: BigDecimal?,
        val successfulBidDate: LocalDate?,
        val failingReason: String?,
        val rebidReason: String?,
        val rebidDeadlineAt: OffsetDateTime?,
        val rebidOpenAt: OffsetDateTime?,
    )
}
