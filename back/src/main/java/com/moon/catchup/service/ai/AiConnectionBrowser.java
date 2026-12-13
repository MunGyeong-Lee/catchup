package com.moon.catchup.service.ai;

import java.io.IOException;
import java.net.URI;
import java.util.concurrent.TimeUnit;
import org.springframework.stereotype.Component;

/** 로그인 URI를 로컬 운영체제의 기본 브라우저에서 연다. */
@Component
public class AiConnectionBrowser {
    /**
     * 로컬 기본 브라우저에 인가 URI를 전달한다.
     *
     * @param authorizationUri 제공자의 인가 URI
     * @throws IllegalStateException 브라우저 실행기가 시작에 실패한 경우
     */
    public void open(URI authorizationUri) {
        String browserCommand = "Mac OS X".equals(System.getProperty("os.name")) ? "/usr/bin/open" : "xdg-open";
        try {
            Process browser = new ProcessBuilder(browserCommand, authorizationUri.toString())
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start();
            if (browser.waitFor(2, TimeUnit.SECONDS) && browser.exitValue() != 0) {
                throw new IllegalStateException("The ChatGPT sign-in browser could not open.");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("The ChatGPT sign-in browser was interrupted.");
        } catch (IOException e) {
            throw new IllegalStateException("The ChatGPT sign-in browser could not open.");
        }
    }
}
