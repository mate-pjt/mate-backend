package kr.co.mate.mate_api.adapter.out.persistence.companymembership.membershiprequest

import kr.co.mate.mate_api.adapter.out.persistence.companysearch.membershipPrimaryIndustryName
import kr.co.mate.mate_api.application.port.out.companymembership.membershiprequest.CompanyMembershipRequestApproveCommand
import kr.co.mate.mate_api.application.port.out.companymembership.membershiprequest.CompanyMembershipRequestCancelCommand
import kr.co.mate.mate_api.application.port.out.companymembership.membershiprequest.CompanyMembershipRequestInsertCommand
import kr.co.mate.mate_api.application.port.out.companymembership.membershiprequest.CompanyMembershipRequestPort
import kr.co.mate.mate_api.application.port.out.companymembership.membershiprequest.CompanyMembershipRequestRecord
import kr.co.mate.mate_api.application.port.out.companymembership.membershiprequest.CompanyMembershipRequestRejectCommand
import kr.co.mate.mate_api.application.port.out.companymembership.membershiprequest.PendingCompanyMembershipRequestConflictException
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipRequestStatus
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionSet
import kr.co.mate.mate_api.domain.companyprofile.maskCompanyRepresentativeName
import kr.co.mate.mate_api.domain.companyregistration.CompanyVerificationStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIP_REQUESTS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIP_REQUEST_APPLIED_PERMISSIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_POSITIONS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.Record
import org.jooq.impl.DSL
import org.postgresql.util.PSQLException
import org.springframework.dao.DataAccessException
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime

