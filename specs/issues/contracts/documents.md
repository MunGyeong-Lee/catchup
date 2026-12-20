# 가이드 상세 조회

`GET /api/documents/{documentId}`에 등록 응답으로 받은 `guid_id`를 64비트 정수로 전달한다.

| HTTP 상태 | 공통 응답 |
| --- | --- |
| 200 | `error`와 `error_message`는 `null`이며 `response`에 상세 정보를 담는다. |
| 400 | 경로 값을 64비트 정수로 해석할 수 없으면 `INVALID_REQUEST`와 `response: null`을 반환한다. |
| 404 | 해당 식별자의 가이드가 없으면 `GUID_NOT_FOUND`와 `response: null`을 반환한다. |

상세 응답은 `guid_id`, `guid_type`, `title`, `status`, `created_at`, `updated_at`, `template_structure`, `pages`를 포함한다. 일시는 UTC ISO 8601 형식이다.

- `RESUME`, `CAREER_DESCRIPTION`, `PORTFOLIO`의 각 페이지는 `page_number`와 `blocks`를 제공한다. 블록에는 `block_id`, `materials`, `writing_style`, `example`이 포함된다.
- `COVER_LETTER`의 각 페이지는 `page_number`, `question`, `materials`, `guidelines`, `paragraphs`를 제공한다. 문단에는 `paragraph_id`와 `guidelines`가 포함된다.

조회는 가이드에 저장된 템플릿 복사본을 사용하므로 원본 템플릿을 삭제한 뒤에도 가능하다. 페이지, 블록 및 문단은 저장 순서대로 반환한다. 미설정 작성값은 `null`로 표시하며, 저장한 빈 지침은 빈 문자열로 유지한다. 소재와 문체는 소스 식별자 및 직접 입력값으로 표현한다.

두 유형의 전체 응답 예시와 스키마는 `/v3/api-docs`의 상세 GET 작업에서 확인할 수 있다.

# 가이드 수정

`PUT /api/documents/{documentId}`의 경로에 등록 응답으로 받은 `guid_id`를 64비트 정수로 전달한다. JSON 본문의 수정 범위는 제목과 등록에서 지원하는 작성 설정이다.

- `guid_type`은 저장된 유형과 일치해야 한다. 요청에는 템플릿 ID, 버전, 배치 편집 필드가 없다.
- `title`은 공백만으로 구성할 수 없으며 저장할 때 앞뒤 공백을 제거한다.
- `pages`에는 저장된 JSONB 템플릿 복사본의 모든 페이지와 각 페이지의 블록 또는 문단을 한 번씩 포함한다. 작성 위치는 복사본을 기준으로 검증하고 페이지와 항목은 복사본 순서로 저장한다. 자기소개서의 문단 지침에는 빈 문자열을 보낼 수 있다.
- 소재와 문체의 소스 식별자는 존재해야 하며 문체에는 문체 및 어투 유형을 선택한다.

| HTTP 상태 | 공통 응답 |
| --- | --- |
| 200 | `error`, `error_message`, `response`가 모두 `null`이다. |
| 400 | 경로 식별자나 JSON 본문을 해석할 수 없으면 `INVALID_REQUEST`를 반환한다. 필수값, 유형, 작성 위치 또는 문체 규칙에 어긋나면 `VALIDATION_FAILED`와 `field_errors`를 반환한다. |
| 404 | 가이드가 없거나 수정 중 삭제가 먼저 확정되면 `GUID_NOT_FOUND`를 반환한다. 선택한 소스가 없으면 `SOURCE_NOT_FOUND`를 반환한다. |
| 500 | 예상하지 못한 저장 오류는 `INTERNAL_ERROR`를 반환한다. |

원본 템플릿이 변경되거나 삭제된 뒤에도 저장된 복사본을 기준으로 수정할 수 있다. 성공 후에는 상세 GET으로 저장 결과를 읽을 수 있다. 제목과 작성 설정이 같으면 기존 수정 시각을 유지한다. 검증 또는 저장이 실패하면, 삭제되지 않은 가이드에는 직전에 저장한 값이 남는다.

두 유형의 수정 요청 예시와 스키마는 `/v3/api-docs`의 PUT 작업에서 확인할 수 있다.

# 가이드 삭제

`DELETE /api/documents/{documentId}`의 경로에 등록 응답으로 받은 `guid_id`를 64비트 정수로 전달한다. 요청 본문은 없다.

| HTTP 상태 | 공통 응답 |
| --- | --- |
| 200 | `error`, `error_message`, `response`가 모두 `null`이다. |
| 400 | 경로 값을 64비트 정수로 해석할 수 없으면 `INVALID_REQUEST`와 `response: null`을 반환한다. |
| 404 | 해당 가이드가 없거나 이미 삭제됐으면 `GUID_NOT_FOUND`와 `response: null`을 반환한다. |
| 409 | 대기·실행 중인 생성 작업이 있으면 `GUID_GENERATION_ACTIVE`를 반환한다. 작업 종료 후 다시 삭제할 수 있다. |

삭제 후 같은 식별자로 상세 GET을 호출하면 `404 GUID_NOT_FOUND`를 반환한다. 삭제는 대상 가이드 행에 적용되며 원본 템플릿, 참조 소스와 첨부파일, 다른 가이드를 보존한다. 종료된 생성 작업과 충돌 초안은 삭제 직전 가이드 제목과 함께 보존하고 가이드 FK를 비운다. 가이드 버전과 레퍼런스는 함께 삭제한다. [생성 작업 이관 절차](../../../back/170-generation-jobs-migration.md)를 참고한다.

응답 예시와 스키마는 `/v3/api-docs`의 DELETE 작업에서 확인할 수 있다.

# 저장 문서 다운로드

[#21 출력 계약과 한글 검증 표본](document-export.md)에서 다운로드 요청, 형식별 파일 및 오류 응답의 검증 기준을 관리한다.
