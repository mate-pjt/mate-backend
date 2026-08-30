package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileProposalFieldType
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileProposalItemStatus
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileProposalPolicy
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileProposalStatus
import kr.co.mate.mate_api.domain.companyprofile.proposal.CompanyProfileBasicInformationCertificate
import kr.co.mate.mate_api.domain.companyprofile.proposal.CompanyProfileBasicInformationCurrent
import kr.co.mate.mate_api.domain.companyprofile.proposal.CompanyProfileBasicInformationProposalChange
import kr.co.mate.mate_api.domain.companyprofile.proposal.CompanyProfileBasicInformationProposalPolicy
import kr.co.mate.mate_api.domain.companyprofile.proposal.CompanyProfileBasicInformationValuePolicy
import kr.co.mate.mate_api.generated.jooq.tables.references.BUSINESS_REGISTRATION_OCR_RESULTS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_DOCUMENTS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_DOCUMENT_VERSIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PROFILE_CHANGE_PROPOSALS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.impl.DSL
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.util.UUID

/** 검증된 교체 증명서로 이전 기본정보 제안을 종료하고 새 typed proposal을 같은 transaction에 저장한다. */
internal class CompanyProfileBasicInformationProposalWriter {
    /** 문서·회사 lock이 확보된 공식 검증 성공 흐름에서 supersession과 새 제안 생성을 원자 적용한다. */
    fun replaceForVerifiedCertificate(
        tx: DSLContext,
        source: CompanyProfileBasicInformationProposalSource,
        now: OffsetDateTime,
    ) {
        // 같은 version의 terminal replay가 새 proposal과 기존 미결 상태를 다시 쓰지 않게 한다.
        if (findExistingForUpdate(tx, source) != null) return

        val values = lockVerifiedValues(tx, source)
        val pending = findPendingForUpdate(tx, source.companyId)

        // 새 증명서에 차이가 없어도 더 오래된 미결 항목과 그 aggregate는 반드시 종료한다.
        supersedePending(tx, pending, source.documentVersionId, now)
        recomputeAggregates(tx, pending.map(PendingBasicInformationItem::proposalId).toSet(), now)

        val changes = CompanyProfileBasicInformationProposalPolicy.plan(values.current, values.certificate)
        if (changes.isEmpty()) return
        insertProposal(tx, source, changes, now)
    }

    private fun findExistingForUpdate(
        tx: DSLContext,
        source: CompanyProfileBasicInformationProposalSource,
    ): UUID? =
        tx
            .select(COMPANY_PROFILE_CHANGE_PROPOSALS.ID)
            .from(COMPANY_PROFILE_CHANGE_PROPOSALS)
            .where(COMPANY_PROFILE_CHANGE_PROPOSALS.COMPANY_ID.eq(source.companyId))
            .and(COMPANY_PROFILE_CHANGE_PROPOSALS.SOURCE_TYPE.eq(CERTIFICATE_SOURCE))
            .and(COMPANY_PROFILE_CHANGE_PROPOSALS.SOURCE_DOCUMENT_VERSION_ID.eq(source.documentVersionId))
            .forUpdate()
            .fetchOne(COMPANY_PROFILE_CHANGE_PROPOSALS.ID)

