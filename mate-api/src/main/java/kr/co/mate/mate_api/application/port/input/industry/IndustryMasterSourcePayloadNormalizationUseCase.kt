package kr.co.mate.mate_api.application.port.input.industry

import kr.co.mate.mate_api.application.port.input.industry.command.IndustryMasterSourcePayloadNormalizationCommand
import kr.co.mate.mate_api.application.port.input.industry.result.IndustryMasterUpsertResult

/**
 * 업종 원문에서 기본 정보가 유효한 항목만 원래 수집 시각 기준으로 저장하는 진입점이다.
 */
interface IndustryMasterSourcePayloadNormalizationUseCase {
    /**
     * 관계 오류가 있어도 기본 정보는 저장하며 관계 live 집합은 쓰지 않는다.
     * 원래 (수집 시각,원문 ID)가 최신일 때만 변경한다. source ID 없는 baseline은 엄격히 늦은 시각만 허용한다.
     * 같은 원문/오래된 원문은 no-op이고 삭제된 마스터는 복원하지 않는다.
     * @param command 저장된 원문 ID·최초 수집 시각과 기본 정보가 유효한 항목
     * @return 실제 삽입·갱신·삭제 skip·최신성 skip 집계
     * @throws kr.co.mate.mate_api.global.exception.MateException 기본 정보나 원문 근거가 유효하지 않으면 전체 반영 취소
     */
    fun normalize(command: IndustryMasterSourcePayloadNormalizationCommand): IndustryMasterUpsertResult
}
