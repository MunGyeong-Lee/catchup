package com.moon.catchup.controller.auth;

import com.moon.catchup.common.http.ResponseVo;
import com.moon.catchup.controller.auth.dto.CredentialsRequest;
import com.moon.catchup.controller.auth.dto.SignupRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/** 가입과 세션 쿠키 발급, 폐기의 HTTP 계약을 설명한다. */
@Tag(name = "Catchup 로그인", description = "변경 요청은 같은 로컬 Origin과 X-Catchup-Request 값 1이 필요합니다.")
@ApiResponse(responseCode = "403", description = "허용되지 않은 출처 또는 변경 요청 헤더 누락")
@ApiResponse(responseCode = "400", description = "입력 형식 오류")
public interface AuthDocs {
    /**
     * 신규 계정을 등록한다.
     * @param req 이메일과 비밀번호
     * @return 등록된 계정
     */
    @Operation(summary = "회원가입", description = "선택한 이름을 포함해 계정만 등록한다. 로그인과 기존 자료 이관은 별도 절차다.")
    @ApiResponse(responseCode = "201", description = "등록한 계정")
    @ApiResponse(responseCode = "409", description = "이메일 중복")
    public ResponseVo signup(SignupRequest req);

    /**
     * 한 시간 세션을 연다.
     * @param req 이메일과 비밀번호
     * @param request HTTPS 여부 확인
     * @param response 쿠키를 전달할 응답
     * @return 로그인 계정과 만료 시각
     */
    @Operation(summary = "로그인", description = "HttpOnly SameSite=Strict 쿠키로 JWT를 발급한다. 만료 후 다시 로그인한다.")
    @ApiResponse(responseCode = "200", description = "로그인 계정과 만료 시각")
    @ApiResponse(responseCode = "401", description = "이메일 또는 비밀번호 불일치")
    public ResponseVo login(CredentialsRequest req, HttpServletRequest request, HttpServletResponse response);

    /** @return 로그인한 사용자와 만료 시각 */
    @Operation(summary = "현재 로그인 확인")
    @ApiResponse(responseCode = "200", description = "로그인 계정과 만료 시각")
    @ApiResponse(responseCode = "401", description = "로그인 필요")
    public ResponseVo me();

    /**
     * 현재 세션을 폐기한다.
     * @param request HTTPS 여부 확인
     * @param response 쿠키를 삭제할 응답
     * @return 데이터 없는 응답
     */
    @Operation(summary = "로그아웃", description = "현재 JWT를 서버에서 폐기하고 브라우저 쿠키를 지운다.")
    @ApiResponse(responseCode = "200", description = "폐기 완료")
    @ApiResponse(responseCode = "401", description = "로그인 필요")
    public ResponseVo logout(HttpServletRequest request, HttpServletResponse response);
}
