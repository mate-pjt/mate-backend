package kr.co.mate.mate_api.adapter.out.persistence.bid.personalfilter

import kr.co.mate.mate_api.application.port.out.bid.personalfilter.PersonalBidNoticeFilterPersistencePort
import kr.co.mate.mate_api.application.port.out.bid.personalfilter.PersonalBidNoticeFilterSnapshot
import kr.co.mate.mate_api.application.port.out.bid.personalfilter.command.ReplacePersonalBidNoticeFilterCommand
import kr.co.mate.mate_api.application.port.out.bid.personalfilter.result.PersonalBidNoticeFilterReplaceResult
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.ContractMethod
import kr.co.mate.mate_api.domain.bid.personalfilter.PersonalBidNoticeAmountType
import kr.co.mate.mate_api.domain.bid.personalfilter.PersonalBidNoticeDateType
import kr.co.mate.mate_api.domain.bid.personalfilter.PersonalBidNoticeFilter
import kr.co.mate.mate_api.domain.bid.personalfilter.PersonalBidNoticeJointContract
import kr.co.mate.mate_api.generated.jooq.tables.records.AccountBidNoticeFiltersRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNT_BID_NOTICE_FILTERS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.InsertSetMoreStep
import org.jooq.UpdateSetMoreStep
import org.springframework.stereotype.Repository
import java.time.LocalDate

