package kr.co.mate.mate_api.application.service.industry

import kr.co.mate.mate_api.application.port.input.industry.command.IndustryMasterUpsertCommand
import kr.co.mate.mate_api.application.port.input.industry.result.IndustryCategoryResult
import kr.co.mate.mate_api.application.port.input.industry.result.IndustryMasterResult
import kr.co.mate.mate_api.application.port.input.industry.result.IndustryMasterUpsertResult
import kr.co.mate.mate_api.application.port.out.industry.command.IndustryMasterSaveCommand
import kr.co.mate.mate_api.application.port.out.industry.result.IndustryCategoryReadModel
import kr.co.mate.mate_api.application.port.out.industry.result.IndustryMasterReadModel
import kr.co.mate.mate_api.application.port.out.industry.result.IndustryMasterSaveResult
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
 */
fun IndustryMasterSaveResult.toUpsertResult(): IndustryMasterUpsertResult =
    IndustryMasterUpsertResult(
        requestedCount = requestedCount,
        insertedCount = insertedCount,
        updatedCount = updatedCount,
        skippedDeletedCount = skippedDeletedCount,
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

private fun LocalDateTime?.toApplicationOffsetDateTime(zoneId: ZoneId): OffsetDateTime? = this?.atZone(zoneId)?.toOffsetDateTime()
