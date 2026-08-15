package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileCapabilityProposalItemCreateCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileCertificationProposalItemCreateCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfilePendingProposalItem
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileReportProposalPersistencePort
import kr.co.mate.mate_api.application.port.out.companyprofile.InsertCompanyProfileProposalCommand
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileCapabilityCandidate
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileCapabilityCurrent
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileCertificationCandidate
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileCertificationCurrent
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileProposalFieldType
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileProposalItemStatus
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileProposalStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PROFILE_CHANGE_PROPOSALS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.JSONB
import org.jooq.Record
import org.springframework.stereotype.Repository
import tools.jackson.databind.ObjectMapper
import java.time.OffsetDateTime
import java.util.UUID

/** G2B report proposal header·typed item 생성과 report 범위 supersession을 저장한다. */
@Repository
class CompanyProfileReportProposalPersistenceAdapter(
    private val dsl: DSLContext,
    private val objectMapper: ObjectMapper,
) : CompanyProfileReportProposalPersistencePort {
    override fun findPendingForUpdate(companyId: Long): List<CompanyProfilePendingProposalItem> {
        val rows =
            dsl
                .select(
                    COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.ID,
                    COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.PROPOSAL_ID,
                    COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.FIELD_TYPE,
                    COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.TARGET_KEY,
                ).from(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS)
                .where(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.COMPANY_ID.eq(companyId))
                .and(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.STATUS.eq(CompanyProfileProposalItemStatus.PENDING.name))
                .and(
                    COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.FIELD_TYPE.`in`(
                        CompanyProfileProposalFieldType.CAPABILITY_AMOUNT.name,
                        CompanyProfileProposalFieldType.PUBLIC_CERTIFICATION.name,
                    ),
                ).orderBy(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.ID)
                .limit(MAX_ITEMS + 1)
                .forUpdate()
                .fetch(::toPending)
        if (rows.size > MAX_ITEMS) persistenceError()
        return rows
    }

    override fun supersedeBySnapshot(
        items: List<CompanyProfilePendingProposalItem>,
        snapshotId: UUID,
        now: OffsetDateTime,
    ) {
        if (items.isEmpty()) return
        val updated =
            dsl
                .update(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS)
                .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.STATUS, CompanyProfileProposalItemStatus.SUPERSEDED.name)
                .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.SUPERSEDED_BY_SNAPSHOT_ID, snapshotId)
                .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.VERSION, COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.VERSION.plus(1L))
                .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.UPDATED_AT, now)
                .where(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.ID.`in`(items.map { it.id }))
                .and(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.STATUS.eq(CompanyProfileProposalItemStatus.PENDING.name))
                .execute()
        if (updated != items.size) persistenceError()
    }

    override fun insert(command: InsertCompanyProfileProposalCommand) {
        dsl
            .insertInto(COMPANY_PROFILE_CHANGE_PROPOSALS)
            .set(COMPANY_PROFILE_CHANGE_PROPOSALS.ID, command.id)
            .set(COMPANY_PROFILE_CHANGE_PROPOSALS.COMPANY_ID, command.companyId)
            .set(COMPANY_PROFILE_CHANGE_PROPOSALS.SOURCE_TYPE, G2B_REPORT)
            .set(COMPANY_PROFILE_CHANGE_PROPOSALS.SOURCE_SNAPSHOT_ID, command.sourceSnapshotId)
            .set(COMPANY_PROFILE_CHANGE_PROPOSALS.BASELINE_SNAPSHOT_ID, command.baselineSnapshotId)
            .set(COMPANY_PROFILE_CHANGE_PROPOSALS.STATUS, CompanyProfileProposalStatus.PENDING.name)
            .set(COMPANY_PROFILE_CHANGE_PROPOSALS.VERSION, 1L)
            .set(COMPANY_PROFILE_CHANGE_PROPOSALS.DETECTED_AT, command.now)
            .set(COMPANY_PROFILE_CHANGE_PROPOSALS.CREATED_AT, command.now)
            .set(COMPANY_PROFILE_CHANGE_PROPOSALS.UPDATED_AT, command.now)
            .execute()
        command.items.forEach { item ->
            when (item) {
                is CompanyProfileCapabilityProposalItemCreateCommand -> insertCapability(command, item)
                is CompanyProfileCertificationProposalItemCreateCommand -> insertCertification(command, item)
            }
        }
    }

    private fun insertCapability(
        command: InsertCompanyProfileProposalCommand,
        item: CompanyProfileCapabilityProposalItemCreateCommand,
    ) {
        val current = item.current
        val candidate = item.candidate
        val key = current?.key ?: required(candidate).key
        insertBase(command, item.id, CompanyProfileProposalFieldType.CAPABILITY_AMOUNT, item.action.name, item.targetKey)
            .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.DISPLAY_INDUSTRY_ID, key.displayIndustryId)
            .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.NORMALIZED_SOURCE_NAME, key.normalizedSourceName)
            .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.BEFORE_AMOUNT_KRW, current?.amountKrw?.toBigIntegerExact())
            .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.AFTER_AMOUNT_KRW, candidate?.amountKrw?.toBigIntegerExact())
            .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.BEFORE_REPRESENTATIVE_LICENSE, current?.representativeLicense)
            .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.AFTER_REPRESENTATIVE_LICENSE, candidate?.representativeLicense)
            .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.EXPECTED_TARGET_VERSION, item.expectedTargetVersion)
            .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.SOURCE_CAPABILITY_OBSERVATION_ID, candidate?.observationId)
            .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.BEFORE_VALUE, current?.let(::capabilityJson))
            .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.AFTER_VALUE, candidate?.let(::capabilityJson))
            .execute()
    }

    private fun insertCertification(
        command: InsertCompanyProfileProposalCommand,
        item: CompanyProfileCertificationProposalItemCreateCommand,
    ) {
        val current = item.current
        val candidate = item.candidate
        val type = current?.type ?: required(candidate).type
        insertBase(command, item.id, CompanyProfileProposalFieldType.PUBLIC_CERTIFICATION, item.action.name, item.targetKey)
            .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.CERTIFICATION_TYPE, type.name)
            .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.BEFORE_CERTIFICATION_STATUS, current?.status?.name)
            .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.AFTER_CERTIFICATION_STATUS, candidate?.status?.name)
            .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.EXPECTED_TARGET_VERSION, item.expectedTargetVersion)
            .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.SOURCE_CERTIFICATION_OBSERVATION_ID, candidate?.observationId)
            .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.BEFORE_VALUE, current?.let(::certificationJson))
            .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.AFTER_VALUE, candidate?.let(::certificationJson))
            .execute()
    }

    private fun insertBase(
        command: InsertCompanyProfileProposalCommand,
        itemId: UUID,
        fieldType: CompanyProfileProposalFieldType,
        action: String,
        targetKey: String,
    ) = dsl
        .insertInto(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS)
        .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.ID, itemId)
        .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.PROPOSAL_ID, command.id)
        .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.COMPANY_ID, command.companyId)
        .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.FIELD_TYPE, fieldType.name)
        .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.ACTION, action)
        .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.TARGET_KEY, targetKey)
        .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.STATUS, CompanyProfileProposalItemStatus.PENDING.name)
        .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.VERSION, 1L)
        .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.CREATED_AT, command.now)
        .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.UPDATED_AT, command.now)

    private fun capabilityJson(value: CompanyProfileCapabilityCurrent): JSONB =
        json(
            mapOf(
                "assessmentSubjectName" to value.assessmentSubjectName,
                "amountKrw" to value.amountKrw.toPlainString(),
                "representativeLicense" to value.representativeLicense,
            ),
        )

    private fun capabilityJson(value: CompanyProfileCapabilityCandidate): JSONB =
        json(
            mapOf(
                "assessmentSubjectName" to value.assessmentSubjectName,
                "amountKrw" to value.amountKrw.toPlainString(),
                "representativeLicense" to value.representativeLicense,
            ),
        )

    private fun certificationJson(value: Any): JSONB =
        when (value) {
            is CompanyProfileCertificationCurrent -> json(mapOf("certificationType" to value.type.name, "status" to value.status.name))
            is CompanyProfileCertificationCandidate -> json(mapOf("certificationType" to value.type.name, "status" to value.status.name))
            else -> persistenceError()
        }

    private fun json(value: Map<String, Any?>): JSONB = JSONB.valueOf(objectMapper.writeValueAsString(value))

    private fun toPending(record: Record) =
        CompanyProfilePendingProposalItem(
            required(record[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.ID]),
            required(record[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.PROPOSAL_ID]),
            enumValue(required(record[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.FIELD_TYPE])),
            required(record[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.TARGET_KEY]),
        )

    private fun <T : Any> required(value: T?): T = value ?: persistenceError()

    private inline fun <reified T : Enum<T>> enumValue(value: String): T =
        runCatching {
            enumValueOf<T>(value)
        }.getOrElse { persistenceError() }

    private fun persistenceError(): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "report proposal 상태가 올바르지 않습니다.")

    private companion object {
        const val G2B_REPORT = "G2B_REPORT"
        const val MAX_ITEMS = 503
    }
}
