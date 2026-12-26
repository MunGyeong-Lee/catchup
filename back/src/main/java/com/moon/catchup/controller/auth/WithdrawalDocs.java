package com.moon.catchup.controller.auth;

import com.moon.catchup.common.http.ResponseVo;
import com.moon.catchup.controller.auth.dto.WithdrawalPasswordRequest;
import com.moon.catchup.controller.auth.dto.WithdrawalRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/** 회원 탈퇴의 두 단계를 문서화한다. */
@Tag(name = "회원 탈퇴")
@ApiResponse(responseCode = "400", description = "필수값 누락 또는 잘못된 요청")
@ApiResponse(responseCode = "401", description = "로그인 필요")
@ApiResponse(responseCode = "403", description = "본인 확인 실패, 만료 또는 세션 불일치")
public interface WithdrawalDocs {
    /** @return 비밀번호 확인 후 발급한 탈퇴 확인값 */
    @Operation(summary = "탈퇴 비밀번호 확인", description = "비밀번호 회원 전용. response.token은 현재 세션에서 5분간 유효합니다.")
    @ApiResponse(responseCode = "200", description = "기존 확인값을 대체하는 일회성 UUID")
    public ResponseVo password(WithdrawalPasswordRequest req);

    /** @return 세션 쿠키 삭제와 데이터 없는 성공 응답 */
    @Operation(summary = "회원 탈퇴 최종 확인", description = """
            token과 DELETE 동의로 계정·전체 세션·연동·소스·첨부·템플릿·가이드·버전·참고자료·생성 이력을 영구 삭제합니다.
            문서와 소스 연결도 삭제하며 문서 이미지는 삭제 예약 후 문서 정리기가 처리합니다. S3 파일과 로컬 AI 인증도 정리하며 외부 제공자 계정은 유지합니다.""")
    @ApiResponse(responseCode = "200", description = "삭제 완료")
    @ApiResponse(responseCode = "202", description = "계정 삭제 완료, 외부 파일 정리 재시도 예정")
    @ApiResponse(responseCode = "409", description = "요청, 업로드, AI 연결 또는 생성 진행 중. 종료 후 재시도")
    public ResponseVo confirm(WithdrawalRequest req, HttpServletRequest request, HttpServletResponse response);
}
