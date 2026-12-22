package com.moon.catchup.service.guid;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.domain.guid.CompanyChangeVo;
import com.moon.catchup.domain.source.SourceEntity;
import com.moon.catchup.repository.source.SourceRepository;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 회사 교체와 문항 단위 소재 및 위치별 계획의 관계를 검증한다. */
public class CopyMaterialsTest {
    /** 직접 고른 소재는 남겨도 선택한 문단의 새 계획에는 수락한 사실만 넣는다. */
    @Test
    public void updatesOnlyApprovedPlanAndKeepsManualMaterial() {
        SourceRepository repository = mock(SourceRepository.class);
        List<SourceEntity> sourceList = List.of(1L, 2L, 3L).stream().map(id -> {
            SourceEntity source = mock(SourceEntity.class);
            when(source.getId()).thenReturn(id);
            return source;
        }).toList();
        when(repository.findOwnedSources(Set.of(1L, 2L, 3L, 4L))).thenReturn(sourceList);
        Map<String, Object> original = Map.of("pages", List.of(Map.of("pageNumber", 1,
                "paragraphs", List.of(Map.of("paragraphId", 7), Map.of("paragraphId", 8)),
                "materials", Map.of("companyId", 1, "sourceIds", List.of(2, 3, 4),
                        "recommendedIds", List.of(2), "directInput", "직접 작성"))),
                "writingPlan", Map.of("flow", "기존 회사", "sections", Map.of(
                        "1:p7", Map.of("tone", "간결", "sourceIds", List.of(2)),
                        "1:p8", Map.of("sourceIds", List.of(3), "direction", "보존"))));
        CompanyChangeVo change = CompanyChangeVo.of(Instant.EPOCH, 1L, 5L, List.of("1:p7"), List.of(6L), List.of(2L));
        JsonNode copy = JsonMapper.shared().valueToTree(CopyMaterials.resolve(original, repository, change));
        assertThat(copy.at("/pages/0/materials/sourceIds").toString()).isEqualTo("[3,6]");
        assertThat(copy.at("/pages/0/materials/directInput").asString()).isEqualTo("직접 작성");
        assertThat(copy.at("/writingPlan/sections/1:p7/sourceIds").toString()).isEqualTo("[6]");
        assertThat(copy.at("/writingPlan/sections/1:p7/tone").asString()).isEqualTo("간결");
        assertThat(copy.at("/writingPlan/sections/1:p8/direction").asString()).isEqualTo("보존");
        assertThat(JsonMapper.shared().valueToTree(original).at("/writingPlan/flow").asString()).isEqualTo("기존 회사");
    }

    /** 제외와 수락이 겹치면 사본을 변경하기 전에 거절한다. */
    @Test
    public void rejectsConflictingRecommendations() {
        assertThatThrownBy(() -> CompanyChangeVo.of(Instant.EPOCH, 1L, 2L,
                List.of("1:b1"), List.of(3L), List.of(3L))).isInstanceOf(ApiException.class);
    }
}
