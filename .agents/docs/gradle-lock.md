# Backend Gradle 잠금 운영

모든 Backend Gradle 요청은 저장소 root의 `.agents/bin/gradle-safe <args...>`로 실행한다.
Python 3와 POSIX `fcntl.flock`, FD 상속, 프로세스 그룹, `pthread_sigmask`가 필요하다.
기능·권한·기록 검증 실패 시 Gradle을 실행하는 fallback은 없다.
권한 경계는 macOS와 Linux만 지원하며, 다른 OS에서는 실행을 거절한다.

## 파일과 호환성

기본 경로는 `/private/tmp/mate-backend-gradle-testcontainers.lock`다. 이름은 같지만
디렉터리가 아닌 **영구 일반 파일**이며, wrapper가 삭제·교체하거나 truncate하지 않는다.
`MATE_BACKEND_GRADLE_LOCK_DIR`는 호환을 위해 이름을 유지한 **파일 경로** override다.
모든 협력하는 worktree는 동일 경로와 동일 사용자로 실행해야 한다.
override는 정규화된 절대 파일 경로만 허용한다. 상대 경로, `.`/`..`, 중복 `/`, 끝의 `/`는
자동 보정하지 않고 거절한다. 부모 경로의 symlink도 허용하지 않는다. macOS의 `/tmp`는
별칭이므로 `/private/tmp` 실제 경로를 사용해야 한다. 기본 공통 경로는 그대로다.
`MATE_BACKEND_GRADLE_LOCK_WAIT_SECONDS`는 양의 유한 초 단위 숫자이며 기본값은 5다.
대기 취소는 약 0.1초 간격으로 확인한다. 잘못된 설정은 실행을 거절한다.

파일은 실행 사용자 소유, 정확히 0600 권한, hardlink 수 1이어야 한다. symlink와
디렉터리·FIFO 등 비일반 파일은 거절한다. 부모 경로는 root 또는 실행 사용자 소유이고
group/other 쓰기를 금지한다. root 소유 sticky 임시 디렉터리는 예외다.
설정 원문을 먼저 검증한 뒤 그 경로의 모든 조상을 FD로 열어 mode·ACL과 inode를 검사한다.
symlink를 먼저 실제 경로로 치환해서 원래 경로의 불안전한 부모를 검사에서 빼지 않는다.
열린 디렉터리 inode나 파일 inode가 현재 경로와 달라지면 거절한다.
잘못된 파일을 자동 chmod하거나 교체하지 않는다.

macOS에서 0600 mode만으로는 추가 ACL 쓰기 허용을 배제할 수 없다. helper는 Python 표준
`ctypes`로 열린 파일과 관련 부모 디렉터리 FD의 확장 ACL을 조회한다. 파일 쓰기·추가,
삭제·자식 삭제, 속성·확장 속성·ACL·소유자 변경을 허용하는 entry가 해당 객체의 소유자나
root 이외 principal에 적용되면 거절한다. 부모에서는 파일/하위 디렉터리 추가 권한도 포함한다.
root 소유 sticky tmp의 mode 예외가 ACL의 위험 allow를 허용하는 예외는 아니다.

deny-only와 읽기-only는 기존 mode·소유권 조건을 만족하면 허용한다. 위험 allow의 주체는
OS의 UID→UUID 변환 결과와 비교하며 owner/root 전용일 때만 허용한다. group membership이나
사용자 이름 문자열을 파싱하지 않고, group·불명 주체의 위험 allow와 조회 실패는 거절한다.
UID→UUID 조회가 실패하면 이름으로 추정하거나 대체하지 않는다.

`only_inherit` entry는 현재 객체에 적용되지 않으므로 그 객체의 위험 권한으로 세지 않는다.
자식 파일에 이미 상속되어 적용되는 `inherited` entry는 검사에서 제외하지 않는다. 따라서
상속 전용 ACL이 있는 부모 아래 생성한 0600 파일도 위험 ACL을 받으면 첫 기록 전에 거절한다.
이때 생성된 빈 파일과 ACL은 그대로 보존하며, 삭제나 자동 권한 수정으로 재시도하지 않는다.

