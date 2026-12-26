package com.moon.catchup.controller.auth;

import com.moon.catchup.common.http.ResponseVo;
import com.moon.catchup.controller.auth.dto.SocialCallbackRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/** 카카오, Google, 네이버 로그인과 명시적 계정 연동 API를 설명한다. */
@Tag(name = "소셜 로그인", description = "provider는 kakao, google, naver 중 하나입니다. 계정은 제공자별 고유 ID로 구분합니다.")
@ApiResponse(responseCode = "400", description = "지원하지 않는 제공자, 잘못된 요청 또는 만료·취소된 인증")
public interface SocialAuthDocs {
    /** @return 제공자별 앱 설정 및 본인 연결 여부와 비밀번호 사용 가능 여부 */
    @Operation(summary = "소셜 로그인 수단 조회", description = "비로그인 상태에서는 연결 정보가 모두 false입니다.")
    public ResponseVo list();

    /**
     * 미로그인 사용자의 인증을 시작한다.
     * @param provider 제공자 코드
     * @param request 같은 출처의 요청
     * @param response 일회용 브라우저 쿠키 응답
     * @return 제공자 인증 주소
     */
    @Operation(summary = "소셜 로그인 시작", description = "반환된 authorization_url로 이동한 후 5분 안에 완료합니다.")
    @ApiResponse(responseCode = "503", description = "제공자 앱 키 미설정")
    public ResponseVo login(String provider, HttpServletRequest request, HttpServletResponse response);

    /**
     * 로그인한 계정에 새 로그인 수단을 추가한다.
     * @param provider 제공자 코드
     * @param request 현재 계정의 요청
     * @param response 일회용 브라우저 쿠키 응답
     * @return 제공자 인증 주소
     */
    @Operation(summary = "계정 연동 시작", description = "완료 시에도 현재 로그인 세션을 유지해야 합니다.")
    @ApiResponse(responseCode = "503", description = "제공자 앱 키 미설정")
    public ResponseVo link(String provider, HttpServletRequest request, HttpServletResponse response);

    /** @return 소셜 전용 회원이 연결한 동일 계정의 재인증 주소 */
    @Operation(summary = "탈퇴 소셜 재인증 시작", description = "기존 연동과 현재 세션에 고정된 5분짜리 인증 요청입니다.")
    @ApiResponse(responseCode = "403", description = "비밀번호 회원 또는 미연동 제공자")
    public ResponseVo withdrawal(String provider, HttpServletRequest request, HttpServletResponse response);

    /**
     * 브라우저와 인증 시도를 확인하고 로그인 또는 연동을 마친다.
     * @param provider 시작한 제공자 코드
     * @param req 일회용 인증 결과
     * @param browserId 서버가 발급한 브라우저 쿠키
     * @param request 시작할 때와 동일한 로컬 출처
     * @param response 로그인에 성공한 경우 새 JWT 쿠키를 포함하는 응답
     * @return 계정과 세션 만료 시각
     */
    @Operation(summary = "소셜 인증 완료", description = "기존 소셜 전용 계정을 일반 회원에 연결하려면 merge_token, provider, current, incoming, expires_at을 반환하고 별도 동의 전에는 통합하지 않습니다. "
            + "current와 incoming은 각각 sources, templates, documents 건수만 포함합니다. 탈퇴 재인증은 로그인·연동 없이 5분짜리 response.token만 반환합니다.")
    @ApiResponse(responseCode = "409", description = "기존 계정에서 연동 필요 또는 이미 다른 계정과 연결됨")
    @ApiResponse(responseCode = "403", description = "탈퇴 재인증 계정 불일치")
    @ApiResponse(responseCode = "502", description = "제공자 토큰 교환 또는 사용자 조회 실패")
    public ResponseVo callback(String provider, SocialCallbackRequest req, @Parameter(hidden = true) String browserId,
                               HttpServletRequest request, HttpServletResponse response);

    /**
     * 본인의 로그인 수단 하나를 해제한다.
     * @param provider 연결된 제공자 코드
     * @return 데이터 없는 응답
     */
    @Operation(summary = "소셜 계정 연동 해제", description = "Catchup의 로그인 수단에서만 제거합니다.")
    @ApiResponse(responseCode = "404", description = "해당 제공자 연동 없음")
    @ApiResponse(responseCode = "409", description = "마지막 로그인 수단은 해제할 수 없음")
    public ResponseVo unlink(String provider);
}
