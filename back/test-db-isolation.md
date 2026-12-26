# 백엔드 DB 검증 실행 경계

정적 검수와 실행 승인이 끝난 뒤에만 `back/`에서 실행한다. Java 21, macOS의
`/usr/bin/python3`, `/Library/PostgreSQL/18/bin` 아래의 PostgreSQL 18 도구가 필요하다.
DB URL, 자격증명, Spring 설정, 실계정 환경변수를 전달하지 않는다.

- 전체 검증은 `./gradlew test --rerun-tasks`로 실행한다.
- 한 클래스는 `./gradlew test --tests 'com.moon.catchup.CatchupApplicationTests' --rerun-tasks`로 실행한다.
- IDE에서도 Gradle 작업에 위임한다. JUnit 세션과 Spring 시작 리스너가 런처, 임시 HOME,
  클래스패스와 검증 설정을 확인한다. 운영 클래스패스의 시작 리스너도 JUnit과 검증용 클래스가
  보일 때 검증 런처와 리스너가 없으면 설정 로딩 전에 중단한다.
- 브라우저 검증은 아래의 전용 FE 런처를 통해서만 기동한다.
- `bootRun`, 운영 jar와 main은 검증에 사용하지 않는다. 작업 세션, 자동화, 검증 런처에서는
  운영 진입점을 차단한다. 일반 사용자의 운영 실행에는 추가 플래그가 필요하지 않다.

## 브라우저 검증 채널

FE 런처가 현재 사용자 소유의 권한 0700 임시 디렉터리에 Unix 도메인 소켓을 열고
`CATCHUP_TEST_SOCKET`에 그 절대 경로만 전달해 자식 `./gradlew --no-daemon bootTestRun`을 띄운다.
외부 인자와 기존 서버 URL은 허용하지 않는다. 서버는 127.0.0.1의 49152–65535 포트 및 DB 인증을
확인한 뒤 소켓으로 한 줄 JSON을 보낸다. `port`는 숫자이고 `token`은 JVM이 생성한 64자 소문자
16진수다. 토큰은 프록시 내부에만 보관하고 로그, 브라우저, URL에 노출하지 않는다.

프록시는 TCP 연결마다 임의의 64자 소문자 16진수 `X-Catchup-Test-Challenge`를 생성해
`GET /__catchup_test_identity`로 보낸다. 이 요청에는 토큰을 보내지 않는다.
204 응답의 `X-Catchup-Test-Proof`는 토큰의 ASCII 바이트를 키로, 챌린지의 ASCII 바이트를
메시지로 사용한 HMAC-SHA256의 소문자 16진수다. 프록시가 증명을 확인한 **같은 연결**에서만
실제 요청에 `X-Catchup-Test-Token`을 붙인다. 자동 재연결, 리다이렉트, 외부 프록시는 허용하지 않는다.
제어 소켓 종료 시 양쪽은 즉시 요청을 중단하고 서버를 닫는다.

## DB 경계

테스트 JVM은 PostgreSQL JDBC jar를 일반 클래스패스에서 제외한다. 전용 드라이버만
별도 클래스 로더로 jar를 열며 주소나 인증 정보가 없는 `jdbc:catchup:isolated`만 받는다.
일반 DriverManager에서 임의의 PostgreSQL URL로 접속할 수 없다. 테스트 코드가 별도 드라이버를
직접 적재하거나 외부 프로세스를 실행하는 경우까지 통제하는 OS 샌드박스는 아니다.

JVM마다 임시 디렉터리에 initdb를 실행하고 127.0.0.1의 49152–65535 중 임의 포트 하나를 쓴다.
포트 충돌, 초기화 실패, 인증 실패, 서버 종료 시 기존 서버나 다른 주소로 재시도하지 않는다.
관리자는 비공개 Unix 소켓으로 설정을 마친 뒤 로그인을 해제한다. verifier는 catchup_test DB의
CONNECT와 사전 생성된 verification, guid_repository, generation_job, legacy_jobs,
source_type_schema 스키마의 USAGE 및 CREATE만 받는다. 새 스키마 생성과 기존 스키마 삭제는 거부된다.
각 테스트는 기본 스키마 외의 변경을 트랜잭션 안에서 수행하고 롤백한다.

public은 검색 경로를 변경해도 사용할 수 없다. 권한이 제한된 NOLOGIN 역할 marker_reader가 소유한
`SELECT isolation_audit.marker_intact()`는 표식이 보존됐는지만 반환한다. 물리 연결과 풀 재대여마다
서버·역할·검색 경로·권한·표식을 검증한다. JVM 파이프가 닫히면 감독 프로세스가 서버와 임시 파일을
정리한다. 감독 프로세스나 Gradle까지 강제 종료하면 임시 파일이 남을 수 있다.

검증 설정은 isolated.yml만 사용한다. 운영 application.yml의 공통 바인딩을 변경할 때 검증 설정도
대조한다. 실계정 LiveAiAccount 호출은 중단하며 실제 S3·AI 연동은 검증에 사용하지 않는다.

### 브라우저 전용 SSE 검증

인증된 합성 계정(`@example.test`)의 세션과 프록시 토큰을 사용해 본문 없이
`POST /api/test/generation-event`를 호출한다. 응답은 200이며 `response.job_id`,
`response.event_id`, `response.status`(`SUCCEEDED`), `response.application_status`(`EDIT_CONFLICT`)를 담는다.
완료 행만 저장하고 실제 커밋 후 알림 경로를 사용한다. 작업 큐와 AI·S3는 호출하지 않는다.
일반 JUnit 및 운영 앱은 이 컨트롤러를 등록하지 않는다.
