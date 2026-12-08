package com.moon.catchup.service.template;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.domain.template.ParagraphTemplatePageVo;
import com.moon.catchup.domain.template.ParagraphTemplateStructureVo;
import com.moon.catchup.domain.template.TemplateDocumentType;
import com.moon.catchup.repository.template.TemplateRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** PostgreSQL에서 템플릿 삭제 대상, 롤백과 같은 식별자의 동시 요청을 검증한다. */
@SpringBootTest
public class TemplateDeleteTest {
    private static final int WAIT_SECONDS = 10;

    @Autowired private TemplateService templateService;
    @Autowired private TemplateRepository templateRepository;
    @Autowired private PlatformTransactionManager transactionManager;

    private final List<Long> templateIdList = new ArrayList<>();

    /** 테스트에서 등록한 템플릿만 정리한다. */
    @AfterEach
    public void deleteFixtures() {
        this.templateRepository.deleteAllById(this.templateIdList);
    }

    /** 요청한 식별자의 템플릿만 삭제한다. */
    @Test
    public void deletesOnlyRequestedTemplate() {
        long deletedTemplateId = this.registerTemplate("삭제할 템플릿");
        long keptTemplateId = this.registerTemplate("유지할 템플릿");

        this.templateService.deleteTemplate(deletedTemplateId);

        assertThat(this.templateRepository.existsById(deletedTemplateId)).isFalse();
        assertThat(this.templateService.getTemplate(keptTemplateId).getTitle()).isEqualTo("유지할 템플릿");
    }

    /** 저장된 적 없는 식별자는 404에 해당하는 대상 없음 오류를 반환한다. */
    @Test
    public void rejectsMissingTemplate() {
        this.assertTemplateNotFound(Long.MAX_VALUE);
    }

    /** 한 번 삭제한 식별자로 다시 요청하면 대상 없음 오류를 반환한다. */
    @Test
    public void rejectsRepeatedDeletion() {
        long templateId = this.registerTemplate("다시 삭제할 템플릿");
        this.templateService.deleteTemplate(templateId);

        this.assertTemplateNotFound(templateId);
    }

    /** 삭제를 실행한 트랜잭션이 롤백되면 템플릿을 복원한다. */
    @Test
    public void restoresDeletedTemplateOnRollback() {
        long templateId = this.registerTemplate("롤백할 템플릿");

        new TransactionTemplate(this.transactionManager).executeWithoutResult(transaction -> {
            this.templateService.deleteTemplate(templateId);
            assertThat(this.templateRepository.existsById(templateId)).isFalse();
            transaction.setRollbackOnly();
        });

        assertThat(this.templateService.getTemplate(templateId).getTitle()).isEqualTo("롤백할 템플릿");
    }

    /**
     * 서로 다른 트랜잭션에서 같은 식별자를 동시에 삭제하면 한 요청만 성공한다.
     *
     * @throws InterruptedException 작업 또는 응답 대기가 중단된 경우
     * @throws ExecutionException 요청 실행 중 예외가 발생한 경우
     * @throws TimeoutException 두 삭제 작업이 제한 시간 안에 완료되지 않은 경우
     */
    @Test
    public void allowsOnlyOneConcurrentDeletion() throws InterruptedException, ExecutionException, TimeoutException {
        long templateId = this.registerTemplate("동시에 삭제할 템플릿");
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        Callable<Optional<ErrorCode>> deleteRequest = () -> {
            ready.countDown();
            if (!start.await(WAIT_SECONDS, TimeUnit.SECONDS)) {
                throw new TimeoutException("Both deletion requests must be ready");
            }
            try {
                this.templateService.deleteTemplate(templateId);
                return Optional.empty();
            } catch (ApiException exception) {
                return Optional.of(exception.getCode());
            }
        };

        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<Optional<ErrorCode>> firstResult = executor.submit(deleteRequest);
            Future<Optional<ErrorCode>> secondResult = executor.submit(deleteRequest);
            assertThat(ready.await(WAIT_SECONDS, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            assertThat(List.of(firstResult.get(WAIT_SECONDS, TimeUnit.SECONDS),
                    secondResult.get(WAIT_SECONDS, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(Optional.empty(), Optional.of(ErrorCode.TEMPLATE_NOT_FOUND));
            assertThat(this.templateRepository.existsById(templateId)).isFalse();
        } finally {
            executor.shutdownNow();
        }
    }

    /**
     * 삭제 검증용 템플릿을 등록하고 정리할 식별자로 기록한다.
     *
     * @param title 등록할 템플릿 제목
     * @return 등록한 템플릿 식별자
     */
    private long registerTemplate(String title) {
        ParagraphTemplateStructureVo structure = ParagraphTemplateStructureVo.of(
                List.of(ParagraphTemplatePageVo.of(1, List.of(1))));
        long templateId = this.templateService.createParagraph(TemplateDocumentType.COVER_LETTER, title, structure);
        this.templateIdList.add(templateId);
        return templateId;
    }

    /**
     * 삭제할 템플릿이 없을 때 공통 오류 코드, 상태와 필드 오류를 확인한다.
     *
     * @param templateId 존재하지 않는 템플릿 식별자
     */
    private void assertTemplateNotFound(long templateId) {
        assertThatThrownBy(() -> this.templateService.deleteTemplate(templateId))
                .isInstanceOfSatisfying(ApiException.class, exception -> {
                    assertThat(exception.getCode()).isEqualTo(ErrorCode.TEMPLATE_NOT_FOUND);
                    assertThat(exception.getCode().getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(exception.getFieldErrors()).isEmpty();
                });
    }
}