이 규칙은 위험 allow의 존재를 검사하는 보수적인 규칙이다. ACL 전체 순서와 실효 권한을
계산하는 엔진이 아니므로 앞선 deny 때문에 실제로 막힌 allow도 거절할 수 있다.
기본 디렉터리 검사를 위해 읽기 FD를 열 수 있어야 하며 조회할 수 없는 경로는 거절한다.

macOS ACL 부재는 살아 있는 FD에서 `acl_get_fd_np`가 NULL/ENOENT를 반환하는 경우로
구분한다. 존재하지 않는 경로는 먼저 open/fstat에서 실패한다. 다른 ACL 조회 오류는 실행을
차단한다. ABI는 SDK의 `sys/acl.h`와 `membership.h` 선언을 따른다. 검증된 ACL 객체만
Darwin의 entry 성공 0 / 끝 -1+EINVAL 규약으로 순회하며, ACL과 별도 할당 qualifier는
각각 `acl_free`한다. entry와 flagset은 ACL이 소유하는 포인터이므로 별도 해제하지 않는다.

Linux의 POSIX ACL에서는 named user/group의 유효 권한을 제한하는 ACL mask가 mode의
group bits에 대응한다. 파일 0600과 부모 group/other 쓰기 금지 검사를 유지하면 ACL mask도
타인의 쓰기를 허용하지 못한다. 기본 ACL을 상속해 만든 파일도 생성 mode로 mask가 제한된다.
sticky tmp 예외에는 기존 소유자/삭제 보호 전제가 적용된다. Linux에서는 Darwin API를
호출하지 않는다. POSIX mode/ACL 및 flock 의미가 다른 파일시스템까지 지원한다고 주장하지 않는다.

