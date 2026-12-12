package com.moon.catchup.controller.guid.dto;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import com.moon.catchup.domain.guid.CoverLetterParagraphVo;
import com.moon.catchup.domain.guid.GuidBlockVo;
import com.moon.catchup.domain.guid.GuidMaterialsVo;
import com.moon.catchup.domain.guid.GuidWritingStyleVo;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** 가이드 작성 정보 응답의 값과 JSON 필드를 검증한다. */
public class GuidWritingDetailsResponseTest {
    private final JsonMapper jsonMapper = JsonMapper.shared();

    /** 블록 응답은 저장된 식별자 순서와 직접 입력값을 보존한다. */
    @Test
    public void mapsBlockWritingDetails() {
        GuidBlockVo block = GuidBlockVo.of(7, GuidMaterialsVo.of(List.of(91L, 42L), "직접 소재"),
                GuidWritingStyleVo.of(32L, "직접 문체"), "예시");

        GuidBlockResponse response = GuidBlockResponse.from(block);

        assertThat(response.getBlockId()).isEqualTo(7);
        assertThat(response.getMaterials().getSourceIdList()).containsExactly(91L, 42L);
        assertThat(response.getMaterials().getDirectInput()).isEqualTo("직접 소재");
        assertThat(response.getWritingStyle().getSourceId()).isEqualTo(32L);
        assertThat(response.getWritingStyle().getDirectInput()).isEqualTo("직접 문체");
        assertThat(response.getExample()).isEqualTo("예시");
        this.assertJson(response, """
                {"block_id":7,"materials":{"source_ids":[91,42],"direct_input":"직접 소재"},
                 "writing_style":{"source_id":32,"direct_input":"직접 문체"},"example":"예시"}
                """);
    }

    /** 미설정 값은 null로, 소재를 선택하지 않은 목록은 빈 배열로 직렬화한다. */
    @Test
    public void serializesUnsetSettings() {
        this.assertJson(GuidBlockResponse.from(GuidBlockVo.of(7, null, null, null)), """
                {"block_id":7,"materials":null,"writing_style":null,"example":null}
                """);
        this.assertJson(GuidMaterialsResponse.from(GuidMaterialsVo.of(List.of(), null)), """
                {"source_ids":[],"direct_input":null}
                """);
        this.assertJson(GuidWritingStyleResponse.from(GuidWritingStyleVo.of(null, "직접 문체")), """
                {"source_id":null,"direct_input":"직접 문체"}
                """);
        this.assertJson(GuidWritingStyleResponse.from(GuidWritingStyleVo.of(32L, null)), """
                {"source_id":32,"direct_input":null}
                """);
    }

    /** 기존 소스 객체에서 복원된 식별자는 동일한 JSON 필드로 전달한다. */
    @Test
    public void serializesRestoredLegacySourceIds() {
        GuidBlockVo block = GuidBlockVo.from(Map.of(
                "blockId", 7,
                "materials", Map.of("sources", List.of(Map.of("sourceId", 9000000001L), Map.of("sourceId", 21))),
                "writingStyle", Map.of("source", Map.of("sourceId", 9000000002L))));

        this.assertJson(GuidBlockResponse.from(block), """
                {"block_id":7,"materials":{"source_ids":[9000000001,21],"direct_input":null},
                 "writing_style":{"source_id":9000000002,"direct_input":null},"example":null}
                """);
    }

    /** 문단 식별자와 빈 지침을 그대로 전달한다. */
    @Test
    public void preservesEmptyParagraphGuidelines() {
        CoverLetterParagraphResponse response = CoverLetterParagraphResponse.from(CoverLetterParagraphVo.of(3, ""));

        assertThat(response.getParagraphId()).isEqualTo(3);
        assertThat(response.getGuidelines()).isEmpty();
        this.assertJson(response, """
                {"paragraph_id":3,"guidelines":""}
                """);
    }

    /**
     * 직렬화된 JSON의 필드와 값을 비교한다.
     *
     * @param response 직렬화할 응답
     * @param expectedJson 기대하는 JSON
     */
    private void assertJson(Object response, String expectedJson) {
        assertThat(this.jsonMapper.readTree(this.jsonMapper.writeValueAsString(response)))
                .isEqualTo(this.jsonMapper.readTree(expectedJson));
    }
}