/** 소속 신청을 조회·잠근 뒤 버전이 맞을 때만 상태와 최종 적용 권한을 저장한다. */
@Repository
class CompanyMembershipRequestPersistenceAdapter(
    private val dsl: DSLContext,
) : CompanyMembershipRequestPort {
    private val requestedPosition = COMPANY_POSITIONS.`as`("requested_position")
    private val appliedPosition = COMPANY_POSITIONS.`as`("applied_position")
    private val appliedPermissionCodes =
        DSL
            .multiset(
                DSL
                    .select(COMPANY_MEMBERSHIP_REQUEST_APPLIED_PERMISSIONS.PERMISSION_CODE)
                    .from(COMPANY_MEMBERSHIP_REQUEST_APPLIED_PERMISSIONS)
                    .where(
                        COMPANY_MEMBERSHIP_REQUEST_APPLIED_PERMISSIONS.REQUEST_ID
                            .eq(COMPANY_MEMBERSHIP_REQUESTS.ID),
                    ).orderBy(COMPANY_MEMBERSHIP_REQUEST_APPLIED_PERMISSIONS.PERMISSION_CODE),
            ).convertFrom { rows -> rows.mapNotNull { it.value1() } }

    override fun findPendingByAccountId(accountId: Long): CompanyMembershipRequestRecord? =
        findOne(
            COMPANY_MEMBERSHIP_REQUESTS.ACCOUNT_ID
                .eq(accountId)
                .and(COMPANY_MEMBERSHIP_REQUESTS.STATUS.eq(CompanyMembershipRequestStatus.PENDING.name)),
        )

    override fun findLatestByAccountId(accountId: Long): CompanyMembershipRequestRecord? =
        selectBase()
            .where(COMPANY_MEMBERSHIP_REQUESTS.ACCOUNT_ID.eq(accountId))
            .orderBy(COMPANY_MEMBERSHIP_REQUESTS.CREATED_AT.desc(), COMPANY_MEMBERSHIP_REQUESTS.ID.desc())
            .limit(1)
            .fetchOne(::toRecord)

    override fun findById(requestId: Long): CompanyMembershipRequestRecord? = findOne(COMPANY_MEMBERSHIP_REQUESTS.ID.eq(requestId))

    override fun findByIdForUpdate(requestId: Long): CompanyMembershipRequestRecord? {
        val locked =
            dsl
                .select(COMPANY_MEMBERSHIP_REQUESTS.ID)
                .from(COMPANY_MEMBERSHIP_REQUESTS)
                .where(COMPANY_MEMBERSHIP_REQUESTS.ID.eq(requestId))
                .forUpdate()
                .fetchOne() ?: return null
        return findById(requireNotNull(locked[COMPANY_MEMBERSHIP_REQUESTS.ID]))
    }

    override fun insert(command: CompanyMembershipRequestInsertCommand): CompanyMembershipRequestRecord =
        try {
            val id =
                dsl
                    .insertInto(COMPANY_MEMBERSHIP_REQUESTS)
                    .set(COMPANY_MEMBERSHIP_REQUESTS.ACCOUNT_ID, command.accountId)
                    .set(COMPANY_MEMBERSHIP_REQUESTS.COMPANY_ID, command.companyId)
                    .set(COMPANY_MEMBERSHIP_REQUESTS.REQUESTED_REPRESENTATIVE, command.requestedRepresentative)
                    .set(COMPANY_MEMBERSHIP_REQUESTS.REQUESTED_POSITION_ID, command.requestedPositionId)
                    .set(COMPANY_MEMBERSHIP_REQUESTS.PROPOSED_POSITION_NAME, command.proposedPositionName)
                    .set(COMPANY_MEMBERSHIP_REQUESTS.MESSAGE, command.message)
                    .set(COMPANY_MEMBERSHIP_REQUESTS.STATUS, CompanyMembershipRequestStatus.PENDING.name)
                    .set(COMPANY_MEMBERSHIP_REQUESTS.VERSION, 1L)
                    .set(COMPANY_MEMBERSHIP_REQUESTS.CREATED_AT, command.createdAt)
                    .set(COMPANY_MEMBERSHIP_REQUESTS.UPDATED_AT, command.createdAt)
                    .returning(COMPANY_MEMBERSHIP_REQUESTS.ID)
                    .fetchOne(COMPANY_MEMBERSHIP_REQUESTS.ID)
                    ?: persistenceError("회사 소속 신청 저장 결과를 반환받지 못했습니다.")
            findById(id) ?: persistenceError("저장한 회사 소속 신청을 다시 읽을 수 없습니다. requestId=$id")
        } catch (exception: DataIntegrityViolationException) {
            if (exception.postgresConstraintName() == PENDING_ACCOUNT_UNIQUE_CONSTRAINT) {
                throw PendingCompanyMembershipRequestConflictException(exception)
            }
            throw safeWriteError("회사 소속 신청 저장에 실패했습니다. companyId=${command.companyId}")
        } catch (_: DataAccessException) {
            throw safeWriteError("회사 소속 신청 저장에 실패했습니다. companyId=${command.companyId}")
        }

    override fun cancel(command: CompanyMembershipRequestCancelCommand): Boolean =
        dsl
            .update(COMPANY_MEMBERSHIP_REQUESTS)
            .set(COMPANY_MEMBERSHIP_REQUESTS.STATUS, CompanyMembershipRequestStatus.CANCELED.name)
            .set(COMPANY_MEMBERSHIP_REQUESTS.VERSION, COMPANY_MEMBERSHIP_REQUESTS.VERSION.plus(1L))
            .set(COMPANY_MEMBERSHIP_REQUESTS.UPDATED_AT, command.canceledAt)
            .set(COMPANY_MEMBERSHIP_REQUESTS.COMPLETED_AT, command.canceledAt)
            .where(COMPANY_MEMBERSHIP_REQUESTS.ID.eq(command.requestId))
            .and(COMPANY_MEMBERSHIP_REQUESTS.VERSION.eq(command.expectedVersion))
            .and(COMPANY_MEMBERSHIP_REQUESTS.STATUS.eq(CompanyMembershipRequestStatus.PENDING.name))
            .execute() == 1

    @Transactional
    override fun approve(command: CompanyMembershipRequestApproveCommand): Boolean {
        val updated =
            dsl
                .update(COMPANY_MEMBERSHIP_REQUESTS)
                .set(COMPANY_MEMBERSHIP_REQUESTS.STATUS, CompanyMembershipRequestStatus.APPROVED.name)
                .set(COMPANY_MEMBERSHIP_REQUESTS.DECIDED_BY_ACCOUNT_ID, command.decidedByAccountId)
                .set(COMPANY_MEMBERSHIP_REQUESTS.DECISION_AT, command.decidedAt)
                .set(COMPANY_MEMBERSHIP_REQUESTS.APPLIED_REPRESENTATIVE, command.appliedRepresentative)
                .set(COMPANY_MEMBERSHIP_REQUESTS.APPLIED_POSITION_ID, command.appliedPositionId)
                .set(COMPANY_MEMBERSHIP_REQUESTS.APPLIED_MEMBERSHIP_ID, command.appliedMembershipId)
                .set(COMPANY_MEMBERSHIP_REQUESTS.VERSION, COMPANY_MEMBERSHIP_REQUESTS.VERSION.plus(1L))
                .set(COMPANY_MEMBERSHIP_REQUESTS.UPDATED_AT, command.decidedAt)
                .set(COMPANY_MEMBERSHIP_REQUESTS.COMPLETED_AT, command.decidedAt)
                .where(COMPANY_MEMBERSHIP_REQUESTS.ID.eq(command.requestId))
                .and(COMPANY_MEMBERSHIP_REQUESTS.VERSION.eq(command.expectedVersion))
                .and(COMPANY_MEMBERSHIP_REQUESTS.STATUS.eq(CompanyMembershipRequestStatus.PENDING.name))
                .execute()
        if (updated == 0) return false
        if (updated != 1) persistenceError("회사 소속 신청 승인이 둘 이상의 행에 적용되었습니다.")

        val permissionRows =
            command.appliedPermissions.sortedBy { it.name }.map { permission ->
                dsl
                    .insertInto(COMPANY_MEMBERSHIP_REQUEST_APPLIED_PERMISSIONS)
                    .set(COMPANY_MEMBERSHIP_REQUEST_APPLIED_PERMISSIONS.REQUEST_ID, command.requestId)
                    .set(COMPANY_MEMBERSHIP_REQUEST_APPLIED_PERMISSIONS.PERMISSION_CODE, permission.name)
                    .set(COMPANY_MEMBERSHIP_REQUEST_APPLIED_PERMISSIONS.CREATED_AT, command.decidedAt)
            }
        if (permissionRows.isNotEmpty()) dsl.batch(permissionRows).execute()
        return true
    }

    override fun reject(command: CompanyMembershipRequestRejectCommand): Boolean =
        dsl
            .update(COMPANY_MEMBERSHIP_REQUESTS)
            .set(COMPANY_MEMBERSHIP_REQUESTS.STATUS, CompanyMembershipRequestStatus.REJECTED.name)
            .set(COMPANY_MEMBERSHIP_REQUESTS.DECIDED_BY_ACCOUNT_ID, command.decidedByAccountId)
            .set(COMPANY_MEMBERSHIP_REQUESTS.DECISION_AT, command.decidedAt)
            .set(COMPANY_MEMBERSHIP_REQUESTS.REJECTION_REASON, command.reason)
            .set(COMPANY_MEMBERSHIP_REQUESTS.VERSION, COMPANY_MEMBERSHIP_REQUESTS.VERSION.plus(1L))
            .set(COMPANY_MEMBERSHIP_REQUESTS.UPDATED_AT, command.decidedAt)
            .set(COMPANY_MEMBERSHIP_REQUESTS.COMPLETED_AT, command.decidedAt)
            .where(COMPANY_MEMBERSHIP_REQUESTS.ID.eq(command.requestId))
            .and(COMPANY_MEMBERSHIP_REQUESTS.VERSION.eq(command.expectedVersion))
            .and(COMPANY_MEMBERSHIP_REQUESTS.STATUS.eq(CompanyMembershipRequestStatus.PENDING.name))
            .execute() == 1

    override fun cancelOtherPending(
        accountId: Long,
        excludedRequestId: Long,
        canceledAt: OffsetDateTime,
    ): Int =
        dsl
            .update(COMPANY_MEMBERSHIP_REQUESTS)
            .set(COMPANY_MEMBERSHIP_REQUESTS.STATUS, CompanyMembershipRequestStatus.CANCELED.name)
            .set(COMPANY_MEMBERSHIP_REQUESTS.VERSION, COMPANY_MEMBERSHIP_REQUESTS.VERSION.plus(1L))
            .set(COMPANY_MEMBERSHIP_REQUESTS.UPDATED_AT, canceledAt)
            .set(COMPANY_MEMBERSHIP_REQUESTS.COMPLETED_AT, canceledAt)
            .where(COMPANY_MEMBERSHIP_REQUESTS.ACCOUNT_ID.eq(accountId))
            .and(COMPANY_MEMBERSHIP_REQUESTS.ID.ne(excludedRequestId))
            .and(COMPANY_MEMBERSHIP_REQUESTS.STATUS.eq(CompanyMembershipRequestStatus.PENDING.name))
            .execute()

    override fun cancelAllPending(
        accountId: Long,
        canceledAt: OffsetDateTime,
    ): Int =
        dsl
            .update(COMPANY_MEMBERSHIP_REQUESTS)
            .set(COMPANY_MEMBERSHIP_REQUESTS.STATUS, CompanyMembershipRequestStatus.CANCELED.name)
            .set(COMPANY_MEMBERSHIP_REQUESTS.VERSION, COMPANY_MEMBERSHIP_REQUESTS.VERSION.plus(1L))
            .set(COMPANY_MEMBERSHIP_REQUESTS.UPDATED_AT, canceledAt)
            .set(COMPANY_MEMBERSHIP_REQUESTS.COMPLETED_AT, canceledAt)
            .where(COMPANY_MEMBERSHIP_REQUESTS.ACCOUNT_ID.eq(accountId))
            .and(COMPANY_MEMBERSHIP_REQUESTS.STATUS.eq(CompanyMembershipRequestStatus.PENDING.name))
            .execute()

    private fun findOne(condition: Condition): CompanyMembershipRequestRecord? = selectBase().where(condition).fetchOne(::toRecord)

    private fun selectBase() =
        dsl
            .select(
                COMPANY_MEMBERSHIP_REQUESTS.asterisk(),
                COMPANIES.COMPANY_NAME,
                COMPANIES.BUSINESS_NUMBER,
                COMPANIES.BASE_ADDRESS,
                COMPANIES.VERIFICATION_STATUS,
                COMPANIES.REPRESENTATIVE_NAME,
                COMPANIES.DELETED_AT,
                membershipPrimaryIndustryName,
                requestedPosition.NAME,
                appliedPosition.NAME,
                appliedPermissionCodes,
            ).from(COMPANY_MEMBERSHIP_REQUESTS)
            .join(COMPANIES)
            .on(COMPANIES.ID.eq(COMPANY_MEMBERSHIP_REQUESTS.COMPANY_ID))
            .leftJoin(requestedPosition)
            .on(requestedPosition.ID.eq(COMPANY_MEMBERSHIP_REQUESTS.REQUESTED_POSITION_ID))
            .and(requestedPosition.COMPANY_ID.eq(COMPANY_MEMBERSHIP_REQUESTS.COMPANY_ID))
            .leftJoin(appliedPosition)
            .on(appliedPosition.ID.eq(COMPANY_MEMBERSHIP_REQUESTS.APPLIED_POSITION_ID))
            .and(appliedPosition.COMPANY_ID.eq(COMPANY_MEMBERSHIP_REQUESTS.COMPANY_ID))

    private fun toRecord(record: Record): CompanyMembershipRequestRecord =
        try {
            CompanyMembershipRequestRecord(
                id = requireNotNull(record[COMPANY_MEMBERSHIP_REQUESTS.ID]),
                accountId = requireNotNull(record[COMPANY_MEMBERSHIP_REQUESTS.ACCOUNT_ID]),
                companyId = requireNotNull(record[COMPANY_MEMBERSHIP_REQUESTS.COMPANY_ID]),
                companyName = requireNotNull(record[COMPANIES.COMPANY_NAME]),
                businessNumber = requireNotNull(record[COMPANIES.BUSINESS_NUMBER]),
                baseAddress = record[COMPANIES.BASE_ADDRESS],
                verificationStatus = CompanyVerificationStatus.valueOf(requireNotNull(record[COMPANIES.VERIFICATION_STATUS])),
                requestedRepresentative = requireNotNull(record[COMPANY_MEMBERSHIP_REQUESTS.REQUESTED_REPRESENTATIVE]),
                requestedPositionId = record[COMPANY_MEMBERSHIP_REQUESTS.REQUESTED_POSITION_ID],
                requestedPositionName = record[requestedPosition.NAME],
                proposedPositionName = record[COMPANY_MEMBERSHIP_REQUESTS.PROPOSED_POSITION_NAME],
                message = record[COMPANY_MEMBERSHIP_REQUESTS.MESSAGE],
                status = CompanyMembershipRequestStatus.valueOf(requireNotNull(record[COMPANY_MEMBERSHIP_REQUESTS.STATUS])),
                version = requireNotNull(record[COMPANY_MEMBERSHIP_REQUESTS.VERSION]),
                rejectionReason = record[COMPANY_MEMBERSHIP_REQUESTS.REJECTION_REASON],
                decidedByAccountId = record[COMPANY_MEMBERSHIP_REQUESTS.DECIDED_BY_ACCOUNT_ID],
                decisionAt = record[COMPANY_MEMBERSHIP_REQUESTS.DECISION_AT],
                appliedRepresentative = record[COMPANY_MEMBERSHIP_REQUESTS.APPLIED_REPRESENTATIVE],
                appliedPositionId = record[COMPANY_MEMBERSHIP_REQUESTS.APPLIED_POSITION_ID],
                appliedPositionName = record[appliedPosition.NAME],
                appliedMembershipId = record[COMPANY_MEMBERSHIP_REQUESTS.APPLIED_MEMBERSHIP_ID],
                appliedPermissions =
                    record[appliedPermissionCodes]
                        .takeIf { it.isNotEmpty() }
                        ?.let { CompanyPermissionSet.fromCodes(it).toSet() }
                        ?: emptySet(),
                createdAt = requireNotNull(record[COMPANY_MEMBERSHIP_REQUESTS.CREATED_AT]),
                updatedAt = requireNotNull(record[COMPANY_MEMBERSHIP_REQUESTS.UPDATED_AT]),
                completedAt = record[COMPANY_MEMBERSHIP_REQUESTS.COMPLETED_AT],
                // 닫힌 회사의 대표자명은 지웠고, 비울 수 없어 넣은 안내 문구가 이름처럼 보이지 않게 한다.
                maskedRepresentativeName =
                    maskCompanyRepresentativeName(record[COMPANIES.REPRESENTATIVE_NAME].takeIf { record[COMPANIES.DELETED_AT] == null }),
                primaryIndustryName = record[membershipPrimaryIndustryName],
            )
        } catch (exception: Exception) {
            persistenceError("저장된 회사 소속 신청이 계약과 일치하지 않습니다.", exception)
        }

    private fun DataIntegrityViolationException.postgresConstraintName(): String? {
        var current: Throwable? = this
        while (current != null) {
            if (current is PSQLException) return current.serverErrorMessage?.constraint
            current = current.cause
        }
        return null
    }

    private fun safeWriteError(message: String): MateException = MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private fun persistenceError(
        message: String,
        cause: Throwable? = null,
    ): Nothing {
        val exception = MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
        if (cause != null) exception.initCause(cause)
        throw exception
    }

    private companion object {
        const val PENDING_ACCOUNT_UNIQUE_CONSTRAINT = "uq_company_membership_requests_pending_account"
    }
}