API 근거: [Apple ACL FD 조회 구현](https://raw.githubusercontent.com/apple-oss-distributions/Libc/main/posix1e/acl_file.c),
[ACL 부재 처리](https://raw.githubusercontent.com/apple-oss-distributions/Libc/main/gen/filesec.c),
[Darwin entry 순회·qualifier](https://raw.githubusercontent.com/apple-oss-distributions/Libc/main/posix1e/acl_entry.c),
[Linux POSIX ACL 계약](https://man7.org/linux/man-pages/man5/acl.5.html).

기존 디렉터리 잠금이 남아 있으면 새 wrapper는 손대지 않고 거절한다. 기존 소유자가
기존 wrapper의 정상 종료 과정으로 해제할 때까지 기다려야 한다.
새 일반 파일이 생기면 구버전의 `mkdir`, `rmdir`는 실패하므로 구버전 wrapper는 진입하지
못하고 대기한다. 정상적인 순차 실행을 위해 활성 작업 경로를 새 wrapper로 정렬해야 한다.
구버전으로 되돌리는 것만으로는 영구 파일 위에서 실행할 수 없다.

## 기록과 실행 수명

helper는 파일을 열어 배타 OS 잠금을 얻은 뒤 이전 기록을 확인한다. 새 파일은 파일 이름의
디렉터리 fsync도 수행한다. 기존 빈 파일은 생성 중 중단된 상태와 구분할 수 없어 거절한다.
이번 호출이 독점 생성한 빈 파일만 첫 실행을 시작할 수 있다.

기록은 JSON 한 줄이며 `version=1`, `state`, `pid`, `repository`, `started_ns`만 담는다.
PID는 진단용이고 잠금·복구 판단에 쓰지 않는다. argv나 환경값은 기록·진단에 출력하지 않는다.
오류 메시지는 임의 파일 본문이나 OS 예외 원문을 출력하지 않는다. 자식 stdio는 그대로
전달하므로 Gradle 자체가 출력하는 비밀값까지 필터링하는 기능은 아니다.
진단은 고정된 처리 단계명과 OS errno 번호를 제공하며, 구버전 디렉터리와 자식 spawn 실패는
별도 메시지로 구분한다. 원문 traceback은 출력하지 않는다.

`active`를 append하고 fsync에 성공한 뒤에만 자식을 시작한다. 실행 중에는 기록을 다시
쓰거나 truncate하지 않는다. 직접 자식이 0..127 코드로 정상 종료 또는 일반 실패하고 감독자가
종료 요청을 받지 않은 경우에만 같은 실행의 `idle`을 append하고 fsync한다.
직접 자식의 비음수 종료 코드는 그대로 반환한다. 다만 128 이상은 JVM/셸이 신호를 처리한 뒤
스스로 반환한 코드일 수 있어 active를 유지한다. 음수의 직접 신호 종료는 `128 + 신호 번호`로 반환한다.
INT/TERM/HUP 요청은 첫 신호만 전달하고, 자식이 끝날 때까지 기다린다. 신호를 무시하는
자식을 자동 강제 종료하거나 대기 시간을 넘었다고 잠금을 해제하지 않는다.

대기자는 소유자에게 신호를 보내지 않는다. 실행 감독자는 자신이 시작한 자식이 아직
회수되지 않고 실행 중인 것으로 확인될 때만 그 자식의 프로세스 그룹에 신호를 전달한다.
자식 종료와 신호 전송 사이의 경합에서는 아직 회수되지 않은 PID가 재사용되지 않으므로
다른 실행의 그룹을 겨냥하지 않는다. 완료 판정에서는 종료 신호를 일시 차단하고 이미
도착한 요청을 확인한다. 완료 판정 뒤 도착하는 신호는 이미 끝난 작업을 되돌리지 않는다.

명시적인 `LOCK_UN` 호출은 없다. 감독자는 자기 FD만 닫고, 자식에 상속한 FD가 열려 있으면
OS 잠금은 유지된다. 감독자만 SIGKILL로 종료되어도 자식 FD와 미완료 `active` 기록이
재진입을 차단한다. 자식이 FD를 닫더라도 다음 호출은 미완료 기록을 보고 거절한다.
spawn 실패, 감독 중 예외, 종료 요청, 직접 자식의 음수 신호 종료 또는 128 이상 코드에는 `idle`을 쓰지 않는다.

기록은 한 줄 최대 4KiB, 파일 최대 1MiB로 제한한다. 매번 제한 안의 전체 기록을 검증하며,
다음 active/idle 두 레코드(총 8KiB)를 담을 여유가 없으면 시작을 거절한다.
중복 키·키 집합·타입·버전·상태 전이·실행 식별값 불일치, 마지막 부분 기록, 미완료 실행은 자동 복구하지
않는다. 자동 압축·회전·청소 기능은 없다. 장기 사용 시 용량 소진도 수동 검토가 필요하다.

## 보장 경계와 복구

flock은 협력적 잠금이다. 직접 Gradle을 실행하는 우회, 같은 사용자나 root의 고의적인
파일 교체·기록 변조, 서로 다른 잠금 경로, flock 의미를 보장하지 않는 파일시스템은 막지 못한다.
경로 확인과 자식 시작은 하나의 원자적 OS 연산이 아니므로, 비협력적 동시 교체를 완전히
방어한다고 주장하지 않는다. 로컬 파일시스템에서 영구 inode를 보존하는 운영이 전제다.

직접 자식의 종료는 임의 후손·Gradle daemon·Testcontainers 전체의 종료 증명이 아니다.
FD를 상속한 후손은 idle 기록 뒤에도 잠금을 계속 보유할 수 있다. 반대로 FD를 닫고 분리된
daemon은 wrapper 밖에서 계속 실행될 수 있다. 실제 Gradle daemon의 FD/작업 수명은
fake gradlew 검증만으로 보장하지 않는다. JVM PID 생존 확인을 자동 안전 판정에 쓰지 않는다.

미완료·손상·용량 거절이 발생하면 자동 재시도에 의한 복구를 기대하지 않는다. 새 실행을
멈추고 관련 작업·후손·daemon의 실제 종료 여부와 기록 상태를 운영 담당자가 확인한 뒤
명시적인 복구 승인을 받아야 한다. 잠금 파일 삭제·교체나 PID 기반 청소는 복구 방법으로
사용하지 않는다. 이 wrapper는 복구 명령을 제공하지 않으며, 기록 수정도 이번 구현의
자동 동작에 포함하지 않는다. 실제 공용 경로 전환은 실행 중인 작업과 별도로 조율한다.

## 검증 범위

검증은 격리한 임시 fake 저장소와 실제 subprocess/flock을 사용한다. 실제 Gradle,
Testcontainers, 공용 잠금, 다른 작업의 프로세스는 검증 대상으로 조작하지 않는다.
macOS 로컬 실행 결과와 Linux CI 실행 결과를 구분한다. CI 정의가 존재한다는 사실을
Linux에서 실제 실행해 통과한 증거로 취급하지 않는다.
