# 소셜 로그인과 계정 연동

기존 자료를 계속 쓰려면 **이메일과 비밀번호로 로그인 → 상단 계정 연동 → 제공자 선택** 순서로 진행한다. 외부 인증 페이지로 이동하므로 편집 중인 내용은 먼저 저장한다. 연동을 마치면 다음 로그인부터 같은 계정과 자료를 사용한다. ChatGPT 연결은 별도로 관리한다.

## 로컬 앱 등록

각 개발자 콘솔에 웹 앱을 등록하고 아래 주소를 허용한다. 브라우저에서 여는 주소가 기준이다. 127.0.0.1이나 다른 포트를 쓰면 해당 주소를 별도로 등록한다. 기본 포트를 바꾸면 서버의 `CATCHUP_AI_MANAGEMENT_FRONTEND_PORT`도 맞춘다. Vite 프록시는 Host를 보존해야 한다.

| 제공자 | 리다이렉트 URI | 설정 |
| --- | --- | --- |
| [카카오](https://developers.kakao.com/docs/ko/kakaologin/rest-api) | `http://localhost:5173/oauth/kakao/callback` | 카카오 로그인 활성화, REST API 키 사용. 시크릿 기능을 켰다면 해당 키의 시크릿도 설정 |
| [Google](https://developers.google.com/identity/protocols/oauth2/web-server) | `http://localhost:5173/oauth/google/callback` | 웹 애플리케이션용 OAuth 클라이언트와 동의 화면 설정. openid, email, profile 요청 |
| [네이버](https://developers.naver.com/docs/login/api/api.md) | `http://localhost:5173/oauth/naver/callback` | 네이버 로그인 웹 서비스 URL과 Callback URL 등록 |

카카오와 네이버는 앱에서 닉네임, 프로필 사진, 이메일 동의 항목을 설정한다. 제공 권한이나 동의가 없으면 해당 값은 비어 있을 수 있다. 테스트 상태인 앱은 해당 제공자의 허용 계정으로 확인한다.

백엔드 `.env`에 사용하는 제공자의 값만 입력한 뒤 백엔드를 재시작한다. 비밀값을 프론트엔드 환경 변수나 저장소에 넣지 않는다.

```dotenv
CATCHUP_KAKAO_CLIENT_ID=
CATCHUP_KAKAO_CLIENT_SECRET=
CATCHUP_GOOGLE_CLIENT_ID=
CATCHUP_GOOGLE_CLIENT_SECRET=
CATCHUP_NAVER_CLIENT_ID=
CATCHUP_NAVER_CLIENT_SECRET=
```

키가 빠진 제공자는 로그인 화면에 ‘준비 중’, 계정 연동 화면에 ‘서비스 설정 필요’가 표시된다. 이 표시는 필수 설정의 존재만 확인한다. 실제 값과 주소 등록 여부는 각 제공자의 인증 완료까지 확인한다.

## 가입 및 연동 규칙

- 제공자와 고유 ID가 이미 연결돼 있으면 해당 Catchup 계정으로 로그인한다. 최초 로그인에서 제공받은 이메일과 일치하는 계정이 있으면 가입을 중단하고 직접 연동하도록 안내한다.
- 이메일을 제공받지 못하거나 주소가 다르면 기존 회원 여부를 식별할 수 없다. 이때 최초 소셜 로그인은 별도 계정을 생성한다. 두 계정의 자료를 합치는 기능은 제공하지 않는다.
- 일반 계정 한 개에 제공자별 한 개씩 연결할 수 있다. 소셜 전용 계정도 다른 제공자를 추가할 수 있다. 마지막 로그인 수단은 해제할 수 없다. 해제는 Catchup 내부 연결에만 적용된다.
- 서버 시작 시 `schema.sql`이 기존 일반 계정을 유지하면서 `catchup_social_accounts`를 추가한다. 소셜 전용 계정의 `password_hash`는 NULL이다. 이메일이 있어도 일반 로그인을 허용하지 않는다.
- 일반 회원가입의 `name`은 선택 사항이며 최대 50자다. 소셜 인증 시 기존 계정에서 비어 있는 이름과 사진, 사용 가능한 이메일만 보충한다. 제공자가 공유한 프로필이 바뀌어도 기존 값을 덮어쓰지 않는다.
- 계정 응답에 `name`과 `profile_image_url`을 포함한다. 이름, 이메일, 연결된 제공자 순으로 화면에 표시하고 허용한 제공자 CDN의 HTTPS 사진만 사용한다.
- 인가 요청은 서버 메모리에 5분간 보관한다. 같은 브라우저와 출처, 제공자, 로그인 세션에서 한 번만 완료할 수 있다. 서버를 재시작했거나 세션이 바뀌면 처음부터 다시 진행한다. 외부 토큰은 DB에 저장하지 않는다.
- 로그인은 기존 1시간 JWT 정책을 사용한다. 계정 연동은 세션 만료 시각을 연장하지 않는다.

## 확인 방법

1. 일반 회원이 로그인한 후 각 제공자를 연동하고 로그아웃한다. 해당 제공자 로그인 후 기존 자료와 사용자 ID가 유지되는지 확인한다.
2. 동의 거절, 동일 이메일로 미연동 로그인, 이미 다른 계정에 연결된 ID로 연동을 시도하고 기존 계정에 변화가 없는지 확인한다.
3. 새 소셜 계정으로 가입하고 마지막 수단 해제 차단과 다른 수단 추가 후 해제를 확인한다.

자동화 테스트는 외부 인증을 대체한다. `SocialProviderClientTest`는 제공자 API 계약, `SocialAuthIntegrationTest`는 실제 Spring Security 요청, `SocialAccountIntegrationTest`는 DB 소유권과 동시 변경을 검증한다. [브라우저 검증 환경](177-authentication.md)을 설정하면 front에서 `node --test tests/social-account.spec.cjs`로 화면 흐름을 검증할 수 있다.
