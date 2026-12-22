# 계정별 생성 테스트

실제 호출을 승인한 경우에만 전용 Catchup 테스트 계정으로 로그인해 ChatGPT를 연결한다. 각 플래그는 해당 명령에만 적용한다. 생성과 자동 분석, 보정 요청이 사용량에 포함된다.

## 백엔드

같은 OS 사용자 환경에서 연결한 테스트 계정의 Catchup UUID를 `CATCHUP_E2E_USER_ID`로 설정한다. `back/`에서 실행한다.

```sh
CATCHUP_RUN_LIVE_SIWC=true ./gradlew test --rerun-tasks \
  --tests '*OpenAiParagraphGenerationProviderTest.generatesUsingAuthorizedLocalAccount' \
  --tests '*CoverLetterLiveEvaluationTest'
```

## 브라우저

별도 검증 스키마를 사용하는 서버와 프론트엔드를 실행한다. 소스가 없는 일회용 연결 계정을 사용한다. 실행 후 합성 소스와 편집한 새 문서가 남는다. 기존 데이터의 이관 검증은 `SourceTypeSchemaTest`에서 실행한다.

- `CATCHUP_BROWSER_URL`에 API를 같은 출처로 제공하는 프론트엔드 주소를 설정한다.
- `CATCHUP_E2E_EMAIL`과 `CATCHUP_E2E_PASSWORD`에 테스트 계정 로그인 정보를 설정한다.
- `CATCHUP_PLAYWRIGHT_MODULE`에 Playwright 모듈 경로를 설정한다. 별도 Chromium 실행 파일을 쓰면 `CATCHUP_CHROMIUM`에 경로를 지정한다.

`front/`에서 실행한다.

```sh
CATCHUP_RUN_LIVE_EDITABLE=1 node --test tests/accountGenerationLive.spec.cjs
```
