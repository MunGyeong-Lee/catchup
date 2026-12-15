package com.moon.catchup.service.generation;

import java.util.UUID;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.controller.generation.dto.GenerationJobRequest;

/** 현재 설치 사용자의 가이드 생성 요청을 접수한다. */
public interface GenerationJobService {
    /**
     * 현재 연결 권한을 확인하고 저장된 가이드 입력을 복사한 뒤 작업을 접수한다.
     * <p>ALL은 모든 작성 위치를 사용한다. SELECTED는 요청 위치를 도메인 값으로 변환하고
     * {@link GenerationInputService#createForSelected}에서 중복과 가이드 유형 및 위치를 검사한다.
     * @param documentId 저장된 가이드 ID
     * @param request 생성 범위와 대상 필드의 요청 형식 검증을 마친 요청
     * @return 커밋된 생성 작업 UUID
     * @throws ApiException 권한, 가이드, 대상이나 소스가 유효하지 않거나 활성 작업이 중복된 경우
     */
    public UUID create(long documentId, GenerationJobRequest request);
}
