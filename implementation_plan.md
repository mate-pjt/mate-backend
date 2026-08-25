# MAT-147 미인증·인증 회사 등록과 전환

status: approved
readiness: ready
active_track: MAT-147-company-registration
linear_issue: MAT-147
repository: mate-backend
parent_issue: MAT-143
baseline: origin/main@cc41dd6

## 목적

가입 사용자가 다음 두 방법 중 하나로 자기 회사를 실제 `company`와 최초 관리자 소속으로 확정할 수 있게 한다.

1. 사업자번호 하나를 입력해 공개 정보를 불러온 뒤 미인증 회사로 등록한다.
2. 유효한 사업자등록증명을 확인한 뒤 인증 회사로 등록하거나, 자신이 속한 같은 사업자번호의 미인증 회사를 인증 전환한다.

번호 조회와 문서 확인 중 생성되는 connection, OCR 결과, verification proposal은 가입 화면을 위한 임시 근거다. 사용자가 등록을 확정해야 회사와 소속이 생긴다.

## 사용자 흐름

### 공통 진입

회사를 새로 등록하는 사용자는 다음 중 하나를 선택한다.

- 사업자등록증명으로 인증 등록
- 사업자번호로 조회한 뒤 미인증 등록
- 회사 등록을 건너뛰고 입찰공고 둘러보기

기존 회사 검색과 소속 신청은 MAT-150이 담당한다. 같은 사업자번호의 다른 회사와 충돌한 뒤 합치기·이의제기하는 흐름은 MAT-145가 담당한다.

### 사업자번호 직접 등록

1. 사용자가 사업자번호를 입력한다.
2. 기존 account-business connection과 가입용 프로필 보강 run이 공개 회사 정보, 업종, 시공능력·공공 인증, 공사실적을 가능한 범위에서 수집한다.
3. 화면은 현재 수집 상태와 확인 가능한 정보를 보여준다.
4. 회사명은 공개 조회 결과에서 반드시 확인되어야 하며 사용자가 직접 입력하거나 덮어쓰지 않는다.
5. 사용자가 회사 정보, 대표자 여부 또는 직급, 희망 금액대를 확인하고 미인증 등록을 확정한다.
6. Backend가 미인증 회사와 최초 ADMIN 소속을 하나의 transaction에서 생성한다.

외부 source가 일부 정보를 제공하지 않거나 일시 실패해도 사업자번호와 회사명을 확인할 수 있으면 미인증 등록은 가능하다. 회사명을 확인하지 못하면 등록을 확정하지 않고 다시 조회, 사업자등록증명 등록 또는 둘러보기를 선택한다. 시공능력, 인증, 실적의 누락은 회사 생성 실패로 바꾸지 않는다.

### 사업자등록증명 인증 등록

1. 사용자가 공식 사업자등록증명을 업로드한다.
2. MAT-141·MAT-142 흐름이 문서 종류, 발급일, OCR 정보와 사업자 진위를 확인한다.
3. 화면은 회사 기본 정보와 주력 업종을 먼저 보여주고, 이어서 공개 source에서 확인한 시공능력평가액·대표면허·여성기업·장애인기업·사회적기업 상태를 보여준다.
4. 사용자가 정보, 대표자 여부 또는 직급, 희망 금액대를 확인하고 등록을 확정한다.
5. 같은 사업자번호의 회사가 없으면 인증 회사를 새로 만든다.
6. 사용자가 같은 사업자번호의 미인증 회사에 이미 속해 있으면 회사 ID와 기존 구성원을 유지한 채 그 회사를 인증 상태로 전환한다.

공공 source에서 확인되지 않은 시공능력·인증 값은 `확인되지 않음`으로 표현한다. 사용자가 보완하는 값은 공공기관 확인값과 구분된 사용자 입력 source로 저장하며, 인증 회사 여부 자체는 유효한 사업자등록증명과 사업자 진위 확인으로만 결정한다.

## 제품 규칙

