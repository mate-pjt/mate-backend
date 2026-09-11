package kr.co.mate.mate_api.application.port.out.adminnotification

import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationTarget

/** 관리자 전용 대상 조회다. 가입 검색의 인증회사 가림 정책과 독립적이다. */
interface AdminNotificationTargetQueryPort {
    /**
     * 현재 실제 회사를 검색한다.
     * @param query 검증된 검색 방식·문구·page
     * @param budget 같은 읽기 거래의 남은 시간
     * @return 최소 필드와 전체 건수. 일치 행이 없으면 빈 목록
     */
    fun companies(
        query: AdminNotificationSearchReadQuery,
        budget: AdminNotificationDbBudget,
    ): AdminNotificationCompanyPageReadModel

    /**
     * 현재 활성 계정을 검색한다.
     * @param query 검증된 검색 방식·문구·page
     * @param budget 같은 읽기 거래의 남은 시간
     * @return 최소 필드와 전체 건수. 일치 행이 없으면 빈 목록
     */
    fun accounts(
        query: AdminNotificationSearchReadQuery,
        budget: AdminNotificationDbBudget,
    ): AdminNotificationAccountPageReadModel

    /**
     * 선택 대상의 현재 예상 인원과 표시 요약을 읽는다.
     * @param target 검증된 대상 방식과 선택 ID
     * @param budget 같은 읽기 거래의 남은 시간
     * @return 전체 또는 존재하는 회사/활성 계정의 집계. 선택 ID가 부적격이면 null, 회사 구성원 0명은 count 0
     */
    fun estimate(
        target: AdminNotificationTarget,
        budget: AdminNotificationDbBudget,
    ): AdminNotificationTargetEstimateReadModel?
}

/** 검색어 형태에서 선택한 의미다. 문자열 값은 adapter에서 bind한다. */
enum class AdminNotificationSearchKind { NAME, BUSINESS_NUMBER, EMAIL }

/** application에서 검증한 검색 값과 조회 한도다. */
data class AdminNotificationSearchReadQuery(
    val kind: AdminNotificationSearchKind,
    val value: String,
    val size: Int,
    val offset: Int,
)

/** 관리자에게 필요한 회사 식별 필드다. */
data class AdminNotificationCompanyReadModel(
    val id: Long,
    val name: String,
    val businessNumber: String,
    val verificationStatus: String,
)

/** 관리자에게 필요한 계정 식별 필드다. 이름은 미등록이면 null이다. */
data class AdminNotificationAccountReadModel(
    val id: Long,
    val name: String?,
    val email: String,
)

/** 회사 조회의 저장 경계 결과다. */
data class AdminNotificationCompanyPageReadModel(
    val content: List<AdminNotificationCompanyReadModel>,
    val total: Long,
)

/** 계정 조회의 저장 경계 결과다. */
data class AdminNotificationAccountPageReadModel(
    val content: List<AdminNotificationAccountReadModel>,
    val total: Long,
)

/** 단일 대상 조회가 계산한 예상 인원과 선택 대상 이름이다. */
data class AdminNotificationTargetEstimateReadModel(
    val summary: String,
    val count: Long,
)
