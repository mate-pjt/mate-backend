package kr.co.mate.mate_api.application.service.industry

import kr.co.mate.mate_api.application.port.input.industry.command.IndustryMasterSourcePayloadNormalizationCommand
import kr.co.mate.mate_api.application.port.input.industry.command.IndustryMasterUpsertCommand
import kr.co.mate.mate_api.application.port.out.industry.IndustryMasterPort
import kr.co.mate.mate_api.application.port.out.industry.result.IndustryMasterSaveResult
import kr.co.mate.mate_api.global.exception.IndustryErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.OffsetDateTime

/**
 * 업종 저장 command 검증과 persistence port 호출만 담당하는 application component다.
 */
@Component
class IndustryMasterWriter(
    private val industryMasterPort: IndustryMasterPort,
    private val clock: Clock,
) {
    /**
     * 검증된 원문의 기본 정보에 원래 수집 시각과 근거 ID를 연결한다.
     * @param command 기본 정보 후보. 관계 관측은 여기서 저장하지 않는다.
     * @return 실제 저장·최신성/삭제 skip 집계
     * @throws MateException 원문 ID 또는 기본 항목이 유효하지 않으면 저장하지 않는다.
     */
    fun saveSource(command: IndustryMasterSourcePayloadNormalizationCommand): IndustryMasterSaveResult {
        if (command.sourcePayloadId <= 0) throw MateException(IndustryErrorCode.INDUSTRY_PROCESSING_HISTORY_INVALID)
        command.items.forEach { validate(it.industry) }
        return industryMasterPort.saveAll(
            command.items.map {
                it.industry.toSaveCommand(clock.zone).copy(
                    sourcePayloadId = command.sourcePayloadId,
                    sourceFetchedAt = command.sourceFetchedAt,
                    includedLicenseTextValid = it.includedLicenseTextValid,
                )
            },
            OffsetDateTime.now(clock),
        )
    }

    fun saveAll(commands: List<IndustryMasterUpsertCommand>): IndustryMasterSaveResult {
        if (commands.isEmpty()) return IndustryMasterSaveResult.empty()

        commands.forEach(::validate)
        return industryMasterPort.saveAll(
            commands = commands.map { it.toSaveCommand(clock.zone) },
            savedAt = OffsetDateTime.now(clock),
        )
    }

    private fun validate(command: IndustryMasterUpsertCommand) {
        if (command.code.isBlank()) {
            throw MateException(IndustryErrorCode.INVALID_INDUSTRY_CODE, "업종 코드는 비어 있을 수 없습니다.")
        }
        if (command.name.isBlank()) {
            throw MateException(IndustryErrorCode.INVALID_INDUSTRY_NAME, "업종명은 비어 있을 수 없습니다. code=${command.code}")
        }
        if (command.categoryCodes.any(String::isBlank)) {
            throw MateException(
                IndustryErrorCode.INVALID_INDUSTRY_CATEGORY_CODE,
                "Mate 대분류 코드는 비어 있을 수 없습니다. industryCode=${command.code}",
            )
        }
    }
}
