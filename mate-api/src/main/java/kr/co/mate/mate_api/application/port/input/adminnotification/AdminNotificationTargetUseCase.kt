package kr.co.mate.mate_api.application.port.input.adminnotification

import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationTarget
import java.time.OffsetDateTime

/** 관리자 대상 선택과 저장 없는 미리보기 계약이다. SQL timeout은 조회 실패이며 빈 결과가 아니다. */
interface AdminNotificationTargetUseCase {
    /**
     * 삭제되지 않은 실제 회사를 구분해 조회한다.
     * @param query 10자리 ASCII 숫자면 사업자번호 정확검색, 나머지는 회사명 부분검색이다.
     * @return 인증 여부로 같은 번호의 회사를 가리지 않은 최소 필드 page. 일치 항목이 없으면 빈 목록
     */
    fun searchCompanies(query: AdminNotificationSearchQuery): AdminNotificationCompanyPageResult

    /**
     * 활성 계정을 가입 당시 이메일 또는 이름으로 조회한다.
     * @param query @를 포함하면 가입 이메일 전체값 정확검색, 아니면 이름 부분검색이다. 대소문자를 구분하지 않는다.
     * @return 활성/미삭제 계정의 ID·nullable 이름·가입 이메일 page. 일치 항목이 없으면 빈 목록
     */
    fun searchAccounts(query: AdminNotificationSearchQuery): AdminNotificationAccountPageResult

    /**
     * 원본 템플릿의 현재 사용 가능 여부와 선택 대상의 예상 명단 수를 확인한다. DB 쓰기는 하지 않는다.
     * @param query 필수 최종 내용, 선택 대상과 선택적인 템플릿 출처. 문구 override는 원본을 변경하지 않는다.
     * @return 읽기 거래의 조회 시작 기준시각 checkedAt과 당시 DB 조회 상태의 예상 수.
     * 0명도 정상 미리보기이며 예약 인원이나 최종 발송 확정 인원이 아니다.
     * @throws kr.co.mate.mate_api.global.exception.MateException 템플릿 부재 ADN002, 비활성 ADN003, 버전 충돌 ADN004,
     * 선택할 수 없는 회사/계정 ADN005. DB 실패는 정상 결과로 바꾸지 않는다.
     */
    fun preview(query: PreviewAdminNotificationQuery): AdminNotificationPreviewResult
}

/** 회사 선택에 필요한 필드만 포함한다. 동일 사업자번호여도 companyId가 다르면 다른 회사다. */
data class AdminNotificationCompanyResult(
    val companyId: Long,
    val companyName: String,
    val businessNumber: String,
    val verificationStatus: String,
)

/** 가입 이메일은 선택 보조 정보이며 로그인 identity나 발송 경로가 아니다. */
data class AdminNotificationAccountResult(
    val accountId: Long,
    val name: String?,
    val email: String,
)

/** 회사명/번호 검색 결과의 page다. */
data class AdminNotificationCompanyPageResult(
    val content: List<AdminNotificationCompanyResult>,
    val page: Int,
    val size: Int,
    val totalElements: Long,
)

/** 계정 이름/가입 이메일 검색 결과의 page다. */
data class AdminNotificationAccountPageResult(
    val content: List<AdminNotificationAccountResult>,
    val page: Int,
    val size: Int,
    val totalElements: Long,
)

/** 실제 표시 내용과 현재 조회의 예상 인원이다. sourceTemplateRevision은 미리보기에서 확인한 출처다. */
data class AdminNotificationPreviewResult(
    val target: AdminNotificationTarget,
    val targetSummary: String,
    val title: String,
    val body: String,
    val actionPath: String?,
    val estimatedCount: Long,
    val checkedAt: OffsetDateTime,
    val sourceTemplateId: Long?,
    val sourceTemplateName: String?,
    val sourceTemplateRevision: Long?,
)
