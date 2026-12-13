# 생성 작업 상태와 결과 조회

`GET /api/generation-jobs/{jobId}`에 생성 요청의 202 응답으로 받은 작업 UUID를 전달한다. 요청 본문은 없다.

| HTTP 상태 | 공통 응답 |
| --- | --- |
| 200 | `error`와 `error_message`는 `null`이며 `response`에 작업 상태를 담는다. 생성 실행 실패도 작업을 정상적으로 조회했다면 200이다. |
| 400 | 경로 값을 UUID로 해석할 수 없으면 `INVALID_REQUEST`와 `response: null`을 반환한다. |
| 404 | 작업이 없거나 현재 Catchup 요청자의 소유 범위 밖이면 같은 `GENERATION_JOB_NOT_FOUND`, 같은 고정 메시지, `response: null`을 반환한다. 응답에 작업·가이드·소유자 정보는 포함하지 않는다. |
| 500 | 예상하지 못한 조회 장애는 `INTERNAL_ERROR`와 `response: null`을 반환한다. |

조회 권한은 작업 접수 시 기록한 Catchup 요청자와 현재 요청자를 비교해 결정한다. 현재 선택한 ChatGPT 연결의 전환이나 해제는 해당 작업의 조회 권한에 영향을 주지 않는다. HTTP 오류의 `error_message`는 공통 오류 코드의 고정 문구를 사용한다.

## 공통 작업 필드

| 필드 | 의미 |
| --- | --- |
| `job_id` | 생성 POST가 반환한 작업 UUID. |
| `document_id` | 요청 경로의 가이드 식별자. 상세 응답의 `guid_id`와 같은 양의 64비트 정수다. |
| `requested_document_updated_at` | 생성 입력을 복사한 저장 상태의 가이드 `updated_at`을 고정한 UTC ISO 8601 시각. 접수 시각이나 현재 가이드 수정 시각과는 별개다. 화면의 기준 상태 표시용이며 서버의 충돌 판정은 #17에서 같은 저장 상태를 비교하는 규칙으로 수행한다. |
| `targets` | 접수 시 확정한 비어 있지 않은 대상 목록. 전체 생성이면 모든 생성 대상, 부분 생성이면 요청한 대상만 들어간다. |
| `status` | 실행 상태. `QUEUED`, `RUNNING`, `FAILED`, `SUCCEEDED` 중 하나다. |

대상은 저장된 가이드 안의 `page_number`와 `block_id` 또는 `paragraph_id`의 조합으로 식별한다. 모두 양의 정수이며 페이지는 1부터 센다. 그리드 가이드는 `block_id`, 자기소개서는 `paragraph_id`를 사용한다. 대상 목록은 중복 없이 저장된 가이드 순서를 따른다.

## 상태별 필드

| 실행 상태 | 반영 상태 | 응답 필드 |
| --- | --- | --- |
| `QUEUED` | 대기 | 공통 작업 필드만 반환한다. |
| `RUNNING` | 실행 중 | 공통 작업 필드만 반환한다. |
| `FAILED` | 변경 없음 | `failure`에 고정 `code`와 사용자 안내 `message`를 반환한다. |
| `SUCCEEDED` | `APPLIED` | `result.application_status`와 `result.drafts`를 반환한다. 검증된 대상 본문과 결과 기록이 함께 저장됐다. 이후 현재 본문은 가이드 상세 조회에서 확인한다. |
| `SUCCEEDED` | `EDIT_CONFLICT` | 같은 결과 구조를 반환한다. 생성 초안은 작업 결과에 저장되며 가이드의 최신 편집값은 보존된다. |

`result.drafts`의 각 항목은 `target`과 문자열 `content`를 가진다. `targets`와 같은 순서로 각 대상의 검증된 새 본문을 한 번씩 담는다. 대상 밖 본문, 배치, 입력 복사본, 인증 자격·연결 식별자, 프롬프트, 제공자 원문·진단 정보는 반환하지 않는다. 상태에 해당하지 않는 `result`와 `failure`는 생략한다.

| 실패 코드 | 사용자 안내 문구 |
| --- | --- |
| `CONNECTION_UNAVAILABLE` | 생성에 필요한 ChatGPT 연결을 확인해 주세요. |
| `USAGE_LIMIT_REACHED` | 생성 사용 한도에 도달했어요. |
| `GENERATION_FAILED` | 초안을 생성하지 못했어요. |

## 실행 가능한 예시

[상태별 JSON 예시](../../../back/src/test/resources/contracts/generation-job-status-examples.json)는 네 가지 실행 상태, 두 가지 성공 반영 상태와 공통 HTTP 오류를 포함한다. 각 예시의 `http_status`와 `body`는 테스트용 메타데이터와 실제 응답 본문을 각각 나타낸다. `back/`에서 `./gradlew test --tests '*GenerationJobStatusExamplesTest'`로 검증한다.

## 병합 전 합의할 항목

- #17의 POST와 저장 모델에서 UUID 형식과 대상 위치 표현, 접수 시점 `updated_at`의 보존·정밀도, 같은 저장 상태를 비교하는 규칙을 맞춘다.
- Catchup 요청자 식별 방식과 공통 404 코드·문구를 확정한다. 연결·한도·기타 실패의 분류는 #17 워커와 공유한다.
- 가이드 삭제 시 작업·초안 보존 기간과 편집 충돌 초안을 사용자가 적용하는 절차를 정한다.
