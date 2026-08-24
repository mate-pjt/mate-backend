package kr.co.mate.mate_api.domain.companymembership.enums

/** 회사 구성원에게 실제로 저장하고 권한 검사에 사용하는 최소 권한 단위다. */
enum class CompanyPermission(
    val category: CompanyPermissionCategory,
    val displayName: String,
    val description: String,
    val displayOrder: Int,
) {
    COMPANY_INFORMATION_VIEW(
        CompanyPermissionCategory.COMPANY_INFORMATION,
        "회사 정보 조회",
        "회사 기본 정보와 인증 상태를 조회합니다.",
        1,
    ),
    COMPANY_INFORMATION_EDIT(
        CompanyPermissionCategory.COMPANY_INFORMATION,
        "회사 정보 수정",
        "회사에서 직접 관리하는 정보를 수정합니다.",
        2,
    ),
    COMPANY_INFORMATION_REFRESH_REQUEST(
        CompanyPermissionCategory.COMPANY_INFORMATION,
        "회사 정보 최신화 요청",
        "외부 기관의 최신 회사 정보를 다시 수집하도록 요청합니다.",
        3,
    ),
    COMPANY_INFORMATION_CHANGE_REVIEW(
        CompanyPermissionCategory.COMPANY_INFORMATION,
        "수집된 변경사항 반영·거절",
        "새로 수집된 회사 정보 변경사항을 반영하거나 거절합니다.",
        4,
    ),
    COMPANY_VERIFICATION_DOCUMENT_MANAGE(
        CompanyPermissionCategory.COMPANY_INFORMATION,
        "회사 인증 서류 제출·교체",
        "회사 인증에 사용하는 서류를 제출하거나 교체합니다.",
        5,
    ),
    COMPANY_MEMBER_LIST_VIEW(
        CompanyPermissionCategory.MEMBER_MANAGEMENT,
        "구성원 목록 조회",
        "회사 구성원과 초대·소속 상태를 조회합니다.",
        1,
    ),
    COMPANY_MEMBER_INVITE(
        CompanyPermissionCategory.MEMBER_MANAGEMENT,
        "직원 초대",
        "새 구성원을 회사로 초대합니다.",
        2,
    ),
    COMPANY_MEMBERSHIP_REQUEST_REVIEW(
        CompanyPermissionCategory.MEMBER_MANAGEMENT,
        "소속 신청 승인·거절",
        "회사 소속 신청을 승인하거나 거절합니다.",
        3,
    ),
    COMPANY_MEMBER_PROFILE_EDIT(
        CompanyPermissionCategory.MEMBER_MANAGEMENT,
        "팀원 정보 편집",
        "팀원의 회사 직급 등 회사 내부 정보를 편집합니다.",
        4,
    ),
    COMPANY_MEMBER_PERMISSION_MANAGE(
        CompanyPermissionCategory.MEMBER_MANAGEMENT,
        "팀원 권한 변경",
        "팀원에게 부여된 회사 권한을 변경합니다.",
        5,
    ),
    COMPANY_MEMBER_REMOVE(
        CompanyPermissionCategory.MEMBER_MANAGEMENT,
        "팀원 내보내기",
        "팀원의 회사 소속을 종료합니다.",
        6,
    ),
    COMPANY_POSITION_MANAGE(
        CompanyPermissionCategory.MEMBER_MANAGEMENT,
        "직급 생성·이름 변경·삭제",
        "회사에서 선택할 수 있는 직급을 관리합니다.",
        7,
    ),
    COMPANY_MERGE_REQUEST(
        CompanyPermissionCategory.COMPANY_VERIFICATION_AND_MERGE,
        "회사 합치기 신청",
        "중복된 회사 정보의 합치기를 신청합니다.",
        1,
    ),
    COMPANY_MERGE_REVIEW(
        CompanyPermissionCategory.COMPANY_VERIFICATION_AND_MERGE,
        "회사 합치기 승인·거절",
        "다른 회사에서 보낸 합치기 신청을 승인하거나 거절합니다.",
        2,
    ),
    COMPANY_APPEAL_SUBMIT(
        CompanyPermissionCategory.COMPANY_VERIFICATION_AND_MERGE,
        "이의제기 제출",
        "회사 인증이나 소유 관계에 대한 이의제기를 제출합니다.",
        3,
    ),
}
