package kr.co.mate.mate_api.adapter.out.persistence.industry.mapper

import kr.co.mate.mate_api.application.port.out.industry.result.IndustryCategoryReadModel
import kr.co.mate.mate_api.application.port.out.industry.result.IndustryMasterReadModel
import kr.co.mate.mate_api.generated.jooq.tables.records.IndustriesRecord
import kr.co.mate.mate_api.generated.jooq.tables.records.IndustryCategoriesRecord
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import java.time.LocalDateTime
import java.time.OffsetDateTime

/**
 * 업종 마스터 persistence adapter에서 jOOQ record를 application read model로 바꾸는 확장 함수 모음이다.
 *
 * generated record를 adapter 밖으로 내보내지 않고, application 계층에는 저장소 구현과 무관한 read model만 전달한다.
 */
fun IndustriesRecord.toIndustryMasterReadModel(categoryCodes: List<String>): IndustryMasterReadModel =
    IndustryMasterReadModel(
        code = required(code, "저장된 업종 코드가 없습니다."),
        name = required(name, "저장된 업종명이 없습니다."),
        classificationCode = classificationCode,
        classificationName = classificationName,
        baseLawName = baseLawName,
        baseLawArticle = baseLawArticle,
        baseLawUrl = baseLawUrl,
        relatedRegulation = relatedRegulation,
        includedLicenseText = includedLicenseText,
        isActive = isActive ?: false,
        registeredAt = registeredAt.toApplicationLocalDateTime(),
        changedAt = changedAt.toApplicationLocalDateTime(),
        categoryCodes = categoryCodes,
    )

/**
 * Mate 업종 대분류 record를 application read model로 변환한다.
 */
fun IndustryCategoriesRecord.toIndustryCategoryReadModel(): IndustryCategoryReadModel =
    IndustryCategoryReadModel(
        code = required(code, "저장된 업종 대분류 코드가 없습니다."),
        name = required(name, "저장된 업종 대분류명이 없습니다."),
        displayMode = required(displayMode, "저장된 업종 대분류 노출 방식이 없습니다."),
        sortOrder = required(sortOrder, "저장된 업종 대분류 정렬 순서가 없습니다."),
        isActive = isActive ?: false,
    )

private fun OffsetDateTime?.toApplicationLocalDateTime(): LocalDateTime? = this?.atZoneSameInstant(DEFAULT_ZONE_ID)?.toLocalDateTime()

private fun <T : Any> required(
    value: T?,
    message: String,
): T = value ?: persistenceError(message)

private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

private val DEFAULT_ZONE_ID = java.time.ZoneId.of("Asia/Seoul")
