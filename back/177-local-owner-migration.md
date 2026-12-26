# 기존 로컬 자료를 한 계정에 이관하기

**#177 구 스키마 전용 절차다. #259 수동 이관을 시작한 뒤와 신규 설치에서는 실행하지 않는다.**

계정 도입 전 자료는 소유자가 비어 있어 로그인한 사용자에게 보이지 않는다. 가입 순서와 무관하며 서버를 다시 시작해도 자동으로 귀속되지 않는다.

이 절차는 **소유자가 비어 있는 소스·템플릿·가이드 전체가 한 사람의 것인 설치**에서만 사용한다. 여러 사람의 자료가 섞였다면 실행하지 말고 소유자별로 자료와 참조 관계를 먼저 분류한다. 이미 계정에 속한 자료는 유지한다. 소스의 첨부와 완료된 업로드 예약, 가이드의 이미지·버전·디자인 레퍼런스는 상위 자료를 따라간다. 미완료 업로드는 기존 정리 작업이 처리한다.

1. 관리자가 DB를 백업하고, 새 서버의 스키마 초기화와 소유자 계정 가입을 마친다. 모든 생성 및 업로드가 끝난 뒤 서버를 중지한다.
2. 관리자 권한으로 대상 DB 및 스키마를 확인한다. 사용자 본인 확인 후 등록된 계정 UUID와 소문자 이메일을 대조한다. 이력까지 옮긴다면 기존 설치의 요청자 UUID도 확인한다. UUID만으로 자료 소유권을 판단하지 않는다.

```sql
SELECT current_database(), current_schema();
SELECT user_id, email FROM catchup_users;
SELECT count(*) FROM sources WHERE owner_id IS NULL;
SELECT count(*) FROM templates WHERE owner_id IS NULL;
SELECT count(*) FROM guids WHERE owner_id IS NULL;
SELECT requester_id, status, count(*) FROM generation_jobs GROUP BY requester_id, status;
```

3. 저장소 루트에서 아래 명령을 실행한다. 환경 변수에 확인한 값을 지정하고, 별도 스키마를 사용하면 PGOPTIONS의 search_path를 해당 스키마로 설정한다. 스크립트는 계정 UUID와 이메일이 모두 일치해야 실행된다.

```sh
psql -X -d catchup -v owner_id="$OWNER_ID" -v owner_email="$OWNER_EMAIL" \
  -f back/177-local-owner-migration.sql
```

생성 이력은 기본적으로 유지되며 새 계정에서는 보이지 않는다. 해당 사용자 본인의 기존 이력을 확인했다면 다음 명령을 대신 실행한다. 자료 이관이 이미 끝난 뒤에도 실행할 수 있다.

```sh
psql -X -d catchup -v owner_id="$OWNER_ID" -v owner_email="$OWNER_EMAIL" \
  -v legacy_requester_id="$LEGACY_REQUESTER_ID" -f back/177-local-owner-migration.sql
```

지정한 요청자의 삭제된 가이드 이력도 포함한다. 기존 계정 UUID를 이전 요청자로 지정하거나 해당 이력에 진행 중인 작업 또는 타인의 가이드가 있으면 전체 트랜잭션을 취소한다. 이관한 과거 이벤트는 알림으로 다시 보내지 않는다. 기존 AI 인증 파일, OAuth 등록 정보, 로그인 세션은 옮기지 않는다. 사용자는 로그인 후 ChatGPT를 직접 다시 연결한다.

4. 각 UPDATE의 행 수와 COMMIT을 확인하고 2단계 조회를 반복한다. 서버를 시작해 대상 계정에서 자료와 첨부파일이 열리고 다른 계정에는 보이지 않는지 확인한다. 실패한 트랜잭션은 원인을 해결한 뒤 다시 실행할 수 있다. 잘못된 계정으로 커밋한 경우 서버를 중지하고 사전 백업을 복원한다.
