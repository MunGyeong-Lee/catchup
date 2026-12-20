package com.moon.catchup.service.export;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.domain.export.BlockCapacityVo;
import org.junit.jupiter.api.Test;

/** 글자 수 권장치와 실제 출력 경계, 고정 콘텐츠의 영향을 확인한다. */
public class BlockCapacityServiceTest {
    /** 한글 기준 권장량을 넘겨도 폭이 좁은 글자는 들어갈 수 있고 개행은 반대로 넘칠 수 있다. */
    @Test
    public void distinguishesActualOverflowFromRecommendation() {
        Map<String, Object> block = new HashMap<>(Map.of("width", 140, "height", 30));
        int recommended = BlockCapacityService.measure(block, Map.of()).getRecommended();
        assertThat(recommended).isPositive();
        block.put("content", List.of(Map.of("id", "a", "type", "TEXT", "text", "i".repeat(recommended + 1))));
        BlockCapacityVo narrow = BlockCapacityService.measure(block, Map.of());
        assertThat(narrow.getCurrent()).isGreaterThan(narrow.getRecommended());
        assertThat(narrow.getOverflowLines()).isZero();
        block.put("content", List.of(Map.of("id", "a", "type", "TEXT", "text", "가\n".repeat(10))));
        BlockCapacityVo forced = BlockCapacityService.measure(block, Map.of());
        assertThat(forced.getCurrent()).isEqualTo(20).isLessThan(recommended);
        assertThat(forced.getOverflowLines()).isEqualTo(7);
    }

    /** 고정 영역과 내부 여백은 권장량을 줄이고 지정한 영역 비율은 상대적 가중치로 작동한다. */
    @Test
    public void reservesFixedContentAndDistributesRemainingSpace() {
        Map<String, Object> block = new HashMap<>(Map.of("width", 140, "height", 120, "areas",
                List.of(Map.of("id", "a", "name", "성과", "ratio", 2), Map.of("id", "b", "name", "해결"))));
        int original = BlockCapacityService.measure(block, Map.of()).getRecommended();
        block.put("content", List.of(Map.of("id", "title", "type", "TEXT", "text", "제목\n고정 문구"),
                Map.of("id", "input", "type", "TEXT", "areaId", "a", "text", "첫 성과")));
        BlockCapacityVo fixed = BlockCapacityService.measure(block, Map.of());
        assertThat(fixed.getCurrent()).isEqualTo(4);
        assertThat(fixed.getRecommended()).isLessThan(original);
        assertThat(fixed.getAreas().getFirst().getRecommended())
                .isBetween(fixed.getAreas().getLast().getRecommended() * 2,
                        fixed.getAreas().getLast().getRecommended() * 2 + 1);
        block.put("style", Map.of("padding", Map.of("top", 40)));
        assertThat(BlockCapacityService.measure(block, Map.of()).getRecommended()).isLessThan(fixed.getRecommended());
        block.put("areas", List.of(Map.of("id", "a", "name", "성과", "ratio", 0)));
        assertThatThrownBy(() -> BlockCapacityService.measure(block, Map.of())).isInstanceOf(ApiException.class);
    }
}
