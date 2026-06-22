#!/bin/bash
# 모든 스킬에서 공유하는 헌법 리마인드 스크립트
# 실행 시 핵심 규칙을 stdout으로 출력하여 AI 컨텍스트에 주입

echo "============================================"
echo "🔒 MATE 헌법 핵심 규칙 리마인드"
echo "============================================"
echo ""

echo "--- [Entity 절대 금지] ---"
echo "• @Setter, @Data, @AllArgsConstructor 금지"
echo "• @OneToMany 완전 금지"
echo "• @ManyToOne은 반드시 fetch = FetchType.LAZY"
echo "• 양방향 연관관계 금지 (단방향 @ManyToOne만)"
echo ""

echo "--- [레이어 의존성] ---"
echo "• Controller → Service만 허용"
echo "• Controller → Repository 절대 금지"
echo "• Controller → Entity 절대 금지 (DTO만)"
echo "• Repository → Service 절대 금지"
echo ""

echo "--- [예외 처리] ---"
echo "• throw new MateException(ErrorCode) 만 허용"
echo "• RuntimeException, IllegalArgumentException 등 직접 throw 금지"
echo ""

echo "--- [응답] ---"
echo "• 모든 Controller 반환값은 CommonResponse<T>로 래핑"
echo ""

echo "--- [가상 스레드 호환] ---"
echo "• synchronized 사용 금지"
echo "• ThreadLocal 사용 금지"
echo ""

echo "--- [시간] ---"
echo "• LocalDateTime.now() 파라미터 없이 직접 호출 금지"
echo "• Clock 주입받아 LocalDateTime.now(clock) 사용"
echo ""

echo "--- [AI 프로세스] ---"
echo "• 에러 수정 최대 3회 시도, 실패 시 즉시 유저에게 보고"
echo "• 설계 승인 전 코드 작성 금지"
echo "• 파일 수보다 논리적 slice와 좋은 구조를 우선"
 echo "• 구현 전 slice 목표, 파일 목록, 이유, 방식, 리스크, 검증 방법을 먼저 보고"
echo "============================================"
