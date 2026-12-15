package com.moon.catchup.service.ai;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.domain.ai.AiAccountConnectionStatus;
import com.moon.catchup.domain.ai.AiAccountIdentityVo;
import com.moon.catchup.domain.ai.AiConnectionManagementVo;
import com.moon.catchup.domain.ai.AiConnectionOperationStatus;
import com.moon.catchup.domain.ai.AiInstallationConnectionVo;
import com.moon.catchup.repository.ai.AiConnectionCredentialRepository;
import com.moon.catchup.repository.ai.AiConnectionCredentialRepository.LockedInstallation;
import jakarta.annotation.PreDestroy;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 서버가 선택한 로컬 설치 사용자와 현재 AI 연결에 관리 작업을 적용한다.
 *
 * <p>설치 잠금을 먼저 획득해 로그인, 재인증, 해제의 동시 실행을 막는다.
 * 새 연결은 검증된 자격을 저장한 뒤에 현재 연결이 된다. 조회는 확정된 파일을
 * 읽으므로 브라우저 로그인이나 원격 폐기를 기다리지 않는다. 진행과 종료 결과는
 * 현재 프로세스에서 공유하며 재시작하면 초기화된다.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class AiConnectionManagementServiceImpl implements AiConnectionManagementService {
    private final AiAccountConnectionService aiAccountConnectionService;
    private final AiConnectionCredentialRepository aiConnectionCredentialRepository;
    private final AiConnectionBrowser aiConnectionBrowser;
    private final OpenAiConnectionSettings openAiConnectionSettings;
    private volatile AiSignInAttempt activeSignIn;

    /**
     * 설치 잠금을 잡고 접수한 브라우저 로그인 작업을 한 번에 하나 실행한다.
     * 진행 중에는 작업을 제출하지 않고 409, 종료로 제출할 수 없으면 503을 반환한다.
     */
    private final ExecutorService signInExecutorService = Executors.newVirtualThreadPerTaskExecutor();
    private final Object installationLockMonitor = new Object();
    private volatile AiConnectionOperationStatus operationStatus = AiConnectionOperationStatus.IDLE;

    /** {@inheritDoc} */
    @Override
    public AiConnectionManagementVo startSignIn() {
        return this.start(false);
    }

    /** {@inheritDoc} */
    @Override
    public AiConnectionManagementVo startReauthentication() {
        return this.start(true);
    }

    private AiConnectionManagementVo start(boolean reauthenticate) {
        LockedInstallation lock = this.lockInstallation();
        boolean submitted = false;
        AiConnectionOperationStatus completionStatus = this.operationStatus;
        try {
            AiInstallationConnectionVo installation = reauthenticate
                    ? this.aiConnectionCredentialRepository.loadInstallation()
                            .orElseThrow(() -> new ApiException(ErrorCode.AI_CONNECTION_NOT_REGISTERED))
                    : lock.getOrCreate();
            if (reauthenticate && installation.getConnectionId() == null) {
                throw new ApiException(ErrorCode.AI_CONNECTION_NOT_REGISTERED);
            }
            AiAccountConnectionStatus connectionStatus = this.getSavedStatus(installation);
            AiSignInAttempt attempt = new AiSignInAttempt(this.openAiConnectionSettings.getCallbackTimeout());
            this.activeSignIn = attempt;
            this.operationStatus = AiConnectionOperationStatus.SIGNING_IN;
            this.signInExecutorService.execute(() -> this.signIn(lock, installation, reauthenticate, attempt));
            submitted = true;
            return AiConnectionManagementVo.signingIn(connectionStatus, attempt.getId(), attempt.getExpiresAt());
        } catch (ApiException e) {
            throw e;
        } catch (RuntimeException e) {
            completionStatus = AiConnectionOperationStatus.FAILED;
            throw unavailable();
        } finally {
            if (!submitted) {
                this.complete(lock, completionStatus);
            }
        }
    }

    private void signIn(LockedInstallation lock, AiInstallationConnectionVo installation, boolean reauthenticate,
            AiSignInAttempt attempt) {
        AiConnectionOperationStatus completionStatus = AiConnectionOperationStatus.FAILED;
        try {
            if (reauthenticate) {
                this.aiAccountConnectionService.signInAgain(installation.getLocalUserId(),
                        installation.getConnectionId(), this.aiConnectionBrowser::open, attempt);
            } else {
                AiAccountIdentityVo identity = this.aiAccountConnectionService.signIn(installation.getLocalUserId(),
                        this.aiConnectionBrowser::open, attempt);
                lock.save(AiInstallationConnectionVo.of(installation.getLocalUserId(), identity.getConnectionId()));
            }
            completionStatus = AiConnectionOperationStatus.SUCCEEDED;
        } catch (AiSignInCanceledException e) {
            completionStatus = AiConnectionOperationStatus.CANCELED;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException e) {
            log.warn("ChatGPT sign-in failed");
        } finally {
            this.complete(lock, completionStatus);
        }
    }

    /** {@inheritDoc} */
    @Override
    public AiConnectionManagementVo cancelSignIn(UUID signInId) {
        AiSignInAttempt attempt = this.activeSignIn;
        if (attempt != null && attempt.getId().equals(signInId)) {
            try {
                attempt.cancel();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw unavailable();
            } catch (IllegalStateException e) {
                throw unavailable();
            }
        }
        return this.getStatus();
    }

    /** {@inheritDoc} */
    @Override
    public AiConnectionManagementVo getStatus() {
        try {
            AiConnectionOperationStatus currentOperationStatus = this.operationStatus;
            AiSignInAttempt attempt = this.activeSignIn;
            AiAccountConnectionStatus connectionStatus = this.aiConnectionCredentialRepository.loadInstallation()
                    .map(this::getSavedStatus).orElse(AiAccountConnectionStatus.NOT_REGISTERED);
            if (attempt != null && !attempt.getCallback().isDone()) {
                return AiConnectionManagementVo.signingIn(connectionStatus, attempt.getId(), attempt.getExpiresAt());
            }
            return AiConnectionManagementVo.of(connectionStatus, currentOperationStatus);
        } catch (RuntimeException e) {
            throw unavailable();
        }
    }

    /** {@inheritDoc} */
    @Override
    public AiConnectionManagementVo disconnect() {
        LockedInstallation lock = this.lockInstallation();
        AiConnectionOperationStatus completionStatus = AiConnectionOperationStatus.FAILED;
        try {
            AiInstallationConnectionVo installation = this.aiConnectionCredentialRepository.loadInstallation().orElse(null);
            if (installation == null || installation.getConnectionId() == null) {
                completionStatus = this.operationStatus;
                return AiConnectionManagementVo.of(AiAccountConnectionStatus.NOT_REGISTERED, completionStatus);
            }
            this.operationStatus = AiConnectionOperationStatus.DISCONNECTING;
            AiAccountConnectionStatus connectionStatus = this.aiAccountConnectionService.disconnect(
                    installation.getLocalUserId(), installation.getConnectionId());
            completionStatus = AiConnectionOperationStatus.SUCCEEDED;
            return AiConnectionManagementVo.of(connectionStatus, completionStatus);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw unavailable();
        } catch (RuntimeException e) {
            throw unavailable();
        } finally {
            this.complete(lock, completionStatus);
        }
    }

    private AiAccountConnectionStatus getSavedStatus(AiInstallationConnectionVo installation) {
        if (installation.getConnectionId() == null) {
            return AiAccountConnectionStatus.NOT_REGISTERED;
        }
        return this.aiAccountConnectionService.getSavedStatus(installation.getLocalUserId(), installation.getConnectionId());
    }

    private LockedInstallation lockInstallation() {
        try {
            synchronized (this.installationLockMonitor) {
                return this.aiConnectionCredentialRepository.tryLockInstallation()
                        .orElseThrow(() -> new ApiException(ErrorCode.AI_CONNECTION_BUSY));
            }
        } catch (ApiException e) {
            throw e;
        } catch (RuntimeException e) {
            throw unavailable();
        }
    }

    private void complete(LockedInstallation lock, AiConnectionOperationStatus status) {
        synchronized (this.installationLockMonitor) {
            try {
                lock.close();
            } catch (RuntimeException e) {
                log.error("ChatGPT installation lock could not be closed");
            } finally {
                this.operationStatus = status;
                AiSignInAttempt attempt = this.activeSignIn;
                this.activeSignIn = null;
                if (attempt != null) {
                    attempt.release();
                }
            }
        }
    }

    private static ApiException unavailable() {
        return new ApiException(ErrorCode.AI_CONNECTION_UNAVAILABLE);
    }

    /** 백엔드 종료 시 대기 중인 OAuth 콜백을 중단한다. */
    @PreDestroy
    protected void stopSignInExecutor() {
        this.signInExecutorService.shutdownNow();
    }
}
