package com.moon.catchup.service.source;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.common.security.CurrentUser;
import com.moon.catchup.domain.source.SourceType;
import com.moon.catchup.domain.source.UploadAttemptVo;
import com.moon.catchup.repository.source.SourceAttachmentRepository;
import com.moon.catchup.repository.source.SourceRepository;
import com.moon.catchup.storage.source.SourceAttachmentStorage;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

/** PostgreSQL과 같은 영속성 컨텍스트에서 사용자 전환 전후의 자료 접근 범위를 검증한다. */
@SpringBootTest
@Transactional
public class SourceOwnerIntegrationTest {
    @Autowired private JdbcTemplate jdbcTemplate;
    @MockitoBean private SourceAttachmentStorage sourceAttachmentStorage;
    @Autowired private SourceService sourceService;
    @Autowired private SourceRepository sourceRepository;
    @Autowired private SourceAttachmentRepository sourceAttachmentRepository;
    @Autowired private SourceAttachmentService sourceAttachmentService;

    /** 첨부 원본과 완료된 업로드 응답을 다른 사용자의 요청 식별자로 조회하거나 제거하지 못한다. */
    @Test
    public void isolatesSourceAttachmentsAndUploadRetries() {
        UUID owner = this.createUser();
        UUID other = this.createUser();
        long legacyId = this.createSource();
        CurrentUser.runAs(owner, () -> {
            long sourceId = this.createSource();
            UUID requestId = UUID.randomUUID();
            UUID attachmentId = UUID.randomUUID();
            this.sourceAttachmentRepository.createAttempt(requestId, List.of(requestId.toString()));
            this.sourceAttachmentRepository.insert(sourceId, attachmentId, "이미지", "image/png", 1, requestId.toString());
            this.sourceAttachmentRepository.completeAttempt(requestId, sourceId);
            assertThat(this.sourceRepository.findById(legacyId)).isEmpty();
            assertThat(this.sourceRepository.findForUpdate(sourceId).orElseThrow().getOwnerId()).isEqualTo(owner);
            assertThat(this.sourceAttachmentService.list(sourceId)).hasSize(1);
            CurrentUser.runAs(other, () -> {
                this.sourceAttachmentRepository.createAttempt(requestId, List.of("second"));
                assertThat(this.sourceAttachmentRepository.lockAttempt(requestId, false)).isEmpty();
                assertThat(this.sourceRepository.findForUpdate(sourceId)).isEmpty();
                assertThat(this.sourceRepository.countByType(SourceType.OTHER_TEXT)).isZero();
                assertThat(this.sourceRepository.findByType(SourceType.OTHER_TEXT, PageRequest.of(0, 1))).isEmpty();
                assertThat(this.sourceAttachmentRepository.find(sourceId, attachmentId)).isEmpty();
                assertThat(this.sourceAttachmentRepository.remove(sourceId, attachmentId)).isEmpty();
                assertThat(this.sourceAttachmentRepository.removeAll(sourceId)).isEmpty();
                this.sourceRepository.delete(sourceId);
                assertMissing(() -> this.sourceAttachmentService.list(sourceId), ErrorCode.SOURCE_NOT_FOUND);
                assertMissing(() -> this.sourceAttachmentService.deliver(sourceId, attachmentId, null),
                        ErrorCode.ATTACHMENT_NOT_FOUND);
            });
            verify(this.sourceAttachmentStorage, never()).read(requestId.toString(), null);
            verify(this.sourceAttachmentStorage, never()).delete(requestId.toString());
            UploadAttemptVo attempt = this.sourceAttachmentRepository.lockAttempt(requestId, false).orElseThrow();
            assertThat(attempt.isCompleted()).isTrue();
            assertThat(attempt.getSourceId()).isEqualTo(sourceId);
            assertThat(attempt.getObjectKeys()).containsExactly(requestId.toString());
            assertThat(this.sourceAttachmentRepository.find(sourceId, attachmentId).orElseThrow().getKey())
                    .isEqualTo(requestId.toString());
        });
    }

    /**
     * 로그인 없이 소유자 전환에 사용할 계정을 저장한다.
     * @return 검증용 계정 식별자
     */
    private UUID createUser() {
        UUID userId = UUID.randomUUID();
        this.jdbcTemplate.update("INSERT INTO catchup_users (user_id, email, password_hash) VALUES (?, ?, ?)",
                userId, userId + "@example.test", "disabled");
        return userId;
    }

    /**
     * 현재 사용자에게 기타 소스를 등록한다.
     * @return 저장된 소스 식별자
     */
    private long createSource() {
        return this.sourceService.register("OTHER_TEXT", "기타", Map.of("content", "본문"));
    }

    /**
     * 타인 자료와 미존재 자료를 구분할 수 없는지 확인한다.
     * @param action 타인 자료를 지정한 호출
     * @param code 대상이 없을 때의 오류 코드
     */
    private static void assertMissing(Runnable action, ErrorCode code) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(ApiException.class,
                exception -> assertThat(exception.getCode()).isEqualTo(code));
    }
}
