package com.moon.catchup.controller.auth;

import com.moon.catchup.common.http.ResponseVo;
import com.moon.catchup.common.security.CurrentUser;
import com.moon.catchup.controller.auth.dto.AccountMergeRequest;
import com.moon.catchup.service.auth.AccountMergeService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 로그인한 계정에 대한 통합 확인과 취소를 처리한다. */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/auth/merge")
public class AccountMergeController implements AccountMergeDocs {
    private final AccountMergeService accountMergeService;

    /** 계정 통합 확인 */
    @Override
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseVo confirm(@Valid @RequestBody AccountMergeRequest req) {
        this.accountMergeService.confirm(CurrentUser.session(), req.getMergeToken(), req.getPassword());
        return ResponseVo.buildResponse();
    }

    /** 계정 통합 취소 */
    @Override
    @DeleteMapping
    public ResponseVo cancel() {
        this.accountMergeService.cancel(CurrentUser.session());
        return ResponseVo.buildResponse();
    }
}
