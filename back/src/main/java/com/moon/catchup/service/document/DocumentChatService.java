package com.moon.catchup.service.document;

import java.util.Map;
import java.util.function.BiConsumer;

/** 인증된 사용자에게 저장 없이 문서 대화 결과를 전달한다. */
public interface DocumentChatService {
    /**
     * 현재 플랜의 완료 응답까지 대화 이벤트를 순서대로 전달한다.
     * @param input 문서, 선택 범위, 작성 자료와 대화
     * @param emit 이벤트명과 데이터 수신기
     * @throws com.moon.catchup.common.http.ApiException 연결 실패 또는 불완전한 응답
     */
    public void stream(Map<String, Object> input, BiConsumer<String, Map<String, Object>> emit);
}
