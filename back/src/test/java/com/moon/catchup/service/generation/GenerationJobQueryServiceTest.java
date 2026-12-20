package com.moon.catchup.service.generation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.domain.ai.AiInstallationConnectionVo;
import com.moon.catchup.domain.generation.GenerationContextVo;
import com.moon.catchup.domain.generation.GenerationInputVo;
import com.moon.catchup.domain.generation.GenerationJobApplicationStatus;
import com.moon.catchup.domain.generation.GenerationJobEntity;
import com.moon.catchup.domain.generation.GenerationJobFailureReason;
import com.moon.catchup.domain.generation.GenerationJobStatus;
import com.moon.catchup.domain.generation.GenerationJobStatusVo;
import com.moon.catchup.domain.generation.GenerationTargetInputVo;
import com.moon.catchup.domain.generation.GenerationTargetVo;
import com.moon.catchup.domain.guid.GuidType;
import com.moon.catchup.domain.guid.GuidVo;
import com.moon.catchup.repository.ai.AiConnectionCredentialRepository;
import com.moon.catchup.repository.generation.GenerationJobRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

/** 설치 사용자 확인과 실행 상태별 공개 범위를 검증한다. */
public class GenerationJobQueryServiceTest {
    private static final Instant UPDATED_AT = Instant.parse("2026-12-13T10:11:12.123456Z");
    private static final List<GenerationTargetVo> TARGET_LIST = List.of(
            GenerationTargetVo.ofParagraph(1, 7), GenerationTargetVo.ofParagraph(2, 3));

    @Test
    public void rejectsMissingInstallationBeforeReadingJobs() {
        AiConnectionCredentialRepository credentials = mock(AiConnectionCredentialRepository.class);
        GenerationJobRepository jobs = mock(GenerationJobRepository.class);
        GenerationJobQueryService service = new GenerationJobQueryServiceImpl(credentials, jobs);
        assertNotFound(service, UUID.randomUUID());
        verifyNoInteractions(jobs);
    }

    @ParameterizedTest
    @EnumSource(GenerationJobFailureReason.class)
    public void exposesFailureOnlyAfterFailure(GenerationJobFailureReason reason) {
        GenerationJobEntity job = createJob(1L);
        assertNoResult(job, GenerationJobStatus.QUEUED);
        job.markRunning();
        assertNoResult(job, GenerationJobStatus.RUNNING);
        job.markFailed(reason);
        GenerationJobStatusVo status = GenerationJobStatusVo.from(job);
        assertThat(status.getStatus()).isEqualTo(GenerationJobStatus.FAILED);
        assertThat(status.getFailureReason()).isEqualTo(reason);
        assertThat(status.getApplicationStatus()).isNull();
        assertThat(status.getDraftContentList()).isEmpty();
    }

    private static void assertNoResult(GenerationJobEntity job, GenerationJobStatus expected) {
        GenerationJobStatusVo status = GenerationJobStatusVo.from(job);
        assertThat(status.getStatus()).isEqualTo(expected);
        assertThat(status.getTargetList()).containsExactlyElementsOf(TARGET_LIST);
        assertThat(status.getApplicationStatus()).isNull();
        assertThat(status.getDraftContentList()).isEmpty();
        assertThat(status.getFailureReason()).isNull();
    }

    private static void assertNotFound(GenerationJobQueryService service, UUID jobId) {
        assertThatThrownBy(() -> service.getStatus(jobId)).isInstanceOfSatisfying(ApiException.class,
                exception -> assertThat(exception.getCode()).isEqualTo(ErrorCode.GENERATION_JOB_NOT_FOUND));
    }

