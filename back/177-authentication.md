# Catchup 로그인 운영과 검증

## 운영 설정

백엔드는 기존처럼 루프백에서 실행한다. 로컬 Vite 프록시는 요청의 Host를 유지해야 한다. 프론트 포트가 5173이 아니면 `CATCHUP_AI_MANAGEMENT_FRONTEND_PORT`를 실제 포트에 맞춘다. 이 설정은 인증을 포함한 모든 API에 적용한다.

서버는 기본적으로 시작할 때 32바이트 서명 키를 새로 생성한다. 이 경우 서버를 다시 시작하면 다시 로그인해야 한다. 재시작 후에도 1시간 이내 세션을 유지하려면 암호학적 난수로 생성한 최소 32바이트 키를 Base64로 인코딩하여 `CATCHUP_JWT_SECRET_BASE64`에 설정한다. 이 값은 서버의 비밀 설정으로만 관리한다. 변경하면 이전 키로 발급한 쿠키는 인증되지 않는다.

이메일과 비밀번호로 가입하거나 [소셜 로그인과 계정 연동](social-login.md)을 사용할 수 있다. 이메일 인증을 별도로 하지 않으므로 기존 로컬 자료를 이관하기 전에 관리자가 계정 소유자를 확인해야 한다. [기존 자료 이관 절차](177-local-owner-migration.md)에 따라 지정한 계정으로만 옮긴다. 로그인 후 AI 설정에서 ChatGPT를 새로 연결한다. 계정별로 `~/.config/catchup/ai/connections/users/{user_id}/`를 사용한다. 기존 설치 파일을 새 경로에 복사하지 않는다.

## 요청 계약

- 일반 가입·로그인, 소셜 제공자 조회, 소셜 로그인 시작과 인증 완료는 로그인 없이 사용할 수 있다. 소셜 계정 연동과 해제는 로그인해야 한다. 비밀번호는 공백만으로 구성할 수 없고 길이는 10~128자다.
- POST, PUT, PATCH, DELETE에는 요청 Host와 같은 Origin 및 `X-Catchup-Request: 1`이 필요하다. 외부 출처의 CORS 요청은 허용하지 않는다.
- 로그인하면 `catchup_session` 쿠키가 발급된다. 경로는 `/api`, 속성은 HttpOnly와 SameSite=Strict이다. HTTPS에서는 Secure도 설정한다. 쿠키는 브라우저가 전송하며 프론트엔드가 JWT 원문을 저장하지 않는다.
- JWT는 발급자, 대상, 서명, 유효 시간, 세션 ID와 사용자 ID를 모두 확인한다. 리프레시 토큰은 발급하지 않는다. 로그아웃하면 현재 세션을 폐기하고 그 세션의 생성 알림과 진행 중인 ChatGPT 로그인 시도를 종료한다.
- 인증 누락·만료·폐기는 401, 출처 또는 권한 거절은 403, 소유하지 않은 개인 자료는 404다. 오류 응답은 `error`, `error_message`, `response`를 사용한다.

## 검증

`AuthIntegrationTest`와 `GenerationAccountIntegrationTest`는 운영 SecurityFilterChain으로 실행한다. 기존 익명 계약용 `LegacyTestSecurity`는 테스트 소스에만 포함된다. 실제 브라우저 검증 시 별도 PostgreSQL 스키마와 격리된 파일 저장소를 사용한다. `front/`에서 Playwright 모듈과 Chromium 경로 및 `CATCHUP_BROWSER_URL`을 설정한 뒤 아래 테스트를 실행한다.

```sh
CATCHUP_ACCOUNT_E2E=1 node --test tests/177-account.spec.cjs
```

실제 AI 생성 테스트는 테스트 계정에 직접 ChatGPT 연결을 완료한 후에만 실행한다. `CATCHUP_E2E_EMAIL`과 `CATCHUP_E2E_PASSWORD`는 테스트 실행 환경에만 전달한다.