- 사용자는 사업자번호 하나만 입력한다. 미인증 회사는 그 번호에 대한 공개 조회에서 회사명이 확인된 경우에만 생성할 수 있다.
- 공개 조회 회사명은 Backend가 소유하며 클라이언트가 직접 입력하거나 변경할 수 없다.
- 미인증 회사의 대표자명, 주소, 전화번호, 개업일, 주력 업종과 프로필 보강 정보는 source가 제공한 범위만 저장하며 누락을 허용한다.
- 사업자등록증은 인증 근거로 허용하지 않는다.
- 사업자등록증명은 발급처와 무관하게 공식 서식이며 발급 후 30일 이내여야 한다.
- 회사 인증은 사업자 정보 확인이다. 업로더가 법적 대표자 본인임을 인증한 것으로 해석하지 않는다.
- 신규 회사의 첫 구성원은 선택 직급과 관계없이 모든 leaf permission을 가진 ADMIN이다.
- 대표자 선택 시 대표자 직급과 ADMIN을 자동 적용하고 별도 직급 입력을 받지 않는다.
- 대표자가 아니면 회사 종속 직급을 직접 선택·생성하되 첫 구성원의 ADMIN 권한은 바뀌지 않는다.
- 같은 사업자번호의 회사는 동시에 둘 이상 생성될 수 없다.
- 미인증에서 인증으로 바뀔 때 company ID, 기존 membership, 직급과 권한은 유지한다.
- 인증 전환을 요청하는 기존 구성원은 활성 소속과 `회사 인증 서류 제출·교체` 권한을 가져야 한다.
- 다른 사용자가 소유한 회사나 서로 다른 회사 간 충돌을 이 PR에서 자동 병합하지 않는다.

## 확인 정보 계약

가입 확인 화면은 두 등록 방식에서 가능한 한 같은 의미를 사용한다.

### 기본 정보

- 회사명
- 대표자명
- 사업자등록번호
- 주력 업종
- 주소
- 전화번호
- 개업일 또는 설립일 표시값

사업자등록증명 흐름의 사업자번호·대표자명·개업일은 공식 proposal 값을 원천으로 사용하며 클라이언트가 바꿀 수 없다. 회사명·주소·전화번호·주력 업종은 현재 proposal의 사용자 확인 규칙을 유지한다.

사업자번호 흐름에서는 정규화한 번호와 connection에 연결된 공개 source 결과를 사용한다. 공개 source에서 확인된 회사명은 필수이며 나머지는 nullable이다.

### 시공능력·공공 인증

- 최신 표시 가능한 시공능력평가액과 평가연도
- 대표면허 여부
- 여성기업 인증 상태
- 장애인기업 인증 상태
- 사회적기업 인증 상태

boolean으로 모르는 값을 `false`로 바꾸지 않는다. 각 값은 `YES`, `NO`, `UNKNOWN` 의미와 source를 보존한다. 공사실적은 가입 중 별도 목록으로 노출하지 않지만 기존 가입용 보강 run이 수집한 결과는 회사 프로필로 승격한다.

## HTTP 계약

### 기존 번호 조회

`POST /api/v1/account-business-connections`와 `GET /api/v1/account-business-connections/current`를 유지한다.

현재 connection 응답에 가입 확인용 프로필을 추가한다.

- 공개 source에서 확인한 기본 회사 정보
- 주력 업종
- 시공능력 표시값과 대표면허 상태
- 세 공공 인증의 tri-state
- 각 값의 확인 여부/source
- 기존 3-step enrichment 진행 상태

응답은 polling 중 부분 값을 반환할 수 있다. terminal 실패와 `NO_DATA`는 HTTP 실패가 아니라 해당 source의 결과 상태로 표현한다.

### 미인증 회사 등록

`POST /api/v1/unverified-company-registrations`

요청은 다음 의미를 가진다.

- 현재 connection ID
- 희망 공고 금액대
- 대표자 여부
- 대표자가 아닐 때 직급명
- `Idempotency-Key` header

회사명·대표자명·주소·전화번호·개업일·업종·시공능력·인증 상태는 request에서 다시 받지 않고, 잠근 connection과 보강 결과에서 읽는다.

성공 시 `201 Created`와 회사 ID, 소속 ID, 계산된 ADMIN role, `UNVERIFIED` 상태, 직급·대표자 결과를 반환한다.

### 인증 회사 등록·전환

기존 `POST /api/v1/company-registrations` 계약을 유지한다.

- 회사가 없으면 기존처럼 인증 회사와 최초 ADMIN을 생성한다.
- 요청 계정이 같은 사업자번호의 미인증 회사에 활성 소속이면 새 회사를 만들지 않고 기존 회사를 인증 전환한다.
- 성공 응답에 최종 verification status와 신규 생성·전환 결과를 구분할 수 있는 의미를 추가한다.

기존 request 필드와 정상 신규 등록 동작은 깨뜨리지 않는다.

### 오류

최소한 다음 실패를 구분한다.

- 현재 connection 없음 또는 connection ID 불일치
- 번호 보강이 아직 등록 가능한 상태가 아님
- 공개 조회 회사명 누락 또는 등록에 사용할 수 없는 조회 상태
- 계정 비활성 또는 이미 다른 회사에 소속됨
- 같은 사업자번호 회사가 이미 존재함
- 문서 proposal이 준비되지 않았거나 stale함
- 인증 전환 대상 회사·사업자번호 불일치
- 인증 전환 권한 없음
- idempotency key 재사용 payload 충돌

모든 응답은 기존 `CommonResponse<T>`와 도메인별 `MateException`/`ErrorCode` 규칙을 따른다.