    private static GenerationJobEntity createJob(long guidId) {
        GuidVo guid = mock(GuidVo.class);
        when(guid.getGuidId()).thenReturn(guidId);
        when(guid.getGuidType()).thenReturn(GuidType.COVER_LETTER);
        when(guid.getTitle()).thenReturn("자기소개서");
        when(guid.getUpdatedAt()).thenReturn(UPDATED_AT);
        List<GenerationTargetInputVo> inputList = TARGET_LIST.stream()
                .map(target -> GenerationTargetInputVo.of(GenerationContextVo.of(target, "문항", 1, null),
                        List.of(), "비공개 소재", null, "", null, "문항 지침", "문단 지침")).toList();
        return new GenerationJobEntity(UUID.randomUUID(), UUID.randomUUID(),
                GenerationInputVo.of(guid, inputList, List.of()));
    }

    /** PostgreSQL에서 복원한 작업의 소유권과 접수 당시 대상 순서를 검증한다. */
    @Nested
    @SpringBootTest
    @Transactional
    public class QueryIntegrationTest {
        @MockitoBean private GenerationJobExecutor generationJobExecutor;
        @MockitoBean private AiConnectionCredentialRepository aiConnectionCredentialRepository;
        @Autowired private GenerationJobRepository generationJobRepository;
        @Autowired private GenerationJobQueryService generationJobQueryService;
        @Autowired private EntityManager entityManager;

        /**
         * 외래 키가 가리킬 가이드를 테스트 트랜잭션에만 등록한다.
         * @return 발급된 가이드 식별자
         */
        private long insertGuide() {
            return ((Number) this.entityManager.createNativeQuery("""
                    INSERT INTO guids(guid_type, title, status, content)
                    VALUES ('COVER_LETTER', '자기소개서', 'DRAFT', '{}') RETURNING guid_id
                    """, Long.class).getSingleResult()).longValue();
        }

        @ParameterizedTest
        @EnumSource(GenerationJobApplicationStatus.class)
        public void preservesOwnerAccessAfterSwitchAndDisconnect(GenerationJobApplicationStatus applicationStatus) {
            GenerationJobEntity job = createJob(this.insertGuide());
            job.markRunning();
            job.markSucceeded(applicationStatus, List.of("첫 초안", "둘째 초안"));
            UUID jobId = this.generationJobRepository.saveAndFlush(job).getJobId();
            this.entityManager.clear();
            this.selectInstallation(job.getRequesterId(), UUID.randomUUID());
            GenerationJobStatusVo status = this.generationJobQueryService.getStatus(jobId);
            assertThat(status.getJobId()).isEqualTo(jobId);
            assertThat(status.getDocumentId()).isEqualTo(job.getGuidId());
            assertThat(status.getRequestedDocumentUpdatedAt()).isEqualTo(UPDATED_AT);
            assertThat(status.getTargetList()).containsExactlyElementsOf(TARGET_LIST);
            assertThat(status.getStatus()).isEqualTo(GenerationJobStatus.SUCCEEDED);
            assertThat(status.getApplicationStatus()).isEqualTo(applicationStatus);
            assertThat(status.getDraftContentList()).containsExactly("첫 초안", "둘째 초안");
            assertThat(status.getFailureReason()).isNull();

            this.selectInstallation(job.getRequesterId(), null);
            assertThat(this.generationJobQueryService.getStatus(jobId)).usingRecursiveComparison().isEqualTo(status);
        }

        @Test
        public void hidesForeignJobEvenWithMatchingConnection() {
            GenerationJobEntity job = this.generationJobRepository.saveAndFlush(createJob(this.insertGuide()));
            this.entityManager.clear();
            this.selectInstallation(UUID.randomUUID(), job.getConnectionId());
            assertNotFound(this.generationJobQueryService, job.getJobId());
            assertNotFound(this.generationJobQueryService, UUID.randomUUID());
        }

        private void selectInstallation(UUID localUserId, UUID connectionId) {
            when(this.aiConnectionCredentialRepository.loadInstallation())
                    .thenReturn(Optional.of(AiInstallationConnectionVo.of(localUserId, connectionId)));
        }
    }
}
