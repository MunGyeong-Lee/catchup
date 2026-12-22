package com.moon.catchup.service.ai;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.domain.ai.AiGeneratedParagraphVo;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 승인된 AI 연결로 개별 문단 또는 자기소개서 문항의 답변을 생성한다. */
public interface AiParagraphGenerationProvider {
    /**
     * 현재 연결로 레퍼런스별 분석에 맞춘 빈 페이지 구성을 요청한다.
     * @param input 범위별 분석과 명시한 유형, 작성 지침
     * @param schema 허용된 구조와 서식
     * @return 제안 JSON
     * @throws ApiException 연결 또는 사용량 오류
     */
    public String designTemplate(String input, Map<String, Object> schema);

    /**
     * 현재 연결에서 문서 항목과 순서만 선택한다.
     * @param input 유형과 작성 지침
     * @param schema 허용한 항목명
     * @return 항목 목록 JSON
     */
    public String outlineDocument(String input, Map<String, Object> schema);

    /**
     * 문서 전체에서 위치별 계획만 제안한다.
     * @param input 허용된 소재와 표현 지침
     * @param schema 계획 전용 출력 스키마
     * @return 구조화된 제안 JSON
     * @throws ApiException 연결 또는 사용량 오류
     */
    public String planDocument(String input, Map<String, Object> schema);

    /**
     * 현재 연결에서 공고 원문에 있는 조건과 기술만 추출한다.
     * @param input 개인정보를 제거한 공고 필드
     * @return 분류별 원문 구절의 JSON
     * @throws ApiException 연결 또는 사용량 오류
     */
    public String analyzePosting(String input);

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
     * 작업에 고정한 연결로 문장마다 근거 키를 표시한 한 문단을 생성한다.
     *
     * @param requesterId 신뢰된 내부 호출자가 결정한 연결 소유자 UUID
     * @param connectionId 작업 접수 시 고정한 연결 UUID
     * @param targetId 결과와 연결할 내부 대상 UUID
     * @param input 문단을 만들 텍스트 입력
     * @return 대상 ID와 한 문단
     * @throws ApiException 입력, 소유권, 플랜 권한, 제공자 호출 또는 결과 검증에 실패한 경우
     */
    public AiGeneratedParagraphVo generate(UUID requesterId, UUID connectionId, UUID targetId, String input);

    /**
     * 작업에 고정한 연결로 자기소개서 한 문항의 전체 또는 선택 문단을 함께 생성한다.
     *
     * @param requesterId 연결 소유자 UUID
     * @param connectionId 작업 접수 시 고정한 연결 UUID
     * @param input 문항, 문단별 근거 키와 원문, 지침 및 재생성 문맥을 담은 JSON
     * @return 완료 이벤트의 원본 JSON 문자열. 호출자가 요청 ID와 문단별 본문을 검증한다.
     * @throws ApiException 입력, 소유권, 플랜 권한 또는 제공자 호출에 문제가 있는 경우
     */
    public String generateCoverLetterAnswer(UUID requesterId, UUID connectionId, String input);

    /**
     * 문서 공통 설계 또는 한 블록의 본문과 디자인을 한 번에 요청한다.
     * @param requesterId 승인된 요청자
     * @param connectionId 작업에 고정된 연결
     * @param input JSON 응답 계약과 문서 문맥
     * @param imageDataList 분석용 축소 이미지. 공통 설계에서만 허용한다.
     * @param planning 공통 설계 여부
     * @return 서버에서 영역 연결과 구성을 검증할 원본 JSON
     * @throws ApiException 연결, 입력 또는 응답이 유효하지 않으면 생성 실패
     */
    public String generatePortfolio(UUID requesterId, UUID connectionId, String input,
                                    List<String> imageDataList, boolean planning);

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
}