/** 계정별 개인 공고 필터를 읽고, 버전 충돌과 같은 값 재시도를 구분해 저장한다. */
@Repository
class PersonalBidNoticeFilterPersistenceAdapter(
    private val dsl: DSLContext,
) : PersonalBidNoticeFilterPersistencePort {
    /** 계정에 명시적으로 저장된 필터와 현재 버전을 조회한다. */
    override fun find(accountId: Long): PersonalBidNoticeFilterSnapshot? =
        dsl
            .selectFrom(ACCOUNT_BID_NOTICE_FILTERS)
            .where(ACCOUNT_BID_NOTICE_FILTERS.ACCOUNT_ID.eq(accountId))
            .fetchOne()
            ?.toSnapshot()

    /**
     * 같은 값을 다시 보낸 요청은 성공으로 돌려주고, 다른 값은 기대 버전이 맞을 때만 저장한다.
     * 이로써 응답을 못 받은 재시도는 안전하게 성공하고, 다른 화면의 최신 변경은 덮어쓰지 않는다.
     */
    override fun replace(command: ReplacePersonalBidNoticeFilterCommand): PersonalBidNoticeFilterReplaceResult {
        val values = command.filter.toStoredValues()

        // 이미 저장된 값과 같은 요청은 버전이 오래됐어도 앞선 저장의 재시도로 보고 성공으로 돌려준다.
        findEqual(command.accountId, values)?.let { return PersonalBidNoticeFilterReplaceResult.Saved(it) }

        if (command.expectedVersion == null) {
            insert(command, values)?.let { return PersonalBidNoticeFilterReplaceResult.Saved(it) }
            return findEqual(command.accountId, values)
                ?.let(PersonalBidNoticeFilterReplaceResult::Saved)
                ?: PersonalBidNoticeFilterReplaceResult.Conflict
        }

        update(command, values)?.let { return PersonalBidNoticeFilterReplaceResult.Saved(it) }
        return findEqual(command.accountId, values)
            ?.let(PersonalBidNoticeFilterReplaceResult::Saved)
            ?: PersonalBidNoticeFilterReplaceResult.Conflict
    }

    /** 현재 값이 요청값과 같을 때만 행을 잠그고 그대로 반환해 재시도를 성공으로 확정한다. */
    private fun findEqual(
        accountId: Long,
        values: StoredFilterValues,
    ): PersonalBidNoticeFilterSnapshot? =
        dsl
            .update(ACCOUNT_BID_NOTICE_FILTERS)
            .set(ACCOUNT_BID_NOTICE_FILTERS.VERSION, ACCOUNT_BID_NOTICE_FILTERS.VERSION)
            .where(ACCOUNT_BID_NOTICE_FILTERS.ACCOUNT_ID.eq(accountId))
            .and(values.sameCondition())
            .returning()
            .fetchOne()
            ?.toSnapshot()

    /** 아직 필터가 없는 계정에 첫 버전을 저장하며, 동시에 생긴 행은 호출자가 다시 판정하게 한다. */
    private fun insert(
        command: ReplacePersonalBidNoticeFilterCommand,
        values: StoredFilterValues,
    ): PersonalBidNoticeFilterSnapshot? =
        dsl
            .insertInto(ACCOUNT_BID_NOTICE_FILTERS)
            .set(ACCOUNT_BID_NOTICE_FILTERS.ACCOUNT_ID, command.accountId)
            .set(ACCOUNT_BID_NOTICE_FILTERS.VERSION, 1L)
            .setValues(values)
            .set(ACCOUNT_BID_NOTICE_FILTERS.CREATED_AT, command.changedAt)
            .set(ACCOUNT_BID_NOTICE_FILTERS.UPDATED_AT, command.changedAt)
            .onConflict(ACCOUNT_BID_NOTICE_FILTERS.ACCOUNT_ID)
            .doNothing()
            .returning()
            .fetchOne()
            ?.toSnapshot()

    /** 저장된 버전이 화면이 본 버전과 같을 때만 값을 교체하고 버전을 올린다. */
    private fun update(
        command: ReplacePersonalBidNoticeFilterCommand,
        values: StoredFilterValues,
    ): PersonalBidNoticeFilterSnapshot? =
        dsl
            .update(ACCOUNT_BID_NOTICE_FILTERS)
            .set(ACCOUNT_BID_NOTICE_FILTERS.VERSION, ACCOUNT_BID_NOTICE_FILTERS.VERSION.plus(1L))
            .setValues(values)
            .set(ACCOUNT_BID_NOTICE_FILTERS.UPDATED_AT, command.changedAt)
            .where(ACCOUNT_BID_NOTICE_FILTERS.ACCOUNT_ID.eq(command.accountId))
            .and(ACCOUNT_BID_NOTICE_FILTERS.VERSION.eq(command.expectedVersion))
            .returning()
            .fetchOne()
            ?.toSnapshot()

    private fun InsertSetMoreStep<AccountBidNoticeFiltersRecord>.setValues(
        values: StoredFilterValues,
    ): InsertSetMoreStep<AccountBidNoticeFiltersRecord> =
        set(ACCOUNT_BID_NOTICE_FILTERS.BID_TYPES, values.bidTypes)
            .set(ACCOUNT_BID_NOTICE_FILTERS.REGION_CODES, values.regionCodes)
            .set(ACCOUNT_BID_NOTICE_FILTERS.INDUSTRY_CODES, values.industryCodes)
            .set(ACCOUNT_BID_NOTICE_FILTERS.CONTRACT_METHODS, values.contractMethods)
            .set(ACCOUNT_BID_NOTICE_FILTERS.DATE_TYPE, values.dateType)
            .set(ACCOUNT_BID_NOTICE_FILTERS.DATE_FROM, values.dateFrom)
            .set(ACCOUNT_BID_NOTICE_FILTERS.DATE_TO, values.dateTo)
            .set(ACCOUNT_BID_NOTICE_FILTERS.AMOUNT_TYPE, values.amountType)
            .set(ACCOUNT_BID_NOTICE_FILTERS.AMOUNT_MIN, values.amountMin)
            .set(ACCOUNT_BID_NOTICE_FILTERS.AMOUNT_MAX, values.amountMax)
            .set(ACCOUNT_BID_NOTICE_FILTERS.REGION_ONLY, values.regionOnly)
            .set(ACCOUNT_BID_NOTICE_FILTERS.JOINT_CONTRACT, values.jointContract)

    private fun UpdateSetMoreStep<AccountBidNoticeFiltersRecord>.setValues(
        values: StoredFilterValues,
    ): UpdateSetMoreStep<AccountBidNoticeFiltersRecord> =
        set(ACCOUNT_BID_NOTICE_FILTERS.BID_TYPES, values.bidTypes)
            .set(ACCOUNT_BID_NOTICE_FILTERS.REGION_CODES, values.regionCodes)
            .set(ACCOUNT_BID_NOTICE_FILTERS.INDUSTRY_CODES, values.industryCodes)
            .set(ACCOUNT_BID_NOTICE_FILTERS.CONTRACT_METHODS, values.contractMethods)
            .set(ACCOUNT_BID_NOTICE_FILTERS.DATE_TYPE, values.dateType)
            .set(ACCOUNT_BID_NOTICE_FILTERS.DATE_FROM, values.dateFrom)
            .set(ACCOUNT_BID_NOTICE_FILTERS.DATE_TO, values.dateTo)
            .set(ACCOUNT_BID_NOTICE_FILTERS.AMOUNT_TYPE, values.amountType)
            .set(ACCOUNT_BID_NOTICE_FILTERS.AMOUNT_MIN, values.amountMin)
            .set(ACCOUNT_BID_NOTICE_FILTERS.AMOUNT_MAX, values.amountMax)
            .set(ACCOUNT_BID_NOTICE_FILTERS.REGION_ONLY, values.regionOnly)
            .set(ACCOUNT_BID_NOTICE_FILTERS.JOINT_CONTRACT, values.jointContract)

    /** 저장값 전체를 빠짐없이 비교해 같은 요청인지 판단하며, 비어 있는 선택값도 서로 같게 취급한다. */
    private fun StoredFilterValues.sameCondition(): Condition =
        ACCOUNT_BID_NOTICE_FILTERS.BID_TYPES
            .eq(bidTypes)
            .and(ACCOUNT_BID_NOTICE_FILTERS.REGION_CODES.eq(regionCodes))
            .and(ACCOUNT_BID_NOTICE_FILTERS.INDUSTRY_CODES.eq(industryCodes))
            .and(ACCOUNT_BID_NOTICE_FILTERS.CONTRACT_METHODS.eq(contractMethods))
            .and(ACCOUNT_BID_NOTICE_FILTERS.DATE_TYPE.isNotDistinctFrom(dateType))
            .and(ACCOUNT_BID_NOTICE_FILTERS.DATE_FROM.isNotDistinctFrom(dateFrom))
            .and(ACCOUNT_BID_NOTICE_FILTERS.DATE_TO.isNotDistinctFrom(dateTo))
            .and(ACCOUNT_BID_NOTICE_FILTERS.AMOUNT_TYPE.isNotDistinctFrom(amountType))
            .and(ACCOUNT_BID_NOTICE_FILTERS.AMOUNT_MIN.isNotDistinctFrom(amountMin))
            .and(ACCOUNT_BID_NOTICE_FILTERS.AMOUNT_MAX.isNotDistinctFrom(amountMax))
            .and(ACCOUNT_BID_NOTICE_FILTERS.REGION_ONLY.eq(regionOnly))
            .and(ACCOUNT_BID_NOTICE_FILTERS.JOINT_CONTRACT.eq(jointContract))

    /** 도메인 값을 정렬된 저장 형태로 바꿔 같은 선택 조합이 항상 같은 값으로 비교되게 한다. */
    private fun PersonalBidNoticeFilter.toStoredValues(): StoredFilterValues =
        StoredFilterValues(
            bidTypes
                .map(BidType::name)
                .sorted()
                .map { it as String? }
                .toTypedArray(),
            regionCodes.sorted().map { it as String? }.toTypedArray(),
            industryCodes.sorted().map { it as String? }.toTypedArray(),
            contractMethods
                .map(ContractMethod::name)
                .sorted()
                .map { it as String? }
                .toTypedArray(),
            dateType?.name,
            dateFrom,
            dateTo,
            amountType?.name,
            amountMin,
            amountMax,
            regionOnly,
            jointContract.name,
        )

    /** 저장된 문자열 값을 도메인 값으로 복원하고 깨진 값은 서버 데이터 오류로 처리한다. */
    private fun AccountBidNoticeFiltersRecord.toSnapshot(): PersonalBidNoticeFilterSnapshot =
        PersonalBidNoticeFilterSnapshot(
            requireNotNull(version),
            PersonalBidNoticeFilter(
                bidTypes = enumSet(bidTypes, "공고 유형", BidType::valueOf),
                regionCodes = regionCodes.orEmpty().filterNotNull().toSet(),
                industryCodes = industryCodes.orEmpty().filterNotNull().toSet(),
                contractMethods = enumSet(contractMethods, "계약방법", ContractMethod::valueOf),
                dateType = enumValue(dateType, "날짜 종류", PersonalBidNoticeDateType::valueOf),
                dateFrom = dateFrom,
                dateTo = dateTo,
                amountType = enumValue(amountType, "금액 종류", PersonalBidNoticeAmountType::valueOf),
                amountMin = amountMin,
                amountMax = amountMax,
                regionOnly = requireNotNull(regionOnly),
                jointContract =
                    enumValue(jointContract, "공동도급", PersonalBidNoticeJointContract::valueOf)
                        ?: persistenceError("개인 필터 공동도급 값이 없습니다."),
            ),
        )

    private fun <T> enumSet(
        values: Array<String?>?,
        field: String,
        parser: (String) -> T,
    ): Set<T> = values.orEmpty().map { enumValue(it, field, parser) ?: persistenceError("$field 값이 없습니다.") }.toSet()

    private fun <T> enumValue(
        value: String?,
        field: String,
        parser: (String) -> T,
    ): T? =
        value?.let {
            try {
                parser(it)
            } catch (_: IllegalArgumentException) {
                persistenceError("개인 필터 $field 저장값이 올바르지 않습니다.")
            }
        }

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    /** 필터 선택값을 DB 배열과 문자열 열에 저장하고 비교하기 위한 내부 형태다. */
    private data class StoredFilterValues(
        val bidTypes: Array<String?>,
        val regionCodes: Array<String?>,
        val industryCodes: Array<String?>,
        val contractMethods: Array<String?>,
        val dateType: String?,
        val dateFrom: LocalDate?,
        val dateTo: LocalDate?,
        val amountType: String?,
        val amountMin: Long?,
        val amountMax: Long?,
        val regionOnly: Boolean,
        val jointContract: String,
    )
}
