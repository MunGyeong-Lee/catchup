package com.moon.catchup.service.ai;

/** 사용자가 로컬 설정이나 제공자 화면에서 승인을 취소했음을 나타낸다. */
public final class AiSignInCanceledException extends IllegalStateException {
    /** 제공자 입력을 포함하지 않는 취소 오류를 만든다. */
    public AiSignInCanceledException() {
        super("ChatGPT sign-in was canceled.");
    }
}