    /** normalized OCR revision과 현재 회사값이 같은 회사·문서에 속하는지 다시 묶어 읽는다. */
    private fun lockVerifiedValues(
        tx: DSLContext,
        source: CompanyProfileBasicInformationProposalSource,
    ): VerifiedBasicInformationValues {
        val record =
            tx
                .select(
                    COMPANIES.COMPANY_NAME,
                    COMPANIES.REPRESENTATIVE_NAME,
                    COMPANIES.OPENING_DATE,
                    COMPANIES.BASE_ADDRESS,
                    COMPANIES.DETAIL_ADDRESS,
                    BUSINESS_REGISTRATION_OCR_RESULTS.COMPANY_NAME_NORMALIZED,
                    BUSINESS_REGISTRATION_OCR_RESULTS.REPRESENTATIVE_NAME_NORMALIZED,
                    BUSINESS_REGISTRATION_OCR_RESULTS.OPENING_DATE_NORMALIZED,
                    BUSINESS_REGISTRATION_OCR_RESULTS.BUSINESS_ADDRESS_NORMALIZED,
                ).from(COMPANIES)
                .join(COMPANY_DOCUMENTS)
                .on(COMPANY_DOCUMENTS.COMPANY_ID.eq(COMPANIES.ID))
                .join(COMPANY_DOCUMENT_VERSIONS)
                .on(COMPANY_DOCUMENT_VERSIONS.DOCUMENT_ID.eq(COMPANY_DOCUMENTS.ID))
                .join(BUSINESS_REGISTRATION_OCR_RESULTS)
                .on(BUSINESS_REGISTRATION_OCR_RESULTS.VERSION_ID.eq(COMPANY_DOCUMENT_VERSIONS.ID))
                .where(COMPANIES.ID.eq(source.companyId))
                .and(COMPANIES.DELETED_AT.isNull)
                .and(COMPANY_DOCUMENTS.ID.eq(source.documentId))
                .and(COMPANY_DOCUMENT_VERSIONS.ID.eq(source.documentVersionId))
                .and(BUSINESS_REGISTRATION_OCR_RESULTS.ID.eq(source.ocrResultId))
                .forUpdate()
                .fetchOne()
                ?: persistenceError("검증된 증명서와 회사 기본정보 provenance가 일치하지 않습니다.")
        return VerifiedBasicInformationValues(
            current =
                CompanyProfileBasicInformationCurrent(
                    companyName = record[COMPANIES.COMPANY_NAME],
                    representativeName = record[COMPANIES.REPRESENTATIVE_NAME],
                    openingDate = record[COMPANIES.OPENING_DATE],
                    fullAddress =
                        CompanyProfileBasicInformationValuePolicy.fullAddress(
                            record[COMPANIES.BASE_ADDRESS],
                            record[COMPANIES.DETAIL_ADDRESS],
                        ),
                ),
            certificate =
                CompanyProfileBasicInformationCertificate(
                    companyName = requiredText(record[BUSINESS_REGISTRATION_OCR_RESULTS.COMPANY_NAME_NORMALIZED], "회사명"),
                    representativeName =
                        requiredText(record[BUSINESS_REGISTRATION_OCR_RESULTS.REPRESENTATIVE_NAME_NORMALIZED], "대표자명"),
                    openingDate = parseOpeningDate(record[BUSINESS_REGISTRATION_OCR_RESULTS.OPENING_DATE_NORMALIZED]),
                    fullAddress =
                        requiredText(record[BUSINESS_REGISTRATION_OCR_RESULTS.BUSINESS_ADDRESS_NORMALIZED], "사업장 주소"),
                ),
        )
    }

    private fun findPendingForUpdate(
        tx: DSLContext,
        companyId: Long,
    ): List<PendingBasicInformationItem> {
        val rows =
            tx
                .select(
                    COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.ID,
                    COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.PROPOSAL_ID,
                ).from(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS)
                .where(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.COMPANY_ID.eq(companyId))
                .and(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.FIELD_TYPE.eq(CompanyProfileProposalFieldType.BASIC_INFORMATION.name))
                .and(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.STATUS.eq(CompanyProfileProposalItemStatus.PENDING.name))
                .orderBy(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.ID)
                .limit(BASIC_FIELD_COUNT + 1)
                .forUpdate()
                .fetch { record ->
                    PendingBasicInformationItem(
                        id = required(record[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.ID], "미결 기본정보 item ID가 없습니다."),
                        proposalId =
                            required(record[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.PROPOSAL_ID], "미결 기본정보 proposal ID가 없습니다."),
                    )
                }
        if (rows.size > BASIC_FIELD_COUNT) persistenceError("회사 기본정보 미결 proposal 항목 수가 올바르지 않습니다.")
        return rows
    }

