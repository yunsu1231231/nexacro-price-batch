# TROUBLESHOOTING

실제로 발생한 문제만 기록한다. 의도적으로 주입한 실패(강제 예외 등)는 실험이므로 여기 기록하지 않고 TEST_REPORT/벤치마크 보고서에 기록한다.
형식: 현상 → 재현 → 가설 → 근거 → 해결 → 재검증

---

## TS-01. 시드 프로시저 실행 시 `ERROR 1366 Incorrect string value` (2026-11-30)

- **현상**: `./database/localdb.sh reset 10000` 실행 시 `ERROR 1366 (HY000): Incorrect string value: '\xEC\x9A\xB0\xEC\x9C\xA0...' for column 'product_name'`.
- **재현**: Windows의 `mysql.exe` 클라이언트로 한글 리터럴이 포함된 `schema.sql`을 리다이렉트 입력.
- **가설**: 서버는 `utf8mb4`로 기동했지만, 클라이언트 연결 문자셋이 Windows 기본값(utf8mb4가 아님)으로 협상되어 UTF-8 바이트가 다른 문자셋으로 해석되었다.
- **근거**: 오류 바이트 `EC 9A B0 EC 9C A0`은 UTF-8 '우유'. 즉 파일은 정상 UTF-8이고, 저장 시점에 문자셋 변환이 실패한 것.
- **해결**: `localdb.sh`의 클라이언트 호출에 `--default-character-set=utf8mb4` 추가.
- **재검증**: 재실행 시 10,000건 시드 성공, `SELECT`로 '우유 상품 000001' 등 정상 조회 확인.

## TS-02. 통합 테스트 전체가 `CannotGetJdbcConnection`으로 실패 (2026-11-30)

- **현상**: 14개 통합 테스트가 `Failed to obtain JDBC Connection`으로 실패.
- **재현**: `./mvnw test`, JDBC URL에 `connectionTimeZone=+09:00` 사용.
- **가설**: 로컬 DB가 내려갔거나 계정 권한 문제.
- **근거**: `localdb.sh status` = running. 원인 체인 `Caused by: java.time.DateTimeException: Invalid ID for region-based ZoneId, invalid format:  09:00`
  → URL 쿼리 문자열의 `+`가 공백으로 디코딩됨. DB 문제가 아니라 URL 인코딩 문제.
- **해결**: `connectionTimeZone=Asia/Seoul`.
- **재검증**: 35개 테스트 통과.

## TS-03. Maven 테스트에서 "Unresolved compilation problem" (2026-11-30)

- **현상**: 소스를 고친 뒤 `./mvnw test`에서 `java.lang.Error: Unresolved compilation problem` 발생.
- **가설**: 이 메시지는 javac가 아니라 Eclipse JDT 컴파일러의 산출물 형식이다 → VS Code Java 확장이 같은 `target/`에 클래스를 쓰고,
  Maven 증분 컴파일이 그 클래스를 최신으로 간주.
- **근거**: 오류 클래스가 고친 소스 이전 상태(이전 메서드 시그니처)를 참조.
- **해결**: 검증 루프(`scripts/verify.sh`)는 항상 `clean test`로 실행.
- **재검증**: `clean test`에서 35/35 통과.

## TS-04. (미해결·재현 안 됨) 첫 Spring 컨텍스트 테스트가 533초 소요 (2026-11-30)

- **현상**: 벤치마크 종료 직후 `verify.sh`에서 `DevMeasurementsTest` 경과 시간이 533.5s (평소 10~13s). 테스트는 통과.
- **재현 시도**: 단독 실행 13.3s, `verify.sh` 재실행 시 전체 37s — 재현되지 않음.
- **확인한 것**: 벤치마크 서버(8080)는 정상 종료되어 있었음(LISTENING 없음). 당시 콘솔 로그는 grep으로 걸러져 보존되지 않음.
- **가설(미검증)**: 직전 30분간 벤치마크 부하 이후 OS/디스크 캐시 또는 IDE 언어 서버의 백그라운드 빌드와의 경합.
- **조치**: 원인 미확정으로 기록만 남긴다. 재발 시 `verify.sh` 전체 출력을 보존하고 스레드 덤프(`jcmd <pid> Thread.print`)를 남길 것.

## TS-05. 드라이버 옵션 비교 실험 중 시스템 대기 모드로 측정 오염 (2026-11-30 ~ 12-01)

- **현상**: 4블록(ABAB) 실험이 15분 예상과 달리 5시간 넘게 걸림. 3번째 블록 행의 타임스탬프에 19:01:06 → 00:13:10 공백.
- **재현/근거**: 원본 CSV의 연속 행 간격 분석에서 5:12:04 공백 1건. Windows System 로그 Kernel-Power 이벤트
  506/566(19:00:45 대기 진입), 507(00:13:07 복귀)와 정확히 일치. 복귀 직후 반복 1건 `RemoteDisconnected` 실패,
  이후 같은 전략 소요 시간이 약 2배(S4 A 0.93 s → 1.66 s).
- **가설**: 사용자가 자리를 비운 사이 전원 정책에 따라 대기 모드 진입. 복귀 후 CPU/디스크 상태가 달라져 블록 간 동일 조건이 깨짐.
- **해결**:
  - 1차 시도 전체를 결과에서 제외하고 원본은 `benchmark/results/exp-localsession-attempt1/`에 사유(`EXCLUDED.md`)와 함께 보존.
  - 실험 스크립트에 `scripts/keepawake.ps1`(`SetThreadExecutionState`, 프로세스가 살아 있는 동안만 유효) 추가.
  - `bench.py`가 연결 오류를 실패 반복으로 기록하도록 한 이전 수정(리뷰 #13) 덕분에 실행이 중단되지 않고 원인 추적이 가능했다.
- **재검증**: 재실행 결과는 REPORT 6절.
- **교훈**: 장시간 측정은 타임스탬프 간격 검사를 집계 전에 수행해야 한다 → `aggregate.py`에 간격 경고 추가.

## TS-06. `mvnw spring-boot:run` 실행 시 `ClassNotFoundException: com.example.price.PriceApplication` (2026-12-01)

- **현상**: `./mvnw spring-boot:run -Dspring-boot.run.profiles=dev`가 `Could not find or load main class com.example.price.PriceApplication`으로 종료.
- **재현**: 공백과 한글이 포함된 프로젝트 경로(예: `D:\프로젝트 폴더\ERP`)에서 실행.
- **근거**: `target/classes/com/example/price/PriceApplication.class`는 존재. 같은 코드의 테스트(`mvnw test`)와 `java -jar` 실행은 정상
  → 빌드 문제가 아니라 플러그인이 띄우는 **별도 JVM의 클래스패스 전달** 문제로 좁혀짐.
- **가설(미검증)**: Windows에서 포크된 JVM에 넘기는 클래스패스 인자의 비ASCII 경로 인코딩이 깨짐 (TS-01, ADR-002의 데이터 디렉터리 이슈와 같은 계열).
- **해결(우회)**: 실행 절차를 `package` 후 `java -jar`로 변경 (README, frontend/README).
- **재검증**: `java -jar ... --spring.profiles.active=dev` 기동 21s, `/api/products/search` 정상 응답, CORS 사전 요청 허용 확인.
