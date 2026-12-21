package com.moon.catchup.service.auth;

import java.io.IOException;
import java.util.UUID;

import com.moon.catchup.repository.ai.AiConnectionCredentialRepository;
import com.moon.catchup.repository.auth.WithdrawalRepository;
import com.moon.catchup.storage.source.SourceAttachmentStorage;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** 커밋된 탈퇴의 외부 자료만 삭제하고 실패한 항목은 다음 실행까지 보존한다. */
@Component
@RequiredArgsConstructor
@Slf4j
public class WithdrawalCleanup {
    private final WithdrawalRepository withdrawalRepository;
    private final AiConnectionCredentialRepository credentialRepository;
    private final SourceAttachmentStorage attachmentStorage;

    /** 1분 간격으로 미완료 작업을 재시도한다. 계정별 실패는 다음 계정에 영향을 주지 않는다. */
    @Scheduled(fixedDelay = 60000, initialDelay = 60000)
    public void retry() {
        this.withdrawalRepository.pending().forEach(this::clean);
    }

    /**
     * 삭제 확정된 경로만 처리하고 다른 계정이 참조하는 첨부는 유지한다.
     * @param owner 탈퇴 계정
     * @return 외부 자료 정리를 마쳤는지 여부
     */
    public synchronized boolean clean(UUID owner) {
        boolean complete = true;
        try {
            for (String target : this.withdrawalRepository.targets(owner)) {
                try {
                    if ("ai".equals(target)) {
                        this.credentialRepository.deleteCredentials(owner);
                    } else if (target.matches("guid-images/[1-9][0-9]*/[0-9a-f-]{36}[.]png")) {
                        this.attachmentStorage.delete(target);
                    } else if (!UUID.fromString(target).toString().equals(target)) {
                        throw new IllegalArgumentException();
                    } else if (!this.withdrawalRepository.referenced(target)) {
                        this.attachmentStorage.delete(target);
                    }
                    this.withdrawalRepository.finish(owner, target);
                } catch (IOException | RuntimeException failure) {
                    complete = false;
                    log.warn("Withdrawal cleanup deferred cause={}", failure.getClass().getSimpleName());
                }
            }
        } catch (RuntimeException failure) {
            log.warn("Withdrawal queue unavailable cause={}", failure.getClass().getSimpleName());
            return false;
        }
        return complete;
    }
}
