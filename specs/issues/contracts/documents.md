# 가이드 상세 조회

`GET /api/documents/{documentId}`에 등록 응답으로 받은 `guid_id`를 64비트 정수로 전달한다.

| HTTP 상태 | 공통 응답 |
| --- | --- |
| 200 | `error`와 `error_message`는 `null`이며 `response`에 상세 정보를 담는다. |
| 400 | 경로 값을 64비트 정수로 해석할 수 없으면 `INVALID_REQUEST`와 `response: null`을 반환한다. |
| 404 | 해당 식별자의 가이드가 없으면 `GUID_NOT_FOUND`와 `response: null`을 반환한다. |

상세 응답은 `guid_id`, `guid_type`, `template_id`, `title`, `status`, `created_at`, `updated_at`, `template_structure`, `pages`를 포함한다. 일시는 UTC ISO 8601 형식이다.

- `RESUME`, `CAREER_DESCRIPTION`, `PORTFOLIO`의 각 페이지는 `page_number`와 `blocks`를 제공한다. 블록에는 `block_id`, `materials`, `writing_style`, `example`이 포함된다.
- `COVER_LETTER`의 각 페이지는 `page_number`, `question`, `materials`, `guidelines`, `paragraphs`를 제공한다. 문단에는 `paragraph_id`와 `guidelines`가 포함된다.

조회는 가이드에 저장된 템플릿 복사본을 사용하므로 원본 템플릿을 삭제한 뒤에도 가능하다. 페이지, 블록 및 문단은 저장 순서대로 반환한다. 미설정 작성값은 `null`로 표시하며, 저장한 빈 지침은 빈 문자열로 유지한다. 소재와 문체는 소스 식별자 및 직접 입력값으로 표현한다.

두 유형의 전체 응답 예시와 스키마는 `/v3/api-docs`의 상세 GET 작업에서 확인할 수 있다.
