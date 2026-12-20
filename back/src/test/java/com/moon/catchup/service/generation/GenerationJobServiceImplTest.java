package com.moon.catchup.service.generation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.UUID;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.controller.generation.dto.GenerationJobRequest;
import com.moon.catchup.domain.ai.AiInstallationConnectionVo;
import com.moon.catchup.domain.generation.GenerationInputVo;
import com.moon.catchup.domain.generation.GenerationTargetVo;
import com.moon.catchup.repository.guid.GuidRepository;
import com.moon.catchup.service.ai.AiAccountConnectionService;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import tools.jackson.databind.json.JsonMapper;

/** 설치 연결의 고정 시점과 작업 저장 오류의 분류를 검증한다. */
public class GenerationJobServiceImplTest {
    private static final JsonMapper JSON_MAPPER = JsonMapper.shared();
    private final GenerationJobRequest allRequest = JSON_MAPPER.readValue("""
            {"scope":"ALL"}
            """, GenerationJobRequest.class);
    private final AiAccountConnectionService aiAccountConnectionService = mock(AiAccountConnectionService.class);
    private final GenerationInputService generationInputService = mock(GenerationInputService.class);
    private final GenerationJobStorageService generationJobStorageService = mock(GenerationJobStorageService.class);
    private final GenerationJobService generationJobService = new GenerationJobServiceImpl(
            this.aiAccountConnectionService, this.generationInputService, this.generationJobStorageService, mock(GuidRepository.class));
    private final UUID requesterId = UUID.randomUUID();
    private final UUID connectionId = UUID.randomUUID();

    /** 입력 구성 중 설치 연결이 바뀌어도 접수 시 확인한 연결을 유지한다. */
    @Test
    public void pinsConnectionBeforeReadingInput() {
        GenerationJobRequest request = JSON_MAPPER.readValue("""
                {"scope":"SELECTED","targets":[{"page_number":1,"block_id":2}]}
                """, GenerationJobRequest.class);
        List<GenerationTargetVo> targetList = List.of(GenerationTargetVo.ofBlock(1, 2));
        GenerationInputVo input = mock(GenerationInputVo.class);
        UUID jobId = UUID.randomUUID();
        when(this.aiAccountConnectionService.getGenerationConnection())
                .thenReturn(AiInstallationConnectionVo.of(this.requesterId, this.connectionId))
                .thenReturn(AiInstallationConnectionVo.of(this.requesterId, UUID.randomUUID()));
        when(this.generationInputService.createForSelected(1, targetList)).thenReturn(input);
        when(this.generationJobStorageService.create(this.requesterId, this.connectionId, input)).thenReturn(jobId);
        assertThat(this.generationJobService.create(1, request)).isEqualTo(jobId);
    }

    /** 페이지가 다른 같은 번호의 문단을 별개 위치로 전달한다. */
    @Test
    public void mapsSelectedParagraphs() {
        GenerationJobRequest request = JSON_MAPPER.readValue("""
                {"scope":"SELECTED","targets":[{"page_number":2,"paragraph_id":3},{"page_number":1,"paragraph_id":3}]}
                """, GenerationJobRequest.class);
        List<GenerationTargetVo> targetList = List.of(GenerationTargetVo.ofParagraph(2, 3),
                GenerationTargetVo.ofParagraph(1, 3));
        GenerationInputVo input = mock(GenerationInputVo.class);
        UUID jobId = UUID.randomUUID();
        when(this.aiAccountConnectionService.getGenerationConnection())
                .thenReturn(AiInstallationConnectionVo.of(this.requesterId, this.connectionId));
        when(this.generationInputService.createForSelected(1, targetList)).thenReturn(input);
        when(this.generationJobStorageService.create(this.requesterId, this.connectionId, input)).thenReturn(jobId);
        assertThat(this.generationJobService.create(1, request)).isEqualTo(jobId);
    }

    /** 권한 없는 요청은 가이드나 소스의 존재 여부를 확인할 수 없다. */
    @Test
    public void checksAccessBeforeReadingGuide() {
        when(this.aiAccountConnectionService.getGenerationConnection())
                .thenThrow(new ApiException(ErrorCode.AI_GENERATION_PLAN_ACCESS_REQUIRED));
        assertThatThrownBy(() -> this.generationJobService.create(1, this.allRequest))
                .isInstanceOf(ApiException.class).hasMessage("AI_GENERATION_PLAN_ACCESS_REQUIRED");
        verifyNoInteractions(this.generationInputService, this.generationJobStorageService);
    }

    /** 다른 DB 제약 오류를 중복으로 오인하거나 내부 상세를 노출하지 않는다. */
    @Test
    public void distinguishesOtherStorageFailures() {
        GenerationInputVo input = mock(GenerationInputVo.class);
        when(this.aiAccountConnectionService.getGenerationConnection())
                .thenReturn(AiInstallationConnectionVo.of(this.requesterId, this.connectionId));
        when(this.generationInputService.createForAll(1)).thenReturn(input);
        when(this.generationJobStorageService.create(this.requesterId, this.connectionId, input))
                .thenThrow(new DataIntegrityViolationException("sensitive detail"));
        assertThatThrownBy(() -> this.generationJobService.create(1, this.allRequest))
                .isInstanceOf(ApiException.class).hasMessage("INTERNAL_ERROR").hasNoCause();
    }
}
