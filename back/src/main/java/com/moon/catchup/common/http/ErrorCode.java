package com.moon.catchup.common.http;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;

/** 프론트엔드가 사용할 고정 오류 코드와 HTTP 상태를 정의한다. */
@Getter
@RequiredArgsConstructor
public enum ErrorCode {

    // 4xx 요청 오류
    WITHDRAWAL_INVALID(HttpStatus.FORBIDDEN, "본인 확인에 실패했거나 확인 시간이 지났어요. 다시 인증해 주세요."),
    WITHDRAWAL_BUSY(HttpStatus.CONFLICT, "진행 중인 요청이나 작업이 끝난 후 다시 시도해 주세요."),
    UNAUTHENTICATED(HttpStatus.UNAUTHORIZED, "로그인이 필요합니다."),
    INVALID_CREDENTIALS(HttpStatus.UNAUTHORIZED, "이메일 또는 비밀번호를 확인해 주세요."),
    EMAIL_ALREADY_REGISTERED(HttpStatus.CONFLICT, "이미 가입한 이메일입니다."),
    MERGE_INVALID(HttpStatus.FORBIDDEN, "통합 요청이 만료되었거나 계정이 변경됐어요. 다시 연동해 주세요."),
    MERGE_PASSWORD(HttpStatus.FORBIDDEN, "현재 일반 계정의 비밀번호를 확인해 주세요."),
    MERGE_UNSUPPORTED(HttpStatus.CONFLICT, "일반 계정에서 로그인 수단이 하나인 소셜 전용 계정만 통합할 수 있어요."),
    MERGE_BUSY(HttpStatus.CONFLICT, "진행 중인 생성, 업로드 또는 인증 작업이 끝나면 다시 시도해 주세요."),
    MERGE_CHANGED(HttpStatus.CONFLICT, "자료 수가 변경됐어요. 계정 연동을 다시 시작해 확인해 주세요."),
    SOCIAL_BUSY(HttpStatus.TOO_MANY_REQUESTS, "인증 진행 중인 요청이 많습니다. 잠시 후 다시 시도해 주세요."),
    SOCIAL_DISABLED(HttpStatus.SERVICE_UNAVAILABLE, "이 로그인 제공자의 앱 설정이 필요합니다."),
    SOCIAL_PROVIDER_ERROR(HttpStatus.BAD_GATEWAY, "소셜 계정 정보를 확인하지 못했습니다. 다시 시도해 주세요."),
    SOCIAL_CANCELLED(HttpStatus.BAD_REQUEST, "소셜 계정 인증이 취소됐습니다."),
    SOCIAL_INVALID_STATE(HttpStatus.BAD_REQUEST, "인증 요청이 만료되었거나 일치하지 않습니다. 다시 시작해 주세요."),
    SOCIAL_LINK_REQUIRED(HttpStatus.CONFLICT, "기존 계정으로 로그인한 뒤 계정 연동에서 연결해 주세요."),
    SOCIAL_ALREADY_LINKED(HttpStatus.CONFLICT, "이미 연동된 계정입니다. 기존 연동을 먼저 확인해 주세요."),
    SOCIAL_LAST_METHOD(HttpStatus.CONFLICT, "마지막 로그인 수단은 해제할 수 없습니다."),
    SOCIAL_NOT_LINKED(HttpStatus.NOT_FOUND, "연동된 소셜 계정이 없습니다."),
    ACCESS_DENIED(HttpStatus.FORBIDDEN, "허용되지 않은 요청입니다."),
    INVALID_REQUEST(HttpStatus.BAD_REQUEST, "요청 형식을 확인해 주세요."),
    VALIDATION_FAILED(HttpStatus.BAD_REQUEST, "입력한 내용을 확인해 주세요."),
    SOURCE_NOT_FOUND(HttpStatus.NOT_FOUND, "소스를 찾을 수 없어요."),
    SOURCE_TYPE_IN_USE(HttpStatus.CONFLICT, "문서에 연결된 소스의 유형은 바꿀 수 없어요. 모든 문서에서 연결을 해제한 뒤 다시 시도해 주세요."),
    TEMPLATE_NOT_FOUND(HttpStatus.NOT_FOUND, "템플릿을 찾을 수 없어요."),
    GUID_VERSION_NOT_FOUND(HttpStatus.NOT_FOUND, "가이드 버전을 찾을 수 없어요."),
    GUID_GENERATION_ACTIVE(HttpStatus.CONFLICT, "대기 중이거나 생성 중인 작업이 있어요. 작업이 끝난 후 다시 삭제해 주세요."),
    GUID_NOT_FOUND(HttpStatus.NOT_FOUND, "가이드를 찾을 수 없어요."),
    GENERATION_JOB_NOT_FOUND(HttpStatus.NOT_FOUND, "생성 작업을 찾을 수 없어요."),
    GENERATION_JOB_DUPLICATE(HttpStatus.CONFLICT, "같은 대상의 생성 작업이 진행 중이에요."),
    COPY_SOURCE_CHANGED(HttpStatus.CONFLICT, "사본의 사실 소스가 변경됐어요. 사본에서 변경 내용을 확인하고 사용할 소스만 반영해 주세요."),
    SOURCE_CLARIFICATION_CONFLICT(HttpStatus.CONFLICT, "소스가 변경됐어요. 현재 내용을 확인하고 다시 생성해 주세요."),
    PREFERENCES_CHANGED(HttpStatus.CONFLICT, "개인 작성 설정이 변경됐어요. 다시 불러와 주세요."),
    DOCUMENT_NOT_FOUND(HttpStatus.NOT_FOUND, "문서를 찾을 수 없어요."),
    DOCUMENT_REVISION_CONFLICT(HttpStatus.CONFLICT, "문서 또는 템플릿이 변경됐어요. 다시 불러와 주세요."),
    GUID_BODY_CONFLICT(HttpStatus.CONFLICT, "가이드가 동시에 변경됐어요. 다시 시도해 주세요."),
    ATTACHMENT_NOT_FOUND(HttpStatus.NOT_FOUND, "첨부 파일을 찾을 수 없어요."),
    PAYLOAD_TOO_LARGE(HttpStatus.CONTENT_TOO_LARGE, "파일당 20MiB, 첨부 합계 100MiB까지 가능합니다."),
    INVALID_RANGE(HttpStatus.REQUESTED_RANGE_NOT_SATISFIABLE, "요청한 파일 범위를 읽을 수 없어요."),
    AI_CONNECTION_FORBIDDEN(HttpStatus.FORBIDDEN, "허용된 로컬 Catchup 화면에서 요청해 주세요."),
    AI_CONNECTION_NOT_REGISTERED(HttpStatus.NOT_FOUND, "현재 ChatGPT 연결이 없어요."),
    AI_CONNECTION_BUSY(HttpStatus.CONFLICT, "진행 중인 ChatGPT 연결 작업이 끝난 후 다시 시도해 주세요."),

