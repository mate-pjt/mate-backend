package kr.co.mate.mate_api.adapter.out.persistence.bid.restriction

import kr.co.mate.mate_api.application.port.out.bid.licenselimit.BidNoticeLicenseLimitFinalIndustryAssemblyPort
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.result.BidNoticeLicenseLimitFinalIndustry
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeIndustryReferenceStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeIndustrySource
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_LICENSE_LIMIT_ALLOWED_INDUSTRIES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_LICENSE_LIMIT_GROUPS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS
import kr.co.mate.mate_api.generated.jooq.tables.references.INDUSTRIES
import kr.co.mate.mate_api.generated.jooq.tables.references.INDUSTRY_INCLUSION_RELATIONS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Repository

/** 선택된 정상 원문 한 벌에서 필수·허용·포함 업종을 합쳐 게시할 전체 표시 목록을 만든다. */
@Repository
class BidNoticeLicenseLimitSourceFinalIndustryReader(
    private val dsl: DSLContext,
) : BidNoticeLicenseLimitFinalIndustryAssemblyPort {
    /** 공고별 선택 원문만 읽어 코드 중복 제거, 이름 우선순위, 안정된 표시 순서를 적용한다. */
    override fun read(sourcePayloadIdByNoticeId: Map<Long, Long>): Map<Long, List<BidNoticeLicenseLimitFinalIndustry>> =
        readSources(sourcePayloadIdByNoticeId.mapValues { setOf(it.value) })

    /**
     * 선택된 페이지들의 필수·허용·포함 업종 후보를 먼저 합친 뒤 기존 이름·중복·표시 순서를 적용한다.
     *
     * @param sourcePayloadIdsByNoticeId 정상 관측 정책이 선택한 공고별 원문 집합
     * @return 공고별 전체 업종 목록. 빈 목록은 공개할 업종 후보가 없음을 뜻한다.
     * @throws IllegalArgumentException 선택 원문 집합이 비었거나 범위가 일치하지 않는 경우
     */
    override fun readSources(sourcePayloadIdsByNoticeId: Map<Long, Set<Long>>): Map<Long, List<BidNoticeLicenseLimitFinalIndustry>> {
        if (sourcePayloadIdsByNoticeId.isEmpty()) return emptyMap()
        require(sourcePayloadIdsByNoticeId.values.all { it.isNotEmpty() }) { "선택 원문 집합은 비어 있을 수 없습니다." }
        val sourcePayloadIds = sourcePayloadIdsByNoticeId.values.flatten().toSet()
        val candidates =
            (readRequirements(sourcePayloadIds) + readAllowed(sourcePayloadIds) + readSnapshots(sourcePayloadIds))
                .filter { candidate ->
                    candidate.sourcePayloadId in sourcePayloadIdsByNoticeId[candidate.bidNoticeId].orEmpty()
                }.groupBy({ it.bidNoticeId }, { it.candidate })
        require(candidates.keys.all { id -> sourcePayloadIdsByNoticeId[id] != null }) {
            "선택하지 않은 면허제한 source payload의 최종 업종이 조회되었습니다."
        }
        return sourcePayloadIdsByNoticeId.keys.associateWith { id -> merge(candidates[id].orEmpty()) }
    }

    /**
     * 게시 최신성 비교 전에 각 원문이 실제 표시 업종을 만들 수 있는지 독립 검산한다.
     *
     * @param sources 검증할 공고별 정상 원문 집합
     * @return 공고·원문 쌍별 표시 업종. 빈 목록은 요구조건 형태와 별개로 표시할 값이 없다는 뜻이다.
     */
    fun readIndividualSources(sources: Map<Long, Set<Long>>): Map<Pair<Long, Long>, List<BidNoticeLicenseLimitFinalIndustry>> {
        if (sources.isEmpty()) return emptyMap()
        val ids = sources.values.flatten().toSet()
        val candidates =
            (readRequirements(ids) + readAllowed(ids) + readSnapshots(ids))
                .filter { it.sourcePayloadId in sources[it.bidNoticeId].orEmpty() }
                .groupBy({ it.bidNoticeId to it.sourcePayloadId }, { it.candidate })
        return sources
            .flatMap { (noticeId, sourceIds) -> sourceIds.map { noticeId to it } }
            .associateWith { merge(candidates[it].orEmpty()) }
    }

    private fun readRequirements(sourcePayloadIds: Set<Long>): List<NoticeCandidate> =
        dsl
            .select(
                BID_NOTICE_LICENSE_LIMIT_GROUPS.BID_NOTICE_ID,
                BID_NOTICE_LICENSE_LIMIT_GROUPS.SOURCE_PAYLOAD_ID,
                BID_NOTICE_LICENSE_LIMIT_GROUPS.GROUP_NO,
                BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.ID,
                BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.SEQUENCE_NO,
                BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.REQUIRED_INDUSTRY_ID,
                BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.PARSED_LICENSE_CODE,
                BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.PARSED_LICENSE_NAME,
                BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.RAW_LICENSE_NAME,
                INDUSTRIES.ID,
                INDUSTRIES.CODE,
                INDUSTRIES.NAME,
            ).from(BID_NOTICE_LICENSE_LIMIT_GROUPS)
            .join(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS)
            .on(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.GROUP_ID.eq(BID_NOTICE_LICENSE_LIMIT_GROUPS.ID))
            .leftJoin(INDUSTRIES)
            .on(
                INDUSTRIES.ID
                    .eq(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.REQUIRED_INDUSTRY_ID)
                    .and(INDUSTRIES.DELETED_AT.isNull)
                    .and(INDUSTRIES.IS_ACTIVE.isTrue),
            ).where(BID_NOTICE_LICENSE_LIMIT_GROUPS.SOURCE_PAYLOAD_ID.`in`(sourcePayloadIds))
            .and(BID_NOTICE_LICENSE_LIMIT_GROUPS.DELETED_AT.isNull)
            .and(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.DELETED_AT.isNull)
            .orderBy(
                BID_NOTICE_LICENSE_LIMIT_GROUPS.BID_NOTICE_ID.asc(),
                BID_NOTICE_LICENSE_LIMIT_GROUPS.GROUP_NO.asc(),
                BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.SEQUENCE_NO.asc(),
                BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.ID.asc(),
            ).fetch { row ->
                val code = (row[INDUSTRIES.CODE] ?: row[BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.PARSED_LICENSE_CODE]).notBlankOrNull()
                val activeName = row[INDUSTRIES.NAME].notBlankOrNull()
                val name =
                    activeName
                        ?: row[BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.PARSED_LICENSE_NAME].notBlankOrNull()
                        ?: row[BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.RAW_LICENSE_NAME].notBlankOrNull()
                        ?: code
                if (code == null && name == null) {
                    null
                } else {
                    NoticeCandidate(
                        bidNoticeId = required(row[BID_NOTICE_LICENSE_LIMIT_GROUPS.BID_NOTICE_ID], "필수 업종 공고 ID가 없습니다."),
                        sourcePayloadId =
                            required(
                                row[BID_NOTICE_LICENSE_LIMIT_GROUPS.SOURCE_PAYLOAD_ID],
                                "필수 업종 source payload ID가 없습니다.",
                            ),
                        candidate =
                            Candidate(
                                code = code,
                                name = required(name, "필수 업종명이 없습니다."),
                                industryId = row[INDUSTRIES.ID],
                                referenceStatus =
                                    if (row[INDUSTRIES.ID] != null) {
                                        BidNoticeIndustryReferenceStatus.ACTIVE
                                    } else {
                                        BidNoticeIndustryReferenceStatus.UNMAPPED
                                    },
                                source = BidNoticeIndustrySource.NOTICE_API,
                                nameRank = if (activeName != null) ACTIVE_NAME_RANK else NOTICE_NAME_RANK,
                                order =
                                    order(
                                        row[BID_NOTICE_LICENSE_LIMIT_GROUPS.GROUP_NO],
                                        row[BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.SEQUENCE_NO],
                                        row[BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.ID],
                                        REQUIRED_SOURCE_RANK,
                                        0,
                                        row[BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.ID],
                                    ),
                            ),
                    )
                }
            }.filterNotNull()

    private fun readAllowed(sourcePayloadIds: Set<Long>): List<NoticeCandidate> =
        dsl
            .select(
                BID_NOTICE_LICENSE_LIMIT_GROUPS.BID_NOTICE_ID,
                BID_NOTICE_LICENSE_LIMIT_GROUPS.SOURCE_PAYLOAD_ID,
                BID_NOTICE_LICENSE_LIMIT_GROUPS.GROUP_NO,
                BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.ID,
                BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.SEQUENCE_NO,
                BID_NOTICE_LICENSE_LIMIT_ALLOWED_INDUSTRIES.ID,
                BID_NOTICE_LICENSE_LIMIT_ALLOWED_INDUSTRIES.INDUSTRY_ID,
                BID_NOTICE_LICENSE_LIMIT_ALLOWED_INDUSTRIES.PARSED_INDUSTRY_CODE,
                BID_NOTICE_LICENSE_LIMIT_ALLOWED_INDUSTRIES.PARSED_INDUSTRY_NAME,
                BID_NOTICE_LICENSE_LIMIT_ALLOWED_INDUSTRIES.RAW_INDUSTRY_NAME,
                INDUSTRIES.ID,
                INDUSTRIES.CODE,
                INDUSTRIES.NAME,
            ).from(BID_NOTICE_LICENSE_LIMIT_GROUPS)
            .join(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS)
            .on(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.GROUP_ID.eq(BID_NOTICE_LICENSE_LIMIT_GROUPS.ID))
            .join(BID_NOTICE_LICENSE_LIMIT_ALLOWED_INDUSTRIES)
            .on(BID_NOTICE_LICENSE_LIMIT_ALLOWED_INDUSTRIES.REQUIREMENT_ID.eq(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.ID))
            .leftJoin(INDUSTRIES)
            .on(
                INDUSTRIES.ID
                    .eq(BID_NOTICE_LICENSE_LIMIT_ALLOWED_INDUSTRIES.INDUSTRY_ID)
                    .and(INDUSTRIES.DELETED_AT.isNull)
                    .and(INDUSTRIES.IS_ACTIVE.isTrue),
            ).where(BID_NOTICE_LICENSE_LIMIT_GROUPS.SOURCE_PAYLOAD_ID.`in`(sourcePayloadIds))
            .and(BID_NOTICE_LICENSE_LIMIT_GROUPS.DELETED_AT.isNull)
            .and(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.DELETED_AT.isNull)
            .and(BID_NOTICE_LICENSE_LIMIT_ALLOWED_INDUSTRIES.DELETED_AT.isNull)
            .orderBy(
                BID_NOTICE_LICENSE_LIMIT_GROUPS.BID_NOTICE_ID.asc(),
                BID_NOTICE_LICENSE_LIMIT_GROUPS.GROUP_NO.asc(),
                BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.SEQUENCE_NO.asc(),
                BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.ID.asc(),
                BID_NOTICE_LICENSE_LIMIT_ALLOWED_INDUSTRIES.ID.asc(),
            ).fetch { row ->
                val code = (row[INDUSTRIES.CODE] ?: row[BID_NOTICE_LICENSE_LIMIT_ALLOWED_INDUSTRIES.PARSED_INDUSTRY_CODE]).notBlankOrNull()
                val activeName = row[INDUSTRIES.NAME].notBlankOrNull()
                val name =
                    activeName
                        ?: row[BID_NOTICE_LICENSE_LIMIT_ALLOWED_INDUSTRIES.PARSED_INDUSTRY_NAME].notBlankOrNull()
                        ?: row[BID_NOTICE_LICENSE_LIMIT_ALLOWED_INDUSTRIES.RAW_INDUSTRY_NAME].notBlankOrNull()
                        ?: code
                if (code == null && name == null) {
                    null
                } else {
                    NoticeCandidate(
                        bidNoticeId = required(row[BID_NOTICE_LICENSE_LIMIT_GROUPS.BID_NOTICE_ID], "허용 업종 공고 ID가 없습니다."),
                        sourcePayloadId =
                            required(
                                row[BID_NOTICE_LICENSE_LIMIT_GROUPS.SOURCE_PAYLOAD_ID],
                                "허용 업종 source payload ID가 없습니다.",
                            ),
                        candidate =
                            Candidate(
                                code = code,
                                name = required(name, "허용 업종명이 없습니다."),
                                industryId = row[INDUSTRIES.ID],
                                referenceStatus =
                                    if (row[INDUSTRIES.ID] != null) {
                                        BidNoticeIndustryReferenceStatus.ACTIVE
                                    } else {
                                        BidNoticeIndustryReferenceStatus.UNMAPPED
                                    },
                                source = BidNoticeIndustrySource.NOTICE_API,
                                nameRank = if (activeName != null) ACTIVE_NAME_RANK else NOTICE_NAME_RANK,
                                order =
                                    order(
                                        row[BID_NOTICE_LICENSE_LIMIT_GROUPS.GROUP_NO],
                                        row[BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.SEQUENCE_NO],
                                        row[BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.ID],
                                        ALLOWED_SOURCE_RANK,
                                        0,
                                        row[BID_NOTICE_LICENSE_LIMIT_ALLOWED_INDUSTRIES.ID],
                                    ),
                            ),
                    )
                }
            }.filterNotNull()

    private fun readSnapshots(sourcePayloadIds: Set<Long>): List<NoticeCandidate> =
        dsl
            .select(
                BID_NOTICE_LICENSE_LIMIT_GROUPS.BID_NOTICE_ID,
                BID_NOTICE_LICENSE_LIMIT_GROUPS.SOURCE_PAYLOAD_ID,
                BID_NOTICE_LICENSE_LIMIT_GROUPS.GROUP_NO,
                BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.ID,
                BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.SEQUENCE_NO,
                BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS.INDUSTRY_ID,
                BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS.INDUSTRY_CODE,
                BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS.INDUSTRY_NAME,
                BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS.REFERENCE_STATUS,
                INDUSTRY_INCLUSION_RELATIONS.ID,
                INDUSTRY_INCLUSION_RELATIONS.SEQUENCE_NO,
                INDUSTRIES.NAME,
            ).from(BID_NOTICE_LICENSE_LIMIT_GROUPS)
            .join(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS)
            .on(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.GROUP_ID.eq(BID_NOTICE_LICENSE_LIMIT_GROUPS.ID))
            .join(BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS)
            .on(BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS.REQUIREMENT_ID.eq(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.ID))
            .join(INDUSTRY_INCLUSION_RELATIONS)
            .on(INDUSTRY_INCLUSION_RELATIONS.ID.eq(BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS.INDUSTRY_INCLUSION_RELATION_ID))
            .leftJoin(INDUSTRIES)
            .on(
                INDUSTRIES.ID
                    .eq(BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS.INDUSTRY_ID)
                    .and(INDUSTRIES.DELETED_AT.isNull)
                    .and(INDUSTRIES.IS_ACTIVE.isTrue),
            ).where(BID_NOTICE_LICENSE_LIMIT_GROUPS.SOURCE_PAYLOAD_ID.`in`(sourcePayloadIds))
            .and(BID_NOTICE_LICENSE_LIMIT_GROUPS.DELETED_AT.isNull)
            .and(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.DELETED_AT.isNull)
            .and(BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS.DELETED_AT.isNull)
            .orderBy(
                BID_NOTICE_LICENSE_LIMIT_GROUPS.BID_NOTICE_ID.asc(),
                BID_NOTICE_LICENSE_LIMIT_GROUPS.GROUP_NO.asc(),
                BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.SEQUENCE_NO.asc(),
                BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.ID.asc(),
                INDUSTRY_INCLUSION_RELATIONS.SEQUENCE_NO.asc(),
                INDUSTRY_INCLUSION_RELATIONS.ID.asc(),
            ).fetch { row ->
                val status =
                    parseReferenceStatus(
                        required(row[BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS.REFERENCE_STATUS], "snapshot 참조 상태가 없습니다."),
                    )
                NoticeCandidate(
                    bidNoticeId = required(row[BID_NOTICE_LICENSE_LIMIT_GROUPS.BID_NOTICE_ID], "snapshot 공고 ID가 없습니다."),
                    sourcePayloadId = required(row[BID_NOTICE_LICENSE_LIMIT_GROUPS.SOURCE_PAYLOAD_ID], "snapshot source payload ID가 없습니다."),
                    candidate =
                        Candidate(
                            code = required(row[BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS.INDUSTRY_CODE], "snapshot 업종 코드가 없습니다."),
                            name =
                                row[INDUSTRIES.NAME]
                                    ?: required(row[BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS.INDUSTRY_NAME], "snapshot 업종명이 없습니다."),
                            industryId = row[BID_NOTICE_LICENSE_LIMIT_INCLUSION_SNAPSHOTS.INDUSTRY_ID],
                            referenceStatus = status,
                            source = BidNoticeIndustrySource.INDUSTRY_MASTER,
                            nameRank = if (row[INDUSTRIES.NAME] != null) ACTIVE_NAME_RANK else SNAPSHOT_NAME_RANK,
                            order =
                                order(
                                    row[BID_NOTICE_LICENSE_LIMIT_GROUPS.GROUP_NO],
                                    row[BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.SEQUENCE_NO],
                                    row[BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.ID],
                                    SNAPSHOT_SOURCE_RANK,
                                    row[INDUSTRY_INCLUSION_RELATIONS.SEQUENCE_NO],
                                    row[INDUSTRY_INCLUSION_RELATIONS.ID],
                                ),
                        ),
                )
            }

    /** 같은 업종 코드는 하나로 합치고 활성 마스터 이름과 참조 상태를 우선해 표시 순서를 다시 매긴다. */
    private fun merge(candidates: List<Candidate>): List<BidNoticeLicenseLimitFinalIndustry> =
        candidates
            .groupBy(Candidate::industryKey)
            .map { (key, group) ->
                val ordered = group.sortedBy(Candidate::order)
                val preferred = ordered.minWith(compareBy<Candidate>(Candidate::nameRank, Candidate::order))
                val reference = ordered.minBy { it.referenceStatus.priority }
                Merged(
                    order = ordered.first().order,
                    industry =
                        BidNoticeLicenseLimitFinalIndustry(
                            industryKey = key,
                            industryId = reference.industryId,
                            industryCode = preferred.code,
                            industryName = preferred.name,
                            mappedToMaster = ordered.any { it.industryId != null },
                            referenceStatus = reference.referenceStatus,
                            sources = ordered.map(Candidate::source).toSet(),
                            displayOrder = 0,
                        ),
                )
            }.sortedBy(Merged::order)
            .mapIndexed { index, merged -> merged.industry.copy(displayOrder = index + 1) }

    private fun order(
        groupNo: Int?,
        requirementSequenceNo: Int?,
        requirementId: Long?,
        sourceRank: Int,
        sourceSequenceNo: Int?,
        sourceId: Long?,
    ): CandidateOrder =
        CandidateOrder(
            required(groupNo, "면허제한 그룹 번호가 없습니다."),
            required(requirementSequenceNo, "면허제한 요구조건 순번이 없습니다."),
            required(requirementId, "면허제한 요구조건 ID가 없습니다."),
            sourceRank,
            required(sourceSequenceNo, "면허제한 원천 순번이 없습니다."),
            required(sourceId, "면허제한 원천 ID가 없습니다."),
        )

    private fun parseReferenceStatus(value: String): BidNoticeIndustryReferenceStatus =
        runCatching { BidNoticeIndustryReferenceStatus.valueOf(value) }
            .getOrElse { persistenceError("지원하지 않는 면허제한 참조 상태입니다. status=$value") }

    private fun String?.notBlankOrNull(): String? = this?.takeIf(String::isNotBlank)

    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private data class NoticeCandidate(
        val bidNoticeId: Long,
        val sourcePayloadId: Long,
        val candidate: Candidate,
    )

    private data class Candidate(
        val code: String?,
        val name: String,
        val industryId: Long?,
        val referenceStatus: BidNoticeIndustryReferenceStatus,
        val source: BidNoticeIndustrySource,
        val nameRank: Int,
        val order: CandidateOrder,
    ) {
        val industryKey: String = code?.let { "code:$it" } ?: "name:${name.trim()}"
    }

    private data class Merged(
        val order: CandidateOrder,
        val industry: BidNoticeLicenseLimitFinalIndustry,
    )

    private data class CandidateOrder(
        val groupNo: Int,
        val requirementSequenceNo: Int,
        val requirementId: Long,
        val sourceRank: Int,
        val sourceSequenceNo: Int,
        val sourceId: Long,
    ) : Comparable<CandidateOrder> {
        override fun compareTo(other: CandidateOrder): Int =
            compareValuesBy(
                this,
                other,
                CandidateOrder::groupNo,
                CandidateOrder::requirementSequenceNo,
                CandidateOrder::requirementId,
                CandidateOrder::sourceRank,
                CandidateOrder::sourceSequenceNo,
                CandidateOrder::sourceId,
            )
    }

    private val BidNoticeIndustryReferenceStatus.priority: Int
        get() =
            when (this) {
                BidNoticeIndustryReferenceStatus.ACTIVE -> 0
                BidNoticeIndustryReferenceStatus.LEGACY_COMPATIBLE -> 1
                BidNoticeIndustryReferenceStatus.UNMAPPED -> 2
            }

    private companion object {
        const val ACTIVE_NAME_RANK = 0
        const val SNAPSHOT_NAME_RANK = 1
        const val NOTICE_NAME_RANK = 2
        const val REQUIRED_SOURCE_RANK = 0
        const val ALLOWED_SOURCE_RANK = 1
        const val SNAPSHOT_SOURCE_RANK = 2
    }
}
