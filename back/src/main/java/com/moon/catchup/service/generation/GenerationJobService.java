package com.moon.catchup.service.generation;

import java.util.UUID;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.controller.generation.dto.GenerationJobRequest;

/** 현재 로그인 사용자의 가이드 생성 요청을 접수한다. */
public interface GenerationJobService {
    /**
     * 현재 연결 권한을 확인하고 저장된 가이드 입력을 복사한 뒤 작업을 접수한다.
     * <p>최초 생성은 전체 또는 지정한 미작성 영역에 적용한다. 재생성 요청은
     * {@link GenerationInputService#createForRegeneration}에서 문서 유형과 기존 작성 결과,
     * 잠금을 해제한 영역을 검사하고 변경 범위 및 추가 지침을 입력에 고정한다.
     * <p>선택 요청이 기준 시각을 지정하면 입력의 문서 시각과 일치할 때만 접수한다.
     * <p>배치 조정은 자유 배치 최초 생성 또는 본문 전용을 제외한 재생성에서만 요청할 수 있다.
     * 새 페이지 추가에는 배치 조정 동의가 필요하며 두 값은 작업별로만 저장한다.
     * @param documentId 저장된 가이드 ID
     * @param request 생성 범위와 대상 필드의 요청 형식 검증을 마친 요청
     * @return 커밋된 생성 작업 UUID
     * @throws ApiException 권한, 가이드, 대상이나 소스가 유효하지 않거나 활성 작업이 중복된 경우
     */
    public UUID create(long documentId, GenerationJobRequest request);
}
