package com.moon.catchup.controller.auth;

import com.moon.catchup.common.http.ResponseVo;
import com.moon.catchup.controller.auth.dto.AccountMergeRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;

/** 소셜 본인 확인 뒤에만 가능한 계정 통합 계약을 설명한다. */
@Tag(name = "계정 통합", description = "같은 로그인 세션, Origin과 X-Catchup-Request 값 1이 필요합니다.")
public interface AccountMergeDocs {
    /**
     * 소셜 전용 계정을 현재 일반 계정에 통합한다.
     * @param req 5분 내 발급한 확인값, 현재 비밀번호 및 최종 동의
     * @return 데이터 없는 성공 응답
     */
    @Operation(summary = "계정 통합", description = "신구 문서·템플릿과 연결 소스·이미지·생성 이력·인증한 로그인 수단을 이전합니다. 원본 계정과 세션은 삭제되고 AI 인증은 승계하지 않습니다.")
    @ApiResponse(responseCode = "400", description = "동의나 필수 입력 누락")
    @ApiResponse(responseCode = "403", description = "비밀번호 오류, 만료, 재사용 또는 다른 세션")
    @ApiResponse(responseCode = "409", description = "작업 중이거나 계정, 연동, 자료 수가 변경됨")
    public ResponseVo confirm(AccountMergeRequest req);

    /** @return 현재 세션의 통합 확인값을 폐기한 결과 */
    @Operation(summary = "계정 통합 취소", description = "자료와 계정에 영향을 주지 않습니다.")
    public ResponseVo cancel();
}
