package com.moon.catchup.controller.preference;

import com.moon.catchup.common.http.ResponseVo;
import com.moon.catchup.controller.preference.dto.WritingPreferenceRequest;
import com.moon.catchup.controller.preference.dto.WritingPreferenceResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import lombok.Getter;

/** 계정별 기본 작성 설정 계약을 정의한다. */
public interface WritingPreferenceDocs {
    /** 내 설정 조회
     * @return 사용 가능한 설정과 버전
     */
    @Operation(summary = "개인 작성 설정 조회", description = "삭제되거나 유형이 바뀐 연결은 제외한다.")
    @ApiResponse(responseCode = "200", description = "response에 개인 설정", content = @Content(
            schema = @Schema(implementation = WritingPreferenceEnvelope.class)))
    @ApiResponse(responseCode = "401", description = "로그인 필요")
    public ResponseVo get();

    /** 내 설정 교체
     * @param req 조회 버전과 새 설정
     * @return 저장한 설정과 새 버전
     */
    @Operation(summary = "개인 작성 설정 교체", description = "revision만 보내면 초기화한다. 기존 문서와 버전은 유지한다.")
    @ApiResponse(responseCode = "200", description = "response에 새 설정과 버전",
            content = @Content(schema = @Schema(implementation = WritingPreferenceEnvelope.class)))
    @ApiResponse(responseCode = "400", description = "입력, 소유권 또는 유형 오류")
    @ApiResponse(responseCode = "401", description = "로그인 필요")
    @ApiResponse(responseCode = "409", description = "설정 변경 후 재조회 필요")
    public ResponseVo update(WritingPreferenceRequest req);

    /** 공통 응답의 개인 설정 본문을 설명한다. */
    @Getter
    public static final class WritingPreferenceEnvelope {
        private WritingPreferenceResponse response;
    }
}