    AI_GENERATION_PLAN_ACCESS_REQUIRED(HttpStatus.FORBIDDEN, "ChatGPT 연결과 플랜 사용 권한을 확인해 주세요."),
    AI_GENERATION_USAGE_LIMIT(HttpStatus.TOO_MANY_REQUESTS, "ChatGPT 설정의 사용량을 확인해 주세요."),

    // 5xx 서버 오류
    ATTACHMENT_STORAGE_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "첨부 파일을 처리하지 못했어요. 잠시 후 다시 시도해 주세요."),
    AI_CONNECTION_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "ChatGPT 연결 상태를 처리하지 못했어요."),
    AI_GENERATION_MODEL_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "현재 계정에서 생성 모델을 사용할 수 없어요."),
    AI_GENERATION_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "ChatGPT로 문단을 생성하지 못했어요."),
    AI_GENERATION_INVALID_RESPONSE(HttpStatus.BAD_GATEWAY, "ChatGPT가 완성된 문단을 반환하지 않았어요."),
    AI_GENERATION_TIMEOUT(HttpStatus.GATEWAY_TIMEOUT, "ChatGPT 문단 생성 시간이 초과됐어요."),
    DOCUMENT_EXPORT_OVERFLOW(HttpStatus.UNPROCESSABLE_CONTENT, "블록을 벗어난 내용을 수정한 후 다시 내려받아 주세요."),
    DOCUMENT_EXPORT_BUSY(HttpStatus.SERVICE_UNAVAILABLE, "다른 문서를 변환 중이에요. 잠시 후 다시 시도해 주세요."),
    DOCUMENT_EXPORT_TIMEOUT(HttpStatus.GATEWAY_TIMEOUT, "문서 변환 시간이 초과됐어요."),
    INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "요청을 처리하지 못했어요. 잠시 후 다시 시도해 주세요.");

    private final HttpStatus status;
    private final String userMessage;
}
