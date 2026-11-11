package kr.co.mate.mate_api.application.service.industry

import kr.co.mate.mate_api.application.port.input.industry.command.IndustryMasterUpsertCommand
import kr.co.mate.mate_api.application.port.input.industry.query.IndustrySearchQuery
import kr.co.mate.mate_api.application.port.input.industry.result.IndustryCategoryResult
import kr.co.mate.mate_api.application.port.input.industry.result.IndustryFilterCategoryResult
import kr.co.mate.mate_api.application.port.input.industry.result.IndustryMasterResult
import kr.co.mate.mate_api.application.port.input.industry.result.IndustryMasterUpsertResult
import kr.co.mate.mate_api.application.port.input.industry.result.IndustrySearchItemResult
import kr.co.mate.mate_api.application.port.input.industry.result.IndustrySearchResult
import kr.co.mate.mate_api.application.port.out.industry.command.IndustryMasterSaveCommand
import kr.co.mate.mate_api.application.port.out.industry.query.IndustrySearchPortQuery
import kr.co.mate.mate_api.application.port.out.industry.result.IndustryCategoryReadModel
import kr.co.mate.mate_api.application.port.out.industry.result.IndustryFilterCategoryReadModel
import kr.co.mate.mate_api.application.port.out.industry.result.IndustryMasterReadModel
import kr.co.mate.mate_api.application.port.out.industry.result.IndustryMasterSaveResult
import kr.co.mate.mate_api.application.port.out.industry.result.IndustrySearchItemReadModel
import kr.co.mate.mate_api.application.port.out.industry.result.IndustrySearchReadModel
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId

/**
 * application 저장 요청을 persistence 저장 command로 변환한다.
 *
 * 같은 업종-대분류 매핑이 중복 저장되지 않도록 categoryCodes 중복을 제거한다.
 * 나라장터 원천 일시는 use case의 시간대 기준으로 DB에 저장할 OffsetDateTime으로 바꾼다.
 */
fun IndustryMasterUpsertCommand.toSaveCommand(zoneId: ZoneId): IndustryMasterSaveCommand =
    IndustryMasterSaveCommand(
        code = code,
        name = name,
        classificationCode = classificationCode,
        classificationName = classificationName,
        baseLawName = baseLawName,
        baseLawArticle = baseLawArticle,
        baseLawUrl = baseLawUrl,
        relatedRegulation = relatedRegulation,
        includedLicenseText = includedLicenseText,
        isActive = isActive,
        registeredAt = registeredAt.toApplicationOffsetDateTime(zoneId),
        changedAt = changedAt.toApplicationOffsetDateTime(zoneId),
        categoryCodes = categoryCodes.distinct(),
    )

/**
 * persistence 저장 결과를 use case 호출자에게 반환할 결과로 변환한다.
 * @receiver 실제 DB 저장과 삭제·최신성 제외 집계
 * @return requested 수와 실제 성과를 구분한 기본 업종 처리 결과
 */
fun IndustryMasterSaveResult.toUpsertResult(): IndustryMasterUpsertResult =
    IndustryMasterUpsertResult(
        requestedCount = requestedCount,
        insertedCount = insertedCount,
        updatedCount = updatedCount,
        skippedDeletedCount = skippedDeletedCount,
        skippedStaleCount = skippedStaleCount,
    )

/**
 * persistence 업종 조회 read model을 application result로 변환한다.
 */
fun IndustryMasterReadModel.toResult(): IndustryMasterResult =
    IndustryMasterResult(
        code = code,
        name = name,
        classificationCode = classificationCode,
        classificationName = classificationName,
        baseLawName = baseLawName,
        baseLawArticle = baseLawArticle,
        baseLawUrl = baseLawUrl,
        relatedRegulation = relatedRegulation,
        includedLicenseText = includedLicenseText,
        isActive = isActive,
        registeredAt = registeredAt,
        changedAt = changedAt,
        categoryCodes = categoryCodes,
    )

/**
 * persistence 대분류 조회 read model을 application result로 변환한다.
 */
fun IndustryCategoryReadModel.toResult(): IndustryCategoryResult =
    IndustryCategoryResult(
        code = code,
        name = name,
        displayMode = displayMode,
        sortOrder = sortOrder,
        isActive = isActive,
    )

/**
 * 업종 검색 조건에서 blank 값을 제거한다.
 *
 * 화면의 `전체` 대분류 선택은 categoryCode를 보내지 않는 방식으로 표현하므로,
 * 빈 문자열도 조건 없음과 동일하게 다룬다.
 */
fun IndustrySearchQuery.normalize(): IndustrySearchQuery =
    IndustrySearchQuery(
        categoryCode = categoryCode.normalizeBlank(),
        keyword = keyword.normalizeBlank(),
    )

/**
 * application 검색 조건을 persistence 검색 조건으로 변환한다.
 */
fun IndustrySearchQuery.toPortQuery(): IndustrySearchPortQuery =
    IndustrySearchPortQuery(
        categoryCode = categoryCode,
        keyword = keyword,
    )

/**
 * persistence 대분류 count read model을 application result로 변환한다.
 */
fun IndustryFilterCategoryReadModel.toResult(): IndustryFilterCategoryResult =
    IndustryFilterCategoryResult(
        code = code,
        name = name,
        displayMode = displayMode,
        sortOrder = sortOrder,
        industryCount = industryCount,
    )

/**
 * persistence 업종 검색 결과를 application result로 변환한다.
 */
fun IndustrySearchReadModel.toResult(): IndustrySearchResult =
    IndustrySearchResult(
        items = items.map { it.toResult() },
        totalCount = totalCount,
    )

/**
 * persistence 업종 검색 item을 application result item으로 변환한다.
 *
 * @receiver 저장소가 조회한 업종 ID와 표시 정보
 * @return 선택한 업종을 식별할 ID와 표시 정보를 포함한 결과
 */
fun IndustrySearchItemReadModel.toResult(): IndustrySearchItemResult =
    IndustrySearchItemResult(
        industryId = industryId,
        code = code,
        name = name,
        classificationCode = classificationCode,
        classificationName = classificationName,
        categoryCodes = categoryCodes,
    )

private fun LocalDateTime?.toApplicationOffsetDateTime(zoneId: ZoneId): OffsetDateTime? = this?.atZone(zoneId)?.toOffsetDateTime()

private fun String?.normalizeBlank(): String? = this?.trim()?.takeIf { it.isNotEmpty() }
