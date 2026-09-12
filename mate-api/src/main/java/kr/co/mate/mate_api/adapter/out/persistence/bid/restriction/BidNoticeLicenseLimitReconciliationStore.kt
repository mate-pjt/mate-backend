package kr.co.mate.mate_api.adapter.out.persistence.bid.restriction

import kr.co.mate.mate_api.application.port.out.bid.licenselimit.BidNoticeLicenseLimitReconciliationStorePort
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitReconciliationStoreCommand
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitReconciliationStoreEntry
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.result.BidNoticeLicenseLimitFinalIndustry
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeIndustryReferenceStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeIndustrySource
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime

/** 재계산 전 게시 identity와 현재 전체 행을 검증한 뒤 표시 목록과 SHA-256만 교체한다. */
@Repository
class BidNoticeLicenseLimitReconciliationStore(
    private val dsl: DSLContext,
    private val publicationSourceReader: BidNoticeLicenseLimitPublicationSourceReader,
) : BidNoticeLicenseLimitReconciliationStorePort {
    @Transactional(propagation = Propagation.MANDATORY)
    override fun store(
        command: BidNoticeLicenseLimitReconciliationStoreCommand,
        reconciledAt: OffsetDateTime,
    ) {
        validatePlan(command)
        lockAndValidatePublications(command.entries)
        val storedByNoticeId = lockCurrentIndustries(command.entries.map { it.bidNoticeId })
        val contentChanged =
            command.entries.filter { entry -> storedByNoticeId[entry.bidNoticeId].orEmpty() != entry.industries }
        val fingerprintChanged =
            command.entries.filter { entry -> entry.expectedFinalIndustryFingerprint != entry.finalIndustryFingerprint }

        replaceCurrentIndustries(contentChanged, reconciledAt)
        updateFingerprints(fingerprintChanged)
    }

    private fun validatePlan(command: BidNoticeLicenseLimitReconciliationStoreCommand) {
        val ids = command.entries.map(BidNoticeLicenseLimitReconciliationStoreEntry::bidNoticeId)
        require(ids.isNotEmpty() && ids == ids.sorted() && ids.distinct().size == ids.size) {
            "업종 관계 재계산 저장 계획은 공고 ID 오름차순의 유일한 집합이어야 합니다."
        }
        command.entries.forEach { entry ->
            require(entry.expectedSourcePayloadId > 0 && entry.expectedCollectionRunId > 0) {
                "업종 관계 재계산 expected identity는 양수여야 합니다."
            }
            require(entry.expectedFinalIndustryFingerprint == null || entry.expectedFinalIndustryFingerprint.length == 64) {
                "기존 최종 업종 fingerprint는 null 또는 SHA-256이어야 합니다."
            }
            require(entry.finalIndustryFingerprint.length == 64 && entry.industries.isNotEmpty()) {
                "업종 관계 재계산 결과에는 non-empty 전체 업종과 SHA-256이 필요합니다."
            }
            entry.industries.forEach(BidNoticeLicenseLimitFinalIndustry::validate)
        }
    }

    /** 공고 잠금 다음으로 게시를 잠근 뒤 대표뿐 아니라 전체 선택 집합까지 저장 전 기대값과 대조한다. */
    private fun lockAndValidatePublications(entries: List<BidNoticeLicenseLimitReconciliationStoreEntry>) {
        val publications =
            dsl
                .select(
                    BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.BID_NOTICE_ID,
                    BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.OUTCOME,
                    BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.COLLECTION_RUN_ID,
                    BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.SOURCE_PAYLOAD_ID,
                    BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.FINAL_INDUSTRY_FINGERPRINT,
                ).from(BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS)
                .where(BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.BID_NOTICE_ID.`in`(entries.map { it.bidNoticeId }))
                .orderBy(BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.BID_NOTICE_ID.asc())
                .forUpdate()
                .fetch()
                .associateBy { it[BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.BID_NOTICE_ID] }
        require(publications.size == entries.size) { "재계산 대상 업종 게시 결과 수가 일치하지 않습니다." }
        entries.forEach { entry ->
            val row = publications[entry.bidNoticeId] ?: stale(entry.bidNoticeId)
            if (
                row[BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.OUTCOME] != "HAS_ROWS" ||
                row[BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.COLLECTION_RUN_ID] != entry.expectedCollectionRunId ||
                row[BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.SOURCE_PAYLOAD_ID] != entry.expectedSourcePayloadId ||
                row[BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.FINAL_INDUSTRY_FINGERPRINT] != entry.expectedFinalIndustryFingerprint
            ) {
                stale(entry.bidNoticeId)
            }
        }
        // 게시 행을 잠근 뒤 같은 snapshot의 메타데이터·원문 집합을 다시 검산한다.
        val selected = publicationSourceReader.read(entries.map { it.bidNoticeId })
        entries.forEach { entry ->
            val actual = selected[entry.bidNoticeId] ?: stale(entry.bidNoticeId)
            if (actual.recordedCount != entry.expectedSelectedSourceCount ||
                actual.sourcePayloadIds != entry.expectedSelectedSourcePayloadIds
            ) {
                stale(entry.bidNoticeId)
            }
        }
    }

    private fun lockCurrentIndustries(bidNoticeIds: List<Long>): Map<Long, List<BidNoticeLicenseLimitFinalIndustry>> =
        dsl
            .selectFrom(BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES)
            .where(BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES.BID_NOTICE_ID.`in`(bidNoticeIds))
            .orderBy(
                BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES.BID_NOTICE_ID.asc(),
                BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES.DISPLAY_ORDER.asc(),
            ).forUpdate()
            .fetch { row ->
                val sources =
                    buildSet {
                        if (row.fromNoticeApi == true) add(BidNoticeIndustrySource.NOTICE_API)
                        if (row.fromIndustryMaster == true) add(BidNoticeIndustrySource.INDUSTRY_MASTER)
                    }
                required(row.bidNoticeId, "current 업종 공고 ID가 없습니다.") to
                    BidNoticeLicenseLimitFinalIndustry(
                        industryKey = required(row.industryKey, "current 업종 key가 없습니다."),
                        industryId = row.industryId,
                        industryCode = row.industryCode,
                        industryName = required(row.industryName, "current 업종명이 없습니다."),
                        mappedToMaster = required(row.mappedToMaster, "current 업종 master 매핑 상태가 없습니다."),
                        referenceStatus =
                            parseReferenceStatus(required(row.referenceStatus, "current 업종 참조 상태가 없습니다.")),
                        sources = sources,
                        displayOrder = required(row.displayOrder, "current 업종 표시 순번이 없습니다."),
                    )
            }.groupBy({ it.first }, { it.second })

    private fun replaceCurrentIndustries(
        entries: List<BidNoticeLicenseLimitReconciliationStoreEntry>,
        reconciledAt: OffsetDateTime,
    ) {
        if (entries.isEmpty()) return
        val noticeIds = entries.map { it.bidNoticeId }
        dsl
            .deleteFrom(BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES)
            .where(BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES.BID_NOTICE_ID.`in`(noticeIds))
            .execute()
        val queries =
            entries.flatMap { entry ->
                entry.industries.map { industry ->
                    dsl
                        .insertInto(BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES)
                        .set(BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES.BID_NOTICE_ID, entry.bidNoticeId)
                        .set(BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES.INDUSTRY_KEY, industry.industryKey)
                        .set(BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES.INDUSTRY_ID, industry.industryId)
                        .set(BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES.INDUSTRY_CODE, industry.industryCode)
                        .set(BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES.INDUSTRY_NAME, industry.industryName)
                        .set(BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES.MAPPED_TO_MASTER, industry.mappedToMaster)
                        .set(BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES.REFERENCE_STATUS, industry.referenceStatus.name)
                        .set(
                            BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES.FROM_NOTICE_API,
                            BidNoticeIndustrySource.NOTICE_API in industry.sources,
                        ).set(
                            BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES.FROM_INDUSTRY_MASTER,
                            BidNoticeIndustrySource.INDUSTRY_MASTER in industry.sources,
                        ).set(BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES.DISPLAY_ORDER, industry.displayOrder)
                        .set(BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES.CREATED_AT, reconciledAt)
                        .set(BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES.UPDATED_AT, reconciledAt)
                }
            }
        dsl.batch(queries).execute().firstOrNull { it != 1 }?.let {
            persistenceError("업종 관계 재계산 current 업종 저장 결과가 올바르지 않습니다. affectedRows=$it")
        }
    }

    private fun updateFingerprints(entries: List<BidNoticeLicenseLimitReconciliationStoreEntry>) {
        if (entries.isEmpty()) return
        dsl
            .batch(
                entries.map { entry ->
                    dsl
                        .update(BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS)
                        .set(BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.FINAL_INDUSTRY_FINGERPRINT, entry.finalIndustryFingerprint)
                        .where(BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.BID_NOTICE_ID.eq(entry.bidNoticeId))
                        .and(BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.OUTCOME.eq("HAS_ROWS"))
                        .and(BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.COLLECTION_RUN_ID.eq(entry.expectedCollectionRunId))
                        .and(BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.SOURCE_PAYLOAD_ID.eq(entry.expectedSourcePayloadId))
                        .and(
                            BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.FINAL_INDUSTRY_FINGERPRINT
                                .isNotDistinctFrom(entry.expectedFinalIndustryFingerprint),
                        )
                },
            ).execute()
            .firstOrNull { it != 1 }
            ?.let {
                persistenceError("업종 관계 재계산 fingerprint 저장 결과가 올바르지 않습니다. affectedRows=$it")
            }
    }

    private fun parseReferenceStatus(value: String): BidNoticeIndustryReferenceStatus =
        runCatching { BidNoticeIndustryReferenceStatus.valueOf(value) }
            .getOrElse { persistenceError("지원하지 않는 current 업종 참조 상태입니다. status=$value") }

    private fun stale(bidNoticeId: Long): Nothing = persistenceError("업종 관계 재계산 중 게시 identity가 변경됐습니다. bidNoticeId=$bidNoticeId")

    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}
