# 생성 작업과 가이드 연결 이관

## 적용 대상

기존 PostgreSQL의 `generation_jobs.document_id`를 `guid_id`로 바꾸고 `guids.guid_id`에 연결한다. 신규 설치와 기존 설치 모두 [schema.sql](src/main/resources/schema.sql)을 사용한다. 서버가 시작할 때 Spring SQL 초기화가 같은 파일을 실행한다.

## 적용 순서

1. 구버전 서버에서 새 생성 요청 접수를 중단하고 진행 중인 작업을 마친 뒤 모든 인스턴스를 중지한다. 이전 앱은 변경된 열 이름을 사용할 수 없다.
2. 대상 데이터베이스와 스키마를 확인한 뒤 복구 가능한 백업을 만든다. 가이드 및 작업 수, 연결할 가이드가 없는 작업 수를 기록한다.

```sql
SELECT current_database(), current_schema();
SELECT count(*) FROM guids;
SELECT count(*) AS jobs,
       count(*) FILTER (WHERE g.guid_id IS NULL) AS orphan_jobs,
       count(*) FILTER (WHERE j.status IN ('QUEUED', 'RUNNING')) AS active_jobs
FROM generation_jobs j LEFT JOIN guids g ON g.guid_id = j.document_id;
```

3. 새 버전의 서버 한 대를 기동하거나 저장소 루트에서 먼저 아래 명령을 실행한다. 운영 스키마는 `public`이다. 검증할 때는 별도 스키마로 `search_path`를 지정한다. 이관 중에는 작업 테이블에 배타 잠금이 걸린다.

```sh
PGOPTIONS='-c search_path=public' psql -X --set=ON_ERROR_STOP=1 --single-transaction \
  --dbname=catchup --file=back/src/main/resources/schema.sql
```

4. 다음 조회로 작업 수와 연결 해제 건수가 유지되는지 확인한다. `generation_jobs_guid_fk`에는 `ON DELETE SET NULL`이 표시되어야 한다. 기존 활성 작업의 부분 유일 인덱스는 열 이름 변경과 함께 새 열을 가리킨다.

```sql
SELECT count(*) AS jobs, count(*) FILTER (WHERE guid_id IS NULL) AS orphan_jobs,
       count(*) FILTER (WHERE guid_title IS NULL) AS missing_titles
FROM generation_jobs;
SELECT pg_get_constraintdef(oid), convalidated FROM pg_constraint
WHERE conrelid = 'generation_jobs'::regclass AND conname = 'generation_jobs_guid_fk';
SELECT pg_get_indexdef('generation_jobs_active_target_unique'::regclass);
SELECT last_value, is_called FROM generation_event_seq;
```

5. 작업 수와 고아 작업 수가 이관 전과 같고 `missing_titles`가 0이면 새 버전의 서버를 기동한다. 검증에 실패하면 새 접수를 계속 중지하고 이관 전 백업을 복구한 뒤 이전 앱을 기동한다. 연결을 비운 작업에는 역이관할 FK가 없으므로 열 이름만 되돌리지 않는다.

## 보존 규칙

- 연결 가능한 기존 작업은 현재 가이드 제목을 보존한다. 이미 삭제된 가이드의 마지막 제목은 확인할 수 없으므로 `삭제된 가이드`로 표시한다. 접수 당시 입력 복사본, 대상 목록, 작업 식별자, 상태, 충돌 초안은 바꾸지 않는다.
- 이전 작업의 `event_id`는 0이다. 새 상태 전이는 `generation_event_seq`에서 1 이상을 발급한다. 초기화를 다시 실행해도 시퀀스와 이미 발급한 순번을 초기화하지 않는다.
- 새 요청은 저장 전에 가이드 공유 잠금을 얻는다. 서비스는 삭제할 가이드를 배타 잠금으로 읽고 대기·실행 작업이 있으면 409를 반환한다. 종료된 작업은 삭제 직전 제목을 저장하고 FK만 비운다. 가이드 삭제는 해당 API를 사용한다.
- 작업 상세의 `document_id`는 계속 접수 당시의 식별자를 반환한다. 목록 및 알림은 현재 가이드 FK로 링크 가능 여부를 판단한다.
