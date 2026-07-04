package kr.co.mate.mate_api.application.port.out.industry

import kr.co.mate.mate_api.application.port.out.industry.command.IndustryMasterSaveCommand
import kr.co.mate.mate_api.application.port.out.industry.query.IndustrySearchPortQuery
import kr.co.mate.mate_api.application.port.out.industry.result.IndustryCategoryReadModel
import kr.co.mate.mate_api.application.port.out.industry.result.IndustryFilterCategoryReadModel
import kr.co.mate.mate_api.application.port.out.industry.result.IndustryMasterReadModel
import kr.co.mate.mate_api.application.port.out.industry.result.IndustryMasterSaveResult
import kr.co.mate.mate_api.application.port.out.industry.result.IndustrySearchReadModel
import java.time.OffsetDateTime

/**
 * 업종 마스터 application service가 DB 저장 계층과 통신할 때 사용하는 output port다.
 *
 * service는 이 port만 알고, jOOQ record나 SQL 구현 방식은 persistence adapter 안에 숨긴다.
 */
interface IndustryMasterPort {
    /**
     * 업종 마스터 목록을 저장하거나 갱신한다.
     *
     * savedAt은 use case가 시작되며 결정한 저장 시각이다.
     * persistence adapter는 현재 시각을 직접 만들지 않고 전달받은 시각을 DB audit 값으로 사용한다.
     */
    fun saveAll(
        commands: List<IndustryMasterSaveCommand>,
        savedAt: OffsetDateTime,
    ): IndustryMasterSaveResult

    /**
     * 업종 코드로 업종 마스터를 조회한다.
     */
    fun findByCode(code: String): IndustryMasterReadModel?

    /**
     * Mate 화면용 업종 대분류 목록을 조회한다.
     */
    fun findCategories(): List<IndustryCategoryReadModel>

    /**
     * 사용자 업종 필터 화면에 보여줄 Mate 대분류 목록과 대분류별 업종 수를 조회한다.
     */
    fun findFilterCategories(): List<IndustryFilterCategoryReadModel>

    /**
     * 사용자 업종 필터 화면에 보여줄 업종 목록을 조회한다.
     */
    fun searchIndustries(query: IndustrySearchPortQuery): IndustrySearchReadModel
}
