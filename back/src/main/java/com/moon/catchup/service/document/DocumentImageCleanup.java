package com.moon.catchup.service.document;

import java.util.List;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.repository.document.DocumentAssetRepository;
import com.moon.catchup.storage.source.S3AttachmentSettings;
import com.moon.catchup.storage.source.SourceAttachmentStorage;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** 현재 스키마와 S3 경로에서 직접 예약한 문서 이미지만 정리한다.
 * <p>업로드 전에 별도 트랜잭션으로 예약하고 문서 트랜잭션에서 예약 행을 삭제한다.
 * 저장 확정 전에는 정리기가 잠긴 행을 건너뛰고, 롤백이나 프로세스 종료 시에는 예약이 다시 보인다.
 */
@Service
@ConditionalOnProperty(name = "catchup.documents.enabled", havingValue = "true")
@Slf4j
public class DocumentImageCleanup {
    private final SourceAttachmentStorage sourceAttachmentStorage;
    private final DocumentAssetRepository documentAssetRepository;
    private final S3AttachmentSettings settings;
    private final TransactionTemplate independentTransaction;

    /** 예약 확정과 재시도에 문서 저장과 독립된 트랜잭션을 사용한다.
     * @param sourceAttachmentStorage 이미지 저장소
     * @param documentAssetRepository 메타데이터 및 정리 예약 저장소
     * @param settings 현재 S3 환경
     * @param transactionManager 문서와 같은 DB의 트랜잭션 관리자
     */
    public DocumentImageCleanup(SourceAttachmentStorage sourceAttachmentStorage,
                                DocumentAssetRepository documentAssetRepository, S3AttachmentSettings settings,
                                PlatformTransactionManager transactionManager) {
        this.sourceAttachmentStorage = sourceAttachmentStorage;
        this.documentAssetRepository = documentAssetRepository;
        this.settings = settings;
        this.independentTransaction = new TransactionTemplate(transactionManager);
        this.independentTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** 문서 트랜잭션에서 예약을 선점한 경우에만 PUT을 허용한다.
     * @param key 새 이미지 전용 키
     * @throws ApiException 정리 작업이 먼저 예약을 가져간 경우
     */
    public void reserveUpload(String key) {
        this.independentTransaction.executeWithoutResult(status -> this.enqueueDelete(key));
        if (!this.claim(key)) throw new ApiException(ErrorCode.ATTACHMENT_STORAGE_UNAVAILABLE);
    }

    /** 삭제 의도를 호출 트랜잭션에 기록한다.
     * @param key 삭제할 문서 전용 키
     */
    public void enqueueDelete(String key) {
        this.documentAssetRepository.enqueueCleanup(key, this.settings.getBucket(), this.settings.getPrefix());
    }

    private boolean claim(String key) {
        return this.documentAssetRepository.claimCleanup(key, this.settings.getBucket(), this.settings.getPrefix()) == 1;
    }

    /** 문서 API 기동 직후와 이후 1분마다 현재 환경의 미처리 예약만 조회한다.
     * <p>조회와 삭제 실패는 다음 실행에서 재시도한다. S3 전체 목록은 읽지 않는다.
     */
    @Scheduled(initialDelay = 0, fixedDelay = 60000)
    public void reconcile() {
        try {
            List<String> keyList = this.documentAssetRepository.findCleanupKeys(
                    this.settings.getBucket(), this.settings.getPrefix());
            keyList.forEach(this::retry);
        } catch (RuntimeException exception) {
            log.warn("Document image cleanup will retry stage=lookup errorType={}", exception.getClass().getSimpleName());
        }
    }

    /** 활성 참조와 진행 중인 업로드를 제외하고 삭제 실패 시 예약을 복원한다.
     * @param key 재시도 대상 키
     */
    public void retry(String key) {
        try {
            this.independentTransaction.executeWithoutResult(status -> {
                if (this.claim(key)) this.sourceAttachmentStorage.delete(key);
            });
        } catch (RuntimeException exception) {
            log.warn("Document image cleanup will retry stage=delete errorType={}", exception.getClass().getSimpleName());
        }
    }
}