## 데이터·DB 계약

- `companies.verification_status`에 실제 신규 상태 `UNVERIFIED`를 추가한다. 기존 `LEGACY`, `VERIFIED` 의미는 유지한다.
- `UNVERIFIED` 회사는 `verified_at`, `verified_by_document_version_id`가 없어야 한다.
- 미인증 회사에 한해 대표자명·개업일 등 source가 제공하지 않은 기본 정보의 null을 허용한다. 인증 전환 시 공식 proposal의 필수 값을 채운다.
- `business_identities`의 사업자번호 단일 row를 모든 등록 방식의 직렬화 지점으로 사용한다.
- business identity가 UNVERIFIED일 때 연결된 미인증 company를 식별할 수 있게 관계를 명시한다. 인증 전환 시 같은 관계를 VERIFIED lifecycle로 갱신한다.
- 번호 직접 등록의 멱등 결과는 기존 문서 registration request와 섞지 않는 별도 request 기록으로 보존한다.
- 기존 문서 registration request는 신규 인증과 기존 미인증 회사 전환을 모두 가리킬 수 있게 유지한다.
- 공개 보강 observation과 사용자 보완값의 provenance를 기존 company-profile 모델로 유지한다. 가입 전 connection 범위 결과는 등록 transaction에서 선택한 company로 승격한다.
- destructive backfill이나 기존 LEGACY 회사의 상태 재해석은 하지 않는다.

## 책임 분리

### 번호 조회·프로필 보강

- connection은 가입 중 선택한 사업자번호와 비동기 보강 run의 수명주기를 소유한다.
- 각 외부 adapter는 원문 응답을 관측값으로 변환한다.
- application query는 기본 정보, 업종, 시공능력과 인증을 가입 화면용 read model로 조합한다.
- 회사 생성 여부와 인증 상태를 외부 adapter가 결정하지 않는다.

### 등록 application

- 입력을 정규화하고 대표자/직급 불변식과 등록 방식별 필수값을 검증한다.
- 미인증 생성과 인증 신규·전환을 구분한 persistence command를 만든다.
- HTTP DTO, jOOQ record와 외부 API 원문을 알지 않는다.

### 등록 persistence

- account, membership, business identity, connection/proposal과 idempotency request를 잠근다.
- 회사 생성 또는 동일 회사 인증 전환, 최초 ADMIN, position, profile 승격, connection 종료, 문서 연결을 하나의 transaction에서 처리한다.
- 예상 가능한 충돌은 application outcome으로 반환하고 중간 write를 commit하지 않는다.
- 프로필 수집·정규화 정책과 permission 계산을 직접 소유하지 않는다.

### 권한·직급

- MAT-144의 permission catalog, preset registry, role resolver와 회사 종속 position 모델을 재사용한다.
- 등록 persistence는 계산된 ADMIN permission 집합과 position 결과를 저장한다.
- 초대, 소속 승인, 다른 구성원의 권한 편집은 MAT-150 범위다.

## Transaction·동시성·멱등성

- account와 사업자번호 identity를 잠근 뒤 현재 소속과 회사 상태를 다시 확인한다.
- 사업자번호 unique constraint와 identity lifecycle constraint를 최종 방어선으로 둔다.
- 번호 등록과 문서 등록이 동시에 들어와도 한 company만 생성되고, 패자는 결정적인 충돌 결과를 받는다.
- 같은 idempotency key와 같은 payload는 기존 결과를 replay한다.
- 같은 key의 다른 payload는 충돌로 거절한다.
- 인증 전환은 기존 company와 관련 membership을 삭제·복사하지 않고 상태와 공식 정보만 갱신한다.
- 외부 API 호출은 등록 transaction 밖의 기존 enrichment 단계에서 끝낸다.

## 실패·재시도·보안

- 외부 보강의 일시 실패는 기존 bounded retry를 따르며 회사 등록 transaction에서 외부 API를 다시 호출하지 않는다.
- 부분 보강 실패는 미인증 등록을 막지 않는다. 문서 유효성·사업자 진위 실패는 인증 등록을 막는다.
- 사업자번호, 대표자명, 주소, 전화번호, 문서 원문과 외부 응답 body를 로그에 남기지 않는다.
- 인증된 계정만 registration endpoint를 호출할 수 있다.
- 전환은 대상 회사 소속과 leaf permission을 service와 persistence transaction에서 모두 검산한다.
- 응답 캐시는 `no-store`를 유지한다.

## 호환성과 rollback

