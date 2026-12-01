# ADR-001. Nexacro 통신: X-API 대신 자체 PlatformXML 코덱

- 상태: 채택 (2026-11-30)
- 관련: SPEC §2, §5(API), BR-01~08 전체

## 배경
SPEC 초기 제안은 Nexacro 서버 연동 라이브러리 사용을 전제한다. 공식 서버 모듈 **X-API**(nexacro-xapi-java)는
Tobesoft 지원 사이트(PRODUCT > Nexacro N > Download > Server)에서 배포되며, 설치 가이드상 jar 옆에
`NexacroN_server_license.xml` 라이선스 파일을 두어야 한다. Maven Central 배포는 확인되지 않았다.
(근거: docs.tobesoft.com server_setup_guide_nexacro_n_v24_ko / X-API 설치, 2026-11-30 확인)

SPEC §2은 라이선스 우회·유료 구매·비밀정보 커밋을 금지한다. 서버 라이선스 파일을 저장소에 넣을 수 없고,
사용자 계정 없이 빌드가 재현되지 않는다.

## 검토한 대안
| 대안 | 장점 | 단점 |
|---|---|---|
| A. X-API 사용 | 공식 지원, 모든 포맷(XML/SSV/Binary) | 라이선스 파일 필요, 빌드 재현 불가, Maven 미배포 |
| B. JSON 포맷(nDataType=3) + Jackson | 표준 라이브러리 | v24 JSON 포맷의 `_RowType_` 규칙 별도 구현 필요, 지원 버전 미확인 |
| **C. PlatformXML(기본 nDataType=0) 자체 코덱** | 공식 문서로 형식 확인 가능, 의존성 없음, transaction() 기본값 | 공식 라이브러리가 아님 → 실제 런타임 호환성은 Nexacro 실행 후 검증 필요 |

## 결정
C. `com.example.price.nexacro`에 StAX 기반 Reader/Writer 구현.
- 공식 문서(Dataset XML Format, v24)의 규칙을 따름: `Root xmlns=".../platform/dataset" ver="4000"`,
  `Parameters/Parameter(id)`, `Dataset/ColumnInfo/Column(id,type,size)`, `Rows/Row type=insert|update|delete`,
  `OrgRow`, Col 태그 없음=null, 빈 Col=빈 문자열, `ErrorCode<0`=실패.
- XXE 방지: DTD·외부 엔티티 비활성화 (테스트 `rejectsExternalEntities`).
- 세 저장 전략이 **모두 같은 코덱**을 사용하므로 비교 공정성에는 영향이 없다.

## 트레이드오프 / 비용
- SSV·Binary·압축 전송은 지원하지 않는다. 바이트 측정은 "비압축 XML 본문" 기준임을 명시해야 한다.
- 실제 Nexacro 런타임이 보내는 XML의 세부 차이(ConstColumn, 추가 Parameter 등)는 런타임 확인 전 **미검증**.
  Reader는 모르는 요소를 skip하도록 관대하게 구현했다.

## 검증
- `PlatformXmlCodecTest` 5건 통과 (문서 예시 형태 파싱, null/빈값, 한글·특수문자 왕복, XXE 거부, 알 수 없는 RowType 거부).
- 실제 Nexacro N V24 런타임 연동 확인 (2026-12-01): 조회 응답 적재, `:U`/`:A` 전송 파싱, 실패 응답(ErrorCode<0) 처리,
  `ds_result` 적재가 모두 정상 동작했다 (TEST_REPORT 화면 테스트, `screenshots/`).
