---
status: approved
readiness: ready
active_track: MAT-114-base-amount-zero-and-late-notice
linear_issue: MAT-114
repository: mate-backend
parent_issue: MAT-109
---

# MAT-114 기초금액 0분류와 공고 선행 수신 후 재확인

## 범위와 근거

사용자는 두 문제의 최소 수정, 테스트·독립 리뷰, dev 병합 및 확인 후 main 승격과 운영 자동 배포를 승인했다. 범위 원천은 [MAT-114 후속 comment](https://linear.app/mate-pjt/issue/MAT-114) `8bc9fcaa-94ae-45ef-87b3-dc260b75111e`다. Done 이슈 전체를 재개하지 않는다. 공고·금액 실제 관찰에서는 용역 원천 분류번호 `0`에 양의 기초금액이 있다. 이 번호를 임의로 `1`로 바꾸거나 공사 NOTICE와 합치지 않고 물품·용역 CLASSIFICATION `0`으로 보존한다. 0의 추가적인 업무상 의미는 추정하지 않는다.

공고보다 먼저 도착한 WINDOW item은 활성 공고가 없어 `NOTICE_NOT_FOUND` 실패로 기록된다. 이후 공고 upsert의 `initializeDefaultStates`는 해당 공고에 `UNCHECKED`, `next_check_at=공고 생성 시각`을 삽입한다. 자동 선택은 마감일이 있고 미만료인 활성 공고, 예정 시각 도래, 기술 상태 준비, 진행 중 자동 run/단건 job 없음 등 조건을 요구한다. PR127 이후 정상 `00/0` 단건은 다음 확인 시각을 갱신한다. 따라서 이 조건에서 후속 단건이 원천 금액을 반환하면 기존 흐름으로 회복할 것으로 코드상 판단한다. 실패 원문을 재생하는 보장은 없고, 실제 회복은 아래 통합 테스트로 확인한다. 실패하면 근거를 총괄에 보고하고 실제 원인에 필요한 최소 수정 경로를 확정한다. 새 큐나 복구 프레임워크는 만들지 않는다.

## 변경 계약

- parser는 물품·용역의 ASCII 숫자를 기존과 같이 선행 0을 제거하되 전부 0이면 canonical `0`으로 만든다. 빈 값, 비숫자, 정규화 후 20자 초과는 거부한다. 공사는 raw `0`만 NOTICE로 처리하는 기존 계약을 유지한다.
- 공통 `BidNoticeClassificationIdentityPolicy`는 `0` 또는 선행 0 없는 양의 ASCII 정수(최대 50자)를 허용한다. base amount identity의 20자 제한은 그대로다. 기존 문자열 길이/사전식 비교는 `0`, `1`, `2`, `10` 순서에 맞는다. 공통 정책을 쓰는 catalog, 목록, 관리자, 결과와 관련 공고 조회도 같은 identity를 받아야 한다.
- 새 `V134__allow_zero_base_amount_classification.sql`에서 `bid_notice_base_amounts`의 `chk_bn_base_amount_identity`만 교체한다. NOTICE는 null, CLASSIFICATION은 `0` 또는 기존 양의 canonical 형식을 허용하며 null, `00`, `01`, 음수는 거부한다. 기존 migration은 수정하지 않는다. 기존 양의 데이터는 그대로 유효하다.
- `RelatedBidNoticeRequest`의 명시적인 검증 및 OpenAPI 패턴도 `0` 또는 기존 양의 형식으로 넓힌다. URI·DTO·에러 형태는 유지하며 그 외 endpoint는 공통 selection 정책을 따른다. 원천 입력 검증과 길이 제한을 유지한다. 인증·권한·secret·로그·외부 호출은 변경하지 않는다.
- 기존 트랜잭션, 동시성, sourceInputAt 최신성, snapshot 정합성과 실패 기록을 유지한다. 기존 배포의 old/new 전환은 총괄이 확인한다. `0` 저장 후 구버전은 공통 조회에서 이를 거절할 수 있고 기존 CHECK 복원도 0 데이터가 있으면 실패하므로 단순 코드/스키마 역행이 안전한 rollback은 아니다. 별도 복구 작업은 추가하지 않고 총괄에 이 사실을 전달한다.

## 정확한 허용 파일

제품:
- `mate-api/src/main/java/kr/co/mate/mate_api/application/service/bid/baseamount/parser/NaraBidNoticeBaseAmountPayloadParser.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/service/BidNoticeClassificationIdentityPolicy.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/service/BidNoticeResultClassificationIdentityPolicy.kt` (공통 정책에 맞는 주석만)
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/entity/baseamount/BidNoticeBaseAmountIdentity.kt` (계약 설명 및 오류 문구)
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/input/web/bid/request/RelatedBidNoticeRequest.kt`
- `mate-api/src/main/resources/db/migration/V134__allow_zero_base_amount_classification.sql` (신규)

테스트 및 계획:
- `mate-api/src/test/java/kr/co/mate/mate_api/application/service/bid/baseamount/parser/NaraBidNoticeBaseAmountPayloadParserTest.kt`
- `mate-api/src/test/java/kr/co/mate/mate_api/domain/bid/entity/baseamount/BidNoticeBaseAmountIdentityTest.kt`
- `mate-api/src/test/java/kr/co/mate/mate_api/application/service/bid/classification/BidNoticeClassificationSelectionPolicyTest.kt`
- `mate-api/src/test/java/kr/co/mate/mate_api/adapter/input/web/bid/RelatedBidNoticeQueryControllerTest.kt`
- `mate-api/src/test/java/kr/co/mate/mate_api/global/config/OpenApiConfigTest.kt`
- `mate-api/src/test/java/kr/co/mate/mate_api/adapter/out/persistence/nara/BidNoticeBaseAmountContractMigrationTest.kt`
- `mate-api/src/test/java/kr/co/mate/mate_api/adapter/out/persistence/bid/classification/BidNoticeClassificationCanonicalPersistenceTest.kt`
- `mate-api/src/test/java/kr/co/mate/mate_api/adapter/out/persistence/bid/BidNoticeQueryPersistenceAdapterTest.kt`
- `mate-api/src/test/java/kr/co/mate/mate_api/adapter/out/persistence/bidresult/BidNoticeResultPublicQueryPersistenceAdapterTest.kt`
- `mate-api/src/test/java/kr/co/mate/mate_api/application/service/bid/adminnotice/AdminBidNoticeListRowProjectorTest.kt`
- `mate-api/src/test/java/kr/co/mate/mate_api/application/service/bid/baseamount/BidNoticeBaseAmountSourcePayloadIntegrationTest.kt`
- `implementation_plan.md`

위 경로 외 수정이 필요한 실제 실패가 확인되면 원인과 필요한 정확한 경로를 총괄에 보고한다. 다른 저장소는 소비자 확인만 read-only로 한다.

## 구현 및 검증

1. 공통 identity와 parser, 요청 패턴 및 신규 migration을 위 계약대로 수정한다. 공사 NOTICE와 물품·용역 CLASSIFICATION을 구분한다.
2. 단위 테스트에서 물품·용역 `0` 및 선행 0 정규화, 양의 값, `00` 등의 저장 canonical 거절, 비숫자·빈 값·길이, 공사 원래 동작, 선택 및 요청 `0`/부정 입력과 OpenAPI 패턴을 검증한다.
3. 기존 migration 통합 테스트에서 새 CHECK의 `0`, 양의 값 허용과 null/선행 0/음수 거절, 공사 NOTICE를 검증한다. 기존 저장·조회 통합 테스트에서 물품·용역 `0` 원문이 실제 금액·분류 `0`으로 저장되고 목록·상세/기초금액 선택에서 조회되며 기존 양의 분류와 공사 동작이 유지되는지 확인한다. 관련 공고 요청과 공통 catalog 조회도 `0`을 통과하는지 확인한다.
4. 기존 source payload 통합 테스트에서 WINDOW 금액을 공고 등록 전에 처리해 `NOTICE_NOT_FOUND`를 확인한다. 실제 공고 upsert 경로로 공고를 등록하고 초기 상태와 자동 target 선택을 확인한다. 필요 시 정상 `00/0` 단건으로 다음 일정이 전진하는지 확인한 뒤 다음 선택에서 금액이 있는 단건을 처리하고 NOTICE 금액 저장과 공개 상태를 확인한다. 실제 공고 마감일·clock·run 종료 등 선택 조건을 명시한다. 테스트 보조 insert로 초기 상태를 직접 만들지 않는다.
5. Backend root에서 아래 wrapper만 사용한다. 구현·독립 테스트 단계에서 실패와 skip을 기록한다. 실제 DB 경로가 필요한 기존 통합 테스트만 포함한다.

```bash
DOCKER_HOST=unix:///Users/sanghoon/.orbstack/run/docker.sock .agents/bin/gradle-safe -Pkotlin.daemon.jvmargs=-Xmx4g test --tests '*NaraBidNoticeBaseAmountPayloadParserTest' --tests '*BidNoticeBaseAmountIdentityTest' --tests '*BidNoticeClassificationSelectionPolicyTest' --tests '*RelatedBidNoticeQueryControllerTest' --tests '*OpenApiConfigTest' --tests '*BidNoticeBaseAmountContractMigrationTest' --tests '*BidNoticeClassificationCanonicalPersistenceTest' --tests '*BidNoticeQueryPersistenceAdapterTest' --tests '*BidNoticeBaseAmountSourcePayloadIntegrationTest'
```

독립 test/review는 실제 diff와 실행 결과를 확인한다. inspect·commit·push·PR·배포는 총괄이 수행한다. 장기 문서 영향은 inspect에서 판단한다. 이 설계 단계에서는 제품·테스트 수정, Gradle 실행 및 운영 접근을 하지 않는다.

## 구현 검증 기록

- 독립 리뷰에서 선행 수신 회복 테스트의 run 시작 시각이 공고 생성보다 앞선 fixture 오류를 지적했다. 새 시나리오는 WINDOW 수신 → 실제 공고 upsert → 첫 재확인 실행·정상 0건 수신 → 다음 재확인 실행·금액 수신 순서로 시각을 맞췄다. 기존 테스트의 run 기본 시각은 보존했다. 수정 후 `BidNoticeBaseAmountSourcePayloadIntegrationTest.process_amountBeforeNotice_recoversThroughRecheck`는 1건 통과, 실패·skip 0건이다.
- parser, identity, selection 핵심 단위 테스트 및 물품·용역 `0` 저장과 선행 수신 회복 focused 테스트가 통과했다. 관련 공고 요청, OpenAPI, 분류 catalog, 목록 테스트도 통과했고, 실제 목록의 `0` 금액과 상세 기초금액 선택 경계도 통과했다. 재실행에 따라 기존 test XML은 덮어써진다.
- `BidNoticeBaseAmountContractMigrationTest`는 전용 `migrationTest`에서 6건 통과, 실패·skip 0건이다. 일반 `test`는 migration 클래스를 제외한다. `ktlintTestSourceSetCheck`도 통과했다.
- 최종 보존 XML은 `mate-api/build/reports/mat114-base-fixes/implementation-rerun/`에 source 통합 전체 36건, `mate-api/build/reports/mat114-base-fixes/normal-test/`에 기존 나머지 187건, `mate-api/build/reports/mat114-base-fixes/pre-run/`에 migration 6건, `mate-api/build/reports/mat114-ci-zero-tests/`에 추가 두 클래스 36건이다. 여러 실행 결과를 중복 없이 합산하면 265건 통과, 실패·오류·skip 0건이다.
- 총괄이 MAT-114에 공통 결과 분류 정책 주석 경로를 보완했다. 이 파일은 물품·용역이 `0`도 허용한다는 주석 한 줄만 수정하며 함수 동작은 변경하지 않았다.
- PR128 Full QC에서 실패한 3건은 물품·용역 공개 결과 조회 2건과 관리자 행 투영 1건이 유효해진 분류 `0`을 오류로 기대한 테스트였다. 두 테스트의 `0` 성공과 비정규 분류 거절 검증을 수정한 뒤 두 클래스 전체 36건이 통과했고 실패·skip은 0건이다.