- 기존 번호 connection endpoint와 문서 등록 endpoint URI를 유지한다.
- 응답 필드 추가는 기존 소비자가 무시할 수 있는 additive 변경으로 한다.
- `UNVERIFIED` 상태를 읽지 못하는 구버전 Backend가 새 row를 만들지 않도록 migration과 binary를 함께 배포한다.
- 이전 binary로 단순 rollback하는 대신 새 상태를 이해하는 forward-fix를 기본 복구 전략으로 한다.
- 기존 LEGACY·VERIFIED row와 공개 회사 프로필 조회는 회귀 검증한다.

## 제외 범위

- 기존 회사 검색·소속 신청·초대·승인: MAT-150
- 서로 다른 회사 간 합치기, 7일 유예, 삭제, 신고·이의제기: MAT-145
- 대표자 변경 승인과 일반 구성원 권한 편집
- 네이버 로그인
- 사업자등록증을 인증 서류로 허용하는 기능
- 공사실적을 가입 화면의 상세 목록으로 표시하는 기능
- mate-frontend 수정
- 운영 배포와 모니터링 구성

## Coding steps

### `mat147-step1-signup-company-profile`

사업자번호 또는 문서 proposal의 가입 확인 화면이 같은 회사 기본 정보·주력 업종·시공능력·공공 인증 의미를 받을 수 있게 한다.

- 번호 보강에서 버리던 공개 기본 회사 정보를 가입 범위 read model로 보존한다.
- connection polling 응답과 문서 proposal 응답에 필요한 확인 정보를 추가한다.
- `UNKNOWN`과 source 실패를 `false`로 바꾸지 않는다.
- 기존 3-step run, profile promotion과 공개 API 호환성을 유지한다.

### `mat147-step2-unverified-company-registration`

사업자번호 connection을 사용해 미인증 회사와 최초 ADMIN을 실제 생성한다.

- `UNVERIFIED` company lifecycle과 nullable 기본 정보 DB 계약
- 번호 등록 전용 idempotency request
- 대표자 또는 회사 직급, 최초 ADMIN permission 저장
- 같은 사업자번호·중복 요청·다른 회사 소속의 원자적 충돌 처리
- 가입 중 profile observation을 새 company로 승격하고 connection을 종료

### `mat147-step3-verified-create-or-convert`

기존 문서 등록을 같은 사업자번호의 신규 인증 또는 기존 미인증 회사 인증 전환으로 완성한다.

- 신규 인증 회사 동작 비회귀
- 동일 company ID와 membership을 유지하는 인증 전환
- 공식 proposal로 인증 필수값과 문서 근거 갱신
- 전환 권한, 사업자번호 일치, 동시 등록과 stale proposal 방어
- 기존 profile provenance와 최초 ADMIN 불변식 유지

각 coding step은 기능 결과와 focused test가 함께 끝나는 단위다. 구현 전 전체 전략을 승인받고, 각 step 시작 전에 구체적인 파일·책임·focused validation 전략을 별도로 제시해 승인받는다.

## 검증

구현 중에는 현재 step의 focused test만 수행한다.

- 가입 프로필: 번호·문서 source 성공, 부분 `NO_DATA`, 일시 실패, tri-state와 provenance
- 미인증 등록: 정상, 필수 회사명, 대표자/직급, 최초 ADMIN, replay, key 충돌, 사업자번호 경합
- 인증 등록·전환: 신규 비회귀, 같은 회사 전환, membership 보존, 권한 없음, 다른 번호, stale proposal, 동시성
- HTTP/OpenAPI: 기존 endpoint 호환, 신규 endpoint, no-store와 오류 코드
- persistence/migration: LEGACY·UNVERIFIED·VERIFIED lifecycle과 rollback/forward compatibility

예상 focused 명령은 구현 step에서 실제 테스트 이름을 확정하며 모두 `.agents/bin/gradle-safe`로 실행한다. 전체 Backend test, build, ktlint, migration, coverage는 모든 coding step 완료 후 inspect workflow에서 한 번만 수행한다.

## 완료 조건

- 사용자가 사업자번호 하나를 입력하면 공개 조회 회사명으로 미인증 회사와 첫 ADMIN을 등록할 수 있다.
- 사업자등록증명으로 새 인증 회사를 만들거나 자신의 동일 미인증 회사를 같은 ID로 인증 전환할 수 있다.
- 번호·문서 확인 화면이 기본 회사 정보, 시공능력과 세 공공 인증의 확인 가능한 값을 제공한다.
- 부분 외부 데이터 실패가 `제한 없음` 또는 `미인증 등록 실패`로 오인되지 않는다.
- 사업자번호 중복, 동시 등록, idempotency replay와 payload 충돌이 원자적으로 처리된다.
- 최초 관리자, 대표자/직급, 권한과 최소 한 명의 ADMIN 불변식이 유지된다.
- MAT-145·MAT-150 범위를 미리 구현하지 않는다.
- focused test, 독립 review와 최종 inspect가 모두 통과한다.
