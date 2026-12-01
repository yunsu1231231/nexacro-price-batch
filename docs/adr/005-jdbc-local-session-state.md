# ADR-005. MySQL Connector/J `useLocalSessionState=true`

- 상태: 채택 (2026-12-01)
- 관련: SPEC §6(SQL 실행 횟수 측정), benchmark/REPORT.md 4.4·6절

## 배경
본 벤치마크에서 MySQL `Com_select`가 앱 계층 SELECT 수보다 많았다. general log로 확인한 결과, Connector/J가
INSERT/UPDATE 실행 전마다 `SELECT @@session.transaction_read_only`를 보낸다(쓰기 1건당 DB 왕복 1회 추가).
드라이버가 세션 상태(read-only, autocommit, isolation)를 서버에 물어보는 기본 동작이며, `useLocalSessionState=true`이면
드라이버가 JDBC API로 바꾼 상태를 로컬에서 추적해 이 조회를 생략한다.

## 실험 (benchmark/results/exp-localsession-*.csv)
- 설계: off → on → off → on 4블록(ABAB), 블록당 워밍업 5 + 측정 15, S3·S4 × 3전략. 설정별 측정 30회.
- 1차 시도는 Windows 대기 모드로 오염되어 제외(TS-05, `exp-localsession-attempt1/EXCLUDED.md`).
- DB 확인: Improved S3 `Com_select` 104 → 3, A S3 401 → 201 (숨은 조회 제거 확인).

| 시나리오 | 전략 | off 중앙값 | on 중앙값 | 변화 | 블록 쌍 일관성 |
|---|---|---:|---:|---:|---|
| S3 | Improved | 75.3 ms | 60.3 ms | −19.9% | 두 쌍 모두 감소 (72.9→59.4, 82.5→61.1) |
| S4 | Improved | 76.5 ms | 53.5 ms | −30.1% | 두 쌍 모두 감소 (81.3→53.3, 72.4→53.5) |
| S3 | B | 105.1 ms | 82.2 ms | −21.8% | 두 쌍 모두 감소 |
| S4 | B | 419.7 ms | 323.3 ms | −23.0% | 두 쌍 모두 감소 |
| S3 | A | 1,458.9 ms | 1,253.4 ms | −14.1% | **결론 불가**: 블록 간 시간 드리프트(1,008→1,677 ms)가 효과보다 큼 |
| S4 | A | 1,254.8 ms | 1,389.7 ms | +10.7% | **결론 불가** (같은 이유) |

절대값은 본 벤치마크(2026-11-30 18시)보다 느리다(예: A S3 817 ms vs 약 1,250~1,460 ms). 대기 모드 복귀 후 같은 날 새벽에
실행되어 환경 상태가 달랐다. 따라서 이 실험의 수치는 **실험 내부의 off/on 비교에만** 사용하고 본 벤치마크와 섞지 않는다.

## 결정
기본 JDBC URL에 `useLocalSessionState=true`를 추가한다.

## 위험과 전제
- SQL로 세션 상태를 직접 바꾸면(`SET autocommit`, `SET TRANSACTION ...`, 저장 프로시저 내부 변경) 드라이버의 로컬 상태와 서버가 어긋날 수 있다.
  이 애플리케이션은 Spring 트랜잭션 관리자를 통해 JDBC API로만 상태를 바꾼다. `status()`의 READ COMMITTED도
  `Connection.setTransactionIsolation`으로 설정된다. 예외는 `seed_products()`(dev 전용)로, 내부의 `START TRANSACTION/COMMIT`은
  세션의 read-only/isolation 설정을 바꾸지 않는다.
- 검증: 설정 적용 후 `verify.sh` 39개 테스트 통과(READ COMMITTED 상태 조회, 롤백, 멱등성 포함).

## 비교 공정성
본 벤치마크(off)와 이 실험 모두 세 전략에 같은 설정이 적용된다. 쓰기 수가 같으므로(UPDATE K건) 전략 간 상대 비교 결론은 바뀌지 않는다.
