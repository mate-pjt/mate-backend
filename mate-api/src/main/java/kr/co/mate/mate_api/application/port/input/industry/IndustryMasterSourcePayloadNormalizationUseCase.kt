package kr.co.mate.mate_api.application.port.input.industry

import kr.co.mate.mate_api.application.port.input.industry.command.IndustryMasterSourcePayloadNormalizationCommand
import kr.co.mate.mate_api.application.port.input.industry.result.IndustryMasterUpsertResult

/**
 * 업종 원문에서 준비된 업종 마스터와 허용 관계를 원자적으로 저장하는 진입점이다.
 */
interface IndustryMasterSourcePayloadNormalizationUseCase {
    /**
     * 모든 item의 관측을 실제 제한→허용 쌍으로 합치고 기본 업종과 함께 반영한다.
     * 같은 쌍의 이름 충돌은 쓰기 전에 거절한다. 기본 업종 반영 후에도 없거나 삭제된 제한 코드는 관계만으로 생성·복원하지 않는다.
     * 허용 업종의 마스터는 없어도 근거를 보존한다. 관계 empty는 기존 관계를 지우지 않는다.
     * @param command 저장된 원문의 ID·수집 시각과 파싱된 기본 업종·관측 목록
     * @return 기존 기본 업종 집계. 관계 수는 이 집계에 포함하지 않는다.
     * @throws kr.co.mate.mate_api.global.exception.MateException 원문·관측·제한 마스터 검증 또는 저장 정책 실패 시 전체 반영 취소
     */
    fun normalize(command: IndustryMasterSourcePayloadNormalizationCommand): IndustryMasterUpsertResult
}
