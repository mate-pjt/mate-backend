package kr.co.mate.mate_api.adapter.out.persistence.bidresult

import kr.co.mate.mate_api.adapter.out.persistence.bid.classification.BidNoticeClassificationSqlOrder
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultParticipantPageCondition
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultParticipantPageReadModel
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultPublicQueryPort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultSectionCondition
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultSectionReadModel
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultSectionScope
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
import org.jooq.Record
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime

/** 삭제되지 않은 모든 개찰·낙찰 이력과 요청한 정확한 결과 회차의 참여업체 page를 조회한다. */
@Repository
internal class BidNoticeResultPublicQueryPersistenceAdapter(
    private val dsl: DSLContext,
    private val factsReader: BidNoticeResultCollectionFactsReader,
    private val otherWinnerStore: BidNoticeResultOtherWinnerStore,
) : BidNoticeResultPublicQueryPort {
    private val businessNumberFormat = Regex("[0-9]{10}|[0-9]{3}-[0-9]{2}-[0-9]{5}")

    /** 삭제되지 않은 결과 전체의 ID·분류·회차를 검산한 뒤 요청한 분류 범위의 모든 회차를 조회한다. */
    override fun findSection(condition: BidNoticeResultSectionCondition): BidNoticeResultSectionReadModel? {
        val notice = findActiveNotice(condition.bidNoticeId) ?: return null
        validateBusinessType(notice, condition.businessType)
        val requestedClassifications =
            when (condition.scope) {
                BidNoticeResultSectionScope.NOTICE -> emptyList()
                BidNoticeResultSectionScope.ALL_CLASSIFICATIONS -> condition.canonicalBidClassificationNos
                BidNoticeResultSectionScope.SELECTED_CLASSIFICATION -> listOfNotNull(condition.selectedBidClassificationNo)
            }
        val snapshot =
            factsReader
                .readByClassification(mapOf(condition.bidNoticeId to requestedClassifications.toSet()))
                .getValue(condition.bidNoticeId)
        val allResults = findActiveResults(condition.bidNoticeId, condition.businessType)
        validateAllResults(allResults, condition)
        val scopedResults =
            if (condition.scope == BidNoticeResultSectionScope.SELECTED_CLASSIFICATION) {
                allResults.filter { it.bidClassificationNo == condition.selectedBidClassificationNo }
            } else {
                allResults
            }
        val classificationFacts =
            requestedClassifications.map { classificationNo ->
                val facts =
                    snapshot.classifications[classificationNo]
                        ?: persistenceError("요청 분류 facts가 없습니다. bidClsfcNo=$classificationNo")
                BidNoticeResultSectionReadModel.ClassificationFacts(
                    classificationNo,
                    facts.hasSuccessfulEvidence,
                    facts.hasNoDataEvidence,
                    facts.hasFailureEvidence,
                    facts.hasResults,
                    facts.collectionFacts,
                )
            }
        val allIdentities = allResults.map { BidNoticeResultSectionReadModel.ResultIdentity(it.id, it.bidClassificationNo, it.rebidNo) }
        if (scopedResults.isEmpty()) {
            return BidNoticeResultSectionReadModel(
                bidNoticeId = condition.bidNoticeId,
                collectionFacts = snapshot.notice.collectionFacts,
                noticePlannedOpenAt = notice.plannedOpenAt,
                noticeRecheck = if (allResults.isNotEmpty()) null else findNoticeRecheck(condition.bidNoticeId),
                results = emptyList(),
                allActiveResultIdentities = allIdentities,
                classificationFacts = classificationFacts,
                hasAnyNoticeResults = allResults.isNotEmpty(),
            )
        }

        val resultIds = scopedResults.map(ResultRow::id)
        val otherWinners = otherWinnerStore.findByResultIds(resultIds)
        val winners = scopedResults.associate { it.id to listOfNotNull(it.winner()) + otherWinners[it.id].orEmpty() }
        val firstPlaces = findOpeningFirstPlaces(winners)
        val rechecks = findResultRechecks(resultIds)
        val previousRebids = findPreviousRebids(resultIds)
        return BidNoticeResultSectionReadModel(
            bidNoticeId = condition.bidNoticeId,
            collectionFacts = snapshot.notice.collectionFacts,
            noticePlannedOpenAt = notice.plannedOpenAt,
            noticeRecheck = null,
            results =
                scopedResults.map { result ->
                    val orderedWinners = firstPlaces[result.id]?.winners ?: winners.getValue(result.id)
                    result
                        .toReadModel(
                            firstPlace = firstPlaces[result.id]?.participant,
                            recheck = rechecks[result.id to result.status.recheckPhase()],
                            previousRebid = previousRebids[result.id],
                        ).copy(winner = orderedWinners.firstOrNull()?.copy(otherWinners = orderedWinners.drop(1)))
                },
            allActiveResultIdentities = allIdentities,
            classificationFacts = classificationFacts,
            hasAnyNoticeResults = allResults.isNotEmpty(),
        )
    }

    /** 삭제되지 않은 공고가 요청한 정확한 결과 회차를 소유하는지 검산해 참여업체 page를 조회한다. */
    override fun findParticipants(condition: BidNoticeResultParticipantPageCondition): BidNoticeResultParticipantPageReadModel? {
        val owner = findActiveParticipantResultOwner(condition.bidNoticeId, condition.bidResultId) ?: return null
        val totalElements =
            dsl
                .selectCount()
                .from(BID_NOTICE_RESULT_PARTICIPANTS)
                .where(BID_NOTICE_RESULT_PARTICIPANTS.BID_RESULT_ID.eq(owner.id))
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
                .where(BID_NOTICE_RESULT_PARTICIPANTS.BID_RESULT_ID.eq(owner.id))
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
            bidNoticeId = owner.bidNoticeId,
            bidResultId = owner.id,
            bidClassificationNo = owner.bidClassificationNo,
            rebidNo = owner.rebidNo,
            participants = participants,
            totalElements = totalElements,
        )
    }

    /** 삭제되지 않은 공고가 소유한 삭제되지 않은 결과 한 건의 실제 분류·회차를 조회한다. */
    private fun findActiveParticipantResultOwner(
        bidNoticeId: Long,
        bidResultId: Long,
    ): ParticipantResultOwnerRow? =
        dsl
            .select(
                BID_NOTICES.ID,
                BID_NOTICES.BID_TYPE,
                BID_NOTICE_RESULTS.ID,
                BID_NOTICE_RESULTS.BID_CLSFC_NO,
                BID_NOTICE_RESULTS.RBID_NO,
            ).from(BID_NOTICE_RESULTS)
            .join(BID_NOTICES)
            .on(BID_NOTICES.ID.eq(BID_NOTICE_RESULTS.BID_NOTICE_ID))
            .where(BID_NOTICES.ID.eq(bidNoticeId))
            .and(BID_NOTICES.DELETED_AT.isNull)
            .and(BID_NOTICE_RESULTS.ID.eq(bidResultId))
            .and(BID_NOTICE_RESULTS.BID_NOTICE_ID.eq(bidNoticeId))
            .and(BID_NOTICE_RESULTS.DELETED_AT.isNull)
            .fetchOne { row ->
                val businessType = enumValue<BidType>(row[BID_NOTICES.BID_TYPE], "공고 업무 유형")
                ParticipantResultOwnerRow(
                    id = required(row[BID_NOTICE_RESULTS.ID], "참여업체 조회 결과 ID가 없습니다."),
                    bidNoticeId = required(row[BID_NOTICES.ID], "참여업체 조회 공고 ID가 없습니다."),
                    bidClassificationNo =
                        resultClassificationNo(
                            row[BID_NOTICE_RESULTS.BID_CLSFC_NO],
                            businessType,
                        ),
                    rebidNo = required(row[BID_NOTICE_RESULTS.RBID_NO], "참여업체 조회 재입찰번호가 없습니다."),
                )
            }

    /** 삭제되지 않은 모든 결과를 분류 오름차순·회차 역순으로 읽어 공고 결과 이력을 검산한다. */
    private fun findActiveResults(
        bidNoticeId: Long,
        businessType: BidType,
    ): List<ResultRow> =
        dsl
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
            .and(BID_NOTICE_RESULTS.DELETED_AT.isNull)
            .orderBy(
                *BidNoticeClassificationSqlOrder.ascending(BID_NOTICE_RESULTS.BID_CLSFC_NO).toTypedArray(),
                BID_NOTICE_RESULTS.RBID_NO.desc(),
                BID_NOTICE_RESULTS.ID.desc(),
            ).fetch { row ->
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

    /** 전체 active 결과에서 분류·회차 중복을 먼저 막고 물품·용역 결과가 full catalog에 속하는지 검산한다. */
    private fun validateAllResults(
        results: List<ResultRow>,
        condition: BidNoticeResultSectionCondition,
    ) {
        if (results.groupBy { it.bidClassificationNo to it.rebidNo }.any { it.value.size != 1 }) {
            persistenceError("동일 분류·회차의 active 결과가 두 건 이상입니다.")
        }
        if (
            condition.businessType != BidType.CONSTRUCTION &&
            results.any { it.bidClassificationNo !in condition.canonicalBidClassificationNos }
        ) {
            persistenceError("active 결과가 full canonical catalog 밖에 있습니다.")
        }
    }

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

    /** 응답 범위의 정확한 결과 ID들에 귀속된 재확인 상태를 읽고 같은 결과·phase 중복을 오류로 처리한다. */
    private fun findResultRechecks(
        resultIds: List<Long>,
    ): Map<Pair<Long, BidNoticeResultRecheckPhase>, BidNoticeResultSectionReadModel.Recheck> {
        val entries =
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
                .map { row ->
                    val resultId = required(row[BID_NOTICE_RESULT_RECHECK_STATES.BID_RESULT_ID], "result recheck의 result ID가 없습니다.")
                    val recheck = row.toRecheck()
                    (resultId to recheck.phase) to recheck
                }
        return uniqueResultRelationMap(entries, "result recheck")
    }

    /** 회차별 첫 번째 활성 1순위 행의 번호만 같은 회차 낙찰자와 비교하고, 참여업체 번호는 공개 조회 모델에 남기지 않는다. */
    private fun findOpeningFirstPlaces(winnersById: Map<Long, List<BidNoticeResultSectionReadModel.Winner>>): Map<Long, OpeningFirstPlace> =
        dsl
            .select(
                BID_NOTICE_RESULT_PARTICIPANTS.BID_RESULT_ID,
                BID_NOTICE_RESULT_PARTICIPANTS.OPENING_RANK,
                BID_NOTICE_RESULT_PARTICIPANTS.PARTICIPANT_BUSINESS_NO,
                BID_NOTICE_RESULT_PARTICIPANTS.PARTICIPANT_NAME,
                BID_NOTICE_RESULT_PARTICIPANTS.PARTICIPANT_CEO_NAME,
                BID_NOTICE_RESULT_PARTICIPANTS.BID_AT,
                BID_NOTICE_RESULT_PARTICIPANTS.BID_RATE,
                BID_NOTICE_RESULT_PARTICIPANTS.BID_AMOUNT,
                BID_NOTICE_RESULT_PARTICIPANTS.RESULT_REMARK,
            ).distinctOn(BID_NOTICE_RESULT_PARTICIPANTS.BID_RESULT_ID)
            .from(BID_NOTICE_RESULT_PARTICIPANTS)
            .where(BID_NOTICE_RESULT_PARTICIPANTS.BID_RESULT_ID.`in`(winnersById.keys))
            .and(BID_NOTICE_RESULT_PARTICIPANTS.DELETED_AT.isNull)
            .and(numericOpeningRank().eq(1))
            .orderBy(
                BID_NOTICE_RESULT_PARTICIPANTS.BID_RESULT_ID,
                BID_NOTICE_RESULT_PARTICIPANTS.SOURCE_ROW_ORDER,
                BID_NOTICE_RESULT_PARTICIPANTS.ID,
            ).fetch()
            .associate { row ->
                val resultId = required(row[BID_NOTICE_RESULT_PARTICIPANTS.BID_RESULT_ID], "개찰 1위 result ID가 없습니다.")
                val businessNo = row[BID_NOTICE_RESULT_PARTICIPANTS.PARTICIPANT_BUSINESS_NO]
                val winners = winnersById.getValue(resultId)
                val participant =
                    BidNoticeResultSectionReadModel.Participant(
                        rank = row[BID_NOTICE_RESULT_PARTICIPANTS.OPENING_RANK],
                        companyName = row[BID_NOTICE_RESULT_PARTICIPANTS.PARTICIPANT_NAME],
                        ceoName = row[BID_NOTICE_RESULT_PARTICIPANTS.PARTICIPANT_CEO_NAME],
                        bidAt = row[BID_NOTICE_RESULT_PARTICIPANTS.BID_AT],
                        bidRate = row[BID_NOTICE_RESULT_PARTICIPANTS.BID_RATE],
                        bidAmount = row[BID_NOTICE_RESULT_PARTICIPANTS.BID_AMOUNT],
                        resultRemark = row[BID_NOTICE_RESULT_PARTICIPANTS.RESULT_REMARK],
                        isWinner = matchesAnyWinner(businessNo, winners),
                    )
                // 화면이 1순위와 winner를 함께 보여 주므로, 1순위가 낙찰자 중 하나면 그 업체를 맨 앞에 둔다.
                resultId to
                    OpeningFirstPlace(participant, winners.sortedByDescending { matchesWinner(businessNo, it.businessNo) == true })
            }

    /** 낙찰자 중 한 곳과 같으면 true다. 비교할 수 없는 낙찰자가 섞여 있으면 아니라고 단정하지 않는다. */
    private fun matchesAnyWinner(
        participantNo: String?,
        winners: List<BidNoticeResultSectionReadModel.Winner>,
    ): Boolean? {
        val matches = winners.map { matchesWinner(participantNo, it.businessNo) }
        return if (true in matches) {
            true
        } else if (matches.isEmpty() || null in matches) {
            null
        } else {
            false
        }
    }

    /** 낙찰 전이거나 어느 한쪽 번호라도 열 자리 숫자 또는 3-2-5 형식이 아니면 일치 여부를 판단하지 않는다. */
    private fun matchesWinner(
        participantNo: String?,
        winnerNo: String?,
    ): Boolean? {
        if (participantNo == null || winnerNo == null) return null
        if (!businessNumberFormat.matches(participantNo) || !businessNumberFormat.matches(winnerNo)) return null
        return participantNo.replace("-", "") == winnerNo.replace("-", "")
    }

    /** 각 응답 결과와 같은 공고·분류의 가장 가까운 이전 재입찰 회차를 연결하고 결과별 중복을 차단한다. */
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
            }.let { uniqueResultRelationMap(it, "previous rebid") }
    }

    private fun ResultRow.toReadModel(
        firstPlace: BidNoticeResultSectionReadModel.Participant?,
        recheck: BidNoticeResultSectionReadModel.Recheck?,
        previousRebid: BidNoticeResultSectionReadModel.Rebid?,
    ): BidNoticeResultSectionReadModel.ResultSummary {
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
            winner = winner(),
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

    private fun Record.toRecheck(): BidNoticeResultSectionReadModel.Recheck {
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

    private data class OpeningFirstPlace(
        val participant: BidNoticeResultSectionReadModel.Participant,
        val winners: List<BidNoticeResultSectionReadModel.Winner>,
    )

    private data class NoticeRow(
        val id: Long,
        val businessType: BidType,
        val plannedOpenAt: OffsetDateTime?,
    )

    /** participant count/page가 사용할 정확한 active 공고·결과·분류·회차 소유권이다. */
    private data class ParticipantResultOwnerRow(
        val id: Long,
        val bidNoticeId: Long,
        val bidClassificationNo: String,
        val rebidNo: String,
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

/** result relation의 동일 key가 조용히 덮어써지지 않도록 map 변환 전에 중복을 C006으로 차단한다. */
internal fun <K, V> uniqueResultRelationMap(
    entries: List<Pair<K, V>>,
    label: String,
): Map<K, V> {
    if (entries.groupingBy { it.first }.eachCount().any { it.value != 1 }) {
        throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "$label 관계 key가 중복되었습니다.")
    }
    return entries.toMap()
}
