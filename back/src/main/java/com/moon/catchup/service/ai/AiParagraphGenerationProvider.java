package com.moon.catchup.service.ai;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.domain.ai.AiGeneratedParagraphVo;
import java.util.UUID;

/** 승인된 AI 연결로 한 문단을 생성한다. */
public interface AiParagraphGenerationProvider {
    /**
     * 입력을 보내고 생성이 완료된 한 문단을 지정한 대상 ID와 함께 반환한다.
     *
     * <p>대상 ID는 호출자가 결과를 연결하는 데 사용하며 원격 제공자에 전달하지 않는다.
     * 연결이나 플랜 권한이 없으면 추론을 시작하지 않는다.
     *
     * @param targetId 결과와 연결할 대상 ID
     * @param input 문단을 만들 텍스트 입력
     * @return 대상 ID와 한 문단
     * @throws ApiException 입력, 연결, 권한, 제공자 호출 또는 결과 검증에 실패한 경우
     */
    public AiGeneratedParagraphVo generate(UUID targetId, String input);

    /**
     * 작업에 고정한 연결로 한 문단을 생성한다.
     *
     * @param requesterId 신뢰된 내부 호출자가 결정한 연결 소유자 UUID
     * @param connectionId 작업 접수 시 고정한 연결 UUID
     * @param targetId 결과와 연결할 내부 대상 UUID
     * @param input 문단을 만들 텍스트 입력
     * @return 대상 ID와 한 문단
     * @throws ApiException 입력, 소유권, 플랜 권한, 제공자 호출 또는 결과 검증에 실패한 경우
     */
    public AiGeneratedParagraphVo generate(UUID requesterId, UUID connectionId, UUID targetId, String input);
}