    private fun supersedePending(
        tx: DSLContext,
        pending: List<PendingBasicInformationItem>,
        supersedingVersionId: UUID,
        now: OffsetDateTime,
    ) {
        if (pending.isEmpty()) return
        val updated =
            tx
                .update(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS)
                .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.STATUS, CompanyProfileProposalItemStatus.SUPERSEDED.name)
                .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.SUPERSEDED_BY_DOCUMENT_VERSION_ID, supersedingVersionId)
                .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.VERSION, COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.VERSION.plus(1L))
                .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.UPDATED_AT, now)
                .where(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.ID.`in`(pending.map(PendingBasicInformationItem::id)))
                .and(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.FIELD_TYPE.eq(CompanyProfileProposalFieldType.BASIC_INFORMATION.name))
                .and(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.STATUS.eq(CompanyProfileProposalItemStatus.PENDING.name))
                .execute()
        if (updated != pending.size) persistenceError("회사 기본정보 미결 proposal supersession 결과가 올바르지 않습니다.")
    }

    /** 일부 결정된 header도 남은 item 전체 상태로 다시 집계해 PENDING 계열 상태를 남기지 않는다. */
    private fun recomputeAggregates(
        tx: DSLContext,
        proposalIds: Set<UUID>,
        now: OffsetDateTime,
    ) {
        if (proposalIds.isEmpty()) return
        val itemCount = DSL.count()
        val statusCounts =
            tx
                .select(
                    COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.PROPOSAL_ID,
                    COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.STATUS,
                    itemCount,
                ).from(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS)
                .where(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.PROPOSAL_ID.`in`(proposalIds))
                .groupBy(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.PROPOSAL_ID, COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.STATUS)
                .fetch()
                .groupBy { record -> required(record[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.PROPOSAL_ID], "proposal ID가 없습니다.") }
                .mapValues { (_, records) ->
                    records.associate { record ->
                        enumValue<CompanyProfileProposalItemStatus>(
                            required(record[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.STATUS], "proposal item 상태가 없습니다."),
                        ) to required(record[itemCount], "proposal item 상태 개수가 없습니다.")
                    }
                }
        proposalIds.sortedBy(UUID::toString).forEach { proposalId ->
            val aggregateStatus =
                CompanyProfileProposalPolicy.aggregateStatus(
                    statusCounts[proposalId] ?: persistenceError("proposal aggregate item 상태가 없습니다."),
                )
            val updated =
                tx
                    .update(COMPANY_PROFILE_CHANGE_PROPOSALS)
                    .set(COMPANY_PROFILE_CHANGE_PROPOSALS.STATUS, aggregateStatus.name)
                    .set(COMPANY_PROFILE_CHANGE_PROPOSALS.VERSION, COMPANY_PROFILE_CHANGE_PROPOSALS.VERSION.plus(1L))
                    .set(COMPANY_PROFILE_CHANGE_PROPOSALS.UPDATED_AT, now)
                    .where(COMPANY_PROFILE_CHANGE_PROPOSALS.ID.eq(proposalId))
                    .execute()
            if (updated != 1) persistenceError("회사 기본정보 proposal aggregate를 갱신할 수 없습니다.")
        }
    }

    private fun insertProposal(
        tx: DSLContext,
        source: CompanyProfileBasicInformationProposalSource,
        changes: List<CompanyProfileBasicInformationProposalChange>,
        now: OffsetDateTime,
    ) {
        val proposalId = UUID.randomUUID()
        tx
            .insertInto(COMPANY_PROFILE_CHANGE_PROPOSALS)
            .set(COMPANY_PROFILE_CHANGE_PROPOSALS.ID, proposalId)
            .set(COMPANY_PROFILE_CHANGE_PROPOSALS.COMPANY_ID, source.companyId)
            .set(COMPANY_PROFILE_CHANGE_PROPOSALS.SOURCE_TYPE, CERTIFICATE_SOURCE)
            .set(COMPANY_PROFILE_CHANGE_PROPOSALS.SOURCE_DOCUMENT_ID, source.documentId)
            .set(COMPANY_PROFILE_CHANGE_PROPOSALS.SOURCE_DOCUMENT_VERSION_ID, source.documentVersionId)
            .set(COMPANY_PROFILE_CHANGE_PROPOSALS.SOURCE_OCR_RESULT_ID, source.ocrResultId)
            .set(COMPANY_PROFILE_CHANGE_PROPOSALS.STATUS, CompanyProfileProposalStatus.PENDING.name)
            .set(COMPANY_PROFILE_CHANGE_PROPOSALS.VERSION, 1L)
            .set(COMPANY_PROFILE_CHANGE_PROPOSALS.DETECTED_AT, now)
            .set(COMPANY_PROFILE_CHANGE_PROPOSALS.CREATED_AT, now)
            .set(COMPANY_PROFILE_CHANGE_PROPOSALS.UPDATED_AT, now)
            .execute()
        changes.forEach { change -> insertItem(tx, proposalId, source.companyId, change, now) }
    }

    private fun insertItem(
        tx: DSLContext,
        proposalId: UUID,
        companyId: Long,
        change: CompanyProfileBasicInformationProposalChange,
        now: OffsetDateTime,
    ) {
        tx
            .insertInto(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS)
            .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.ID, UUID.randomUUID())
            .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.PROPOSAL_ID, proposalId)
            .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.COMPANY_ID, companyId)
            .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.FIELD_TYPE, CompanyProfileProposalFieldType.BASIC_INFORMATION.name)
            .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.ACTION, change.action.name)
            .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.TARGET_KEY, CompanyProfileProposalPolicy.basicInformationTargetKey(change.field))
            .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.BASIC_FIELD, change.field.name)
            .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.BEFORE_TEXT_VALUE, change.beforeValue)
            .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.AFTER_TEXT_VALUE, change.afterValue)
            .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.EXPECTED_TARGET_VERSION, 0L)
            .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.STATUS, CompanyProfileProposalItemStatus.PENDING.name)
            .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.VERSION, 1L)
            .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.CREATED_AT, now)
            .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.UPDATED_AT, now)
            .execute()
    }

    private fun parseOpeningDate(value: String?): LocalDate =
        runCatching { LocalDate.parse(requiredText(value, "개업일"), DateTimeFormatter.BASIC_ISO_DATE) }
            .getOrElse { persistenceError("검증된 증명서 개업일 형식이 올바르지 않습니다.") }

    private fun requiredText(
        value: String?,
        fieldName: String,
    ): String = value?.takeIf(String::isNotBlank) ?: persistenceError("검증된 증명서 $fieldName 값이 없습니다.")

    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    private inline fun <reified T : Enum<T>> enumValue(value: String): T =
        runCatching { enumValueOf<T>(value) }.getOrElse { persistenceError("proposal item 상태가 올바르지 않습니다.") }

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private companion object {
        const val CERTIFICATE_SOURCE = "BUSINESS_REGISTRATION_CERTIFICATE"
        const val BASIC_FIELD_COUNT = 4
    }
}

/** 회사 귀속 replacement의 검증된 문서·OCR revision provenance다. */
internal data class CompanyProfileBasicInformationProposalSource(
    val companyId: Long,
    val documentId: UUID,
    val documentVersionId: UUID,
    val ocrResultId: UUID,
)

private data class VerifiedBasicInformationValues(
    val current: CompanyProfileBasicInformationCurrent,
    val certificate: CompanyProfileBasicInformationCertificate,
)

private data class PendingBasicInformationItem(
    val id: UUID,
    val proposalId: UUID,
)
