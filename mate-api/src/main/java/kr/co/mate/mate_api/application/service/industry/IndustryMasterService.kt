package kr.co.mate.mate_api.application.service.industry

import kr.co.mate.mate_api.application.port.input.industry.IndustryMasterUseCase
import kr.co.mate.mate_api.application.port.input.industry.command.IndustryMasterUpsertCommand
import kr.co.mate.mate_api.application.port.input.industry.query.IndustrySearchQuery
import kr.co.mate.mate_api.application.port.input.industry.result.IndustryCategoryResult
import kr.co.mate.mate_api.application.port.input.industry.result.IndustryFilterCategoryListResult
import kr.co.mate.mate_api.application.port.input.industry.result.IndustryMasterResult
import kr.co.mate.mate_api.application.port.input.industry.result.IndustryMasterUpsertResult
import kr.co.mate.mate_api.application.port.input.industry.result.IndustrySearchResult
import kr.co.mate.mate_api.application.port.out.industry.IndustryMasterPort
import kr.co.mate.mate_api.global.exception.IndustryErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime

/**
 * 업종 마스터 저장과 조회를 담당하는 application service다.
 *
 * 외부에서 들어온 업종 저장 요청을 검증하고,
 * DB 저장 계층이 이해할 수 있는 command로 변환해 persistence port에 전달한다.
 */
@Service
@Transactional(readOnly = true)
class IndustryMasterService(
    private val industryMasterPort: IndustryMasterPort,
    private val clock: Clock,
) : IndustryMasterUseCase {
    /**
     * 업종 마스터 목록을 bulk로 저장하거나 갱신한다.
     *
     * 빈 수집 결과는 정상 상황일 수 있으므로 DB 저장 계층을 호출하지 않고 0건 결과로 종료한다.
     */
    @Transactional
    override fun upsertAll(commands: List<IndustryMasterUpsertCommand>): IndustryMasterUpsertResult {
        if (commands.isEmpty()) {
            return IndustryMasterUpsertResult.empty()
        }

        commands.forEach { it.validate() }
        val savedAt = OffsetDateTime.now(clock)

        return industryMasterPort
            .saveAll(commands.map { it.toSaveCommand(clock.zone) }, savedAt)
            .toUpsertResult()
    }

    /**
     * 업종 하나를 bulk 저장 정책으로 저장하거나 갱신한다.
     */
    @Transactional
    override fun upsert(command: IndustryMasterUpsertCommand): IndustryMasterUpsertResult = upsertAll(listOf(command))

    /**
     * 업종 코드로 업종 마스터를 조회한다.
     */
    override fun getIndustryByCode(code: String): IndustryMasterResult? {
        validateCode(code)

        return industryMasterPort
            .findByCode(code)
            ?.toResult()
    }

    /**
     * Mate 화면용 업종 대분류 목록을 조회한다.
     */
    override fun getCategories(): List<IndustryCategoryResult> =
        industryMasterPort
            .findCategories()
            .map { it.toResult() }

    /**
     * 사용자 업종 필터 화면에 보여줄 Mate 대분류 목록과 대분류별 업종 수를 조회한다.
     */
    override fun getFilterCategories(): IndustryFilterCategoryListResult =
        IndustryFilterCategoryListResult(
            categories = industryMasterPort.findFilterCategories().map { it.toResult() },
        )

    /**
     * 사용자 업종 필터 화면에 보여줄 업종 목록을 조회한다.
     *
     * categoryCode가 없으면 화면의 `전체` 선택으로 보고 전체 active 업종을 조회한다.
     */
    override fun searchIndustries(query: IndustrySearchQuery): IndustrySearchResult =
        industryMasterPort
            .searchIndustries(query.normalize().toPortQuery())
            .toResult()

    /**
     * 업종 저장 요청의 필수 값을 검증한다.
     *
     * code와 name은 업종 마스터의 최소 식별 정보이고,
     * categoryCodes는 있으면 모두 실제 대분류 코드여야 하므로 blank 값을 허용하지 않는다.
     */
    private fun IndustryMasterUpsertCommand.validate() {
        validateCode(code)

        if (name.isBlank()) {
            throw MateException(IndustryErrorCode.INVALID_INDUSTRY_NAME, "업종명은 비어 있을 수 없습니다. code=$code")
        }

        val blankCategoryCode = categoryCodes.firstOrNull { it.isBlank() }
        if (blankCategoryCode != null) {
            throw MateException(IndustryErrorCode.INVALID_INDUSTRY_CATEGORY_CODE, "Mate 대분류 코드는 비어 있을 수 없습니다. industryCode=$code")
        }
    }

    /**
     * 업종 매칭 기준값인 code가 비어 있지 않은지 확인한다.
     */
    private fun validateCode(code: String) {
        if (code.isBlank()) {
            throw MateException(IndustryErrorCode.INVALID_INDUSTRY_CODE, "업종 코드는 비어 있을 수 없습니다.")
        }
    }
}
