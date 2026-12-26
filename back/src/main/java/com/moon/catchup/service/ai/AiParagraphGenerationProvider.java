package com.moon.catchup.service.ai;

import com.moon.catchup.common.http.ApiException;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** 승인된 AI 연결로 문서 대화와 소스 추출 및 레퍼런스 분석을 요청한다. */
public interface AiParagraphGenerationProvider {
    /**
     * 현재 사용자의 연결로 레퍼런스의 표현 방식만 추출한다.
     * @param input 참고 범위와 신뢰하지 않는 원문
     * @param imageList 축소한 JPEG 데이터 URL 목록
     * @return 다섯 가지 분석 항목
     * @throws ApiException 연결, 한도, 제공자 응답 오류
     */
    public Map<String, String> analyzeReference(String input, List<String> imageList);

    /**
     * 현재 사용자의 연결로 본인 문서의 사실 후보를 한 번 요청한다.
     * @param imageList 문서 순서대로 변환한 이미지
     * @param schema 유형별 후보 응답 규격
     * @return 검증 전 JSON 문자열
     */
    public String extractSources(List<String> imageList, Map<String, Object> schema);

    /**
     * 현재 사용자의 플랜으로 저장 없이 문서 대화의 텍스트 조각과 최종 출력을 받는다.
     * @param input 문서와 메모리 대화
     * @param instructions 문서 편집 규칙
     * @param onDelta 응답 수신 스레드에서 순서대로 실행되는 콜백
     * @return 완료 이벤트로 검증된 전체 텍스트
     * @throws ApiException 연결 또는 응답 검증 실패
     */
    public String streamDocumentChat(String input, String instructions, Consumer<String> onDelta);
}
