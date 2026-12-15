package com.moon.catchup.domain.guid;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import com.moon.catchup.common.http.ApiException;
import org.junit.jupiter.api.Test;

/** 표의 불변성, 직사각형 조건과 크기 경계를 검증한다. */
public class GuidTableVoTest {
    @Test
    public void copiesCellsAndPreservesBlankText() {
        List<String> cellList = new ArrayList<>(List.of("", "  "));
        GuidTableVo table = GuidTableVo.of(1, 2, List.of("가", "나"), List.of(cellList));
        cellList.clear();
        assertThat(table.getRows().getFirst()).containsExactly("", "  ");
        assertThat(GuidTableVo.restoreList(Map.of())).isEmpty();
        assertThat(GuidTableVo.restoreList(Map.of("tables", List.of(table.toStoredFields()))).getFirst()
                .getHeader()).containsExactly("가", "나");
    }

    @Test
    public void validatesDimensionsAndCharacterLimits() {
        List<String> wide = Collections.nCopies(30, "");
        assertThat(GuidTableVo.of(1, 1, wide, Collections.nCopies(1000, wide)).getRows()).hasSize(1000);
        this.reject(List.of(), Collections.nCopies(1001, wide));
        this.reject(List.of(), List.of(Collections.nCopies(31, "")));
        this.reject(List.of(), List.of());
        this.reject(List.of(), List.of(List.of()));
        this.reject(List.of("가"), List.of(wide));
        this.reject(List.of(), List.of(wide, List.of("가")));
        this.reject(List.of(), Collections.singletonList(null));
        this.reject(List.of(), List.of(Collections.singletonList(null)));
        this.reject(List.of(), List.of(List.of("가".repeat(10001))));
        List<List<String>> full = Collections.nCopies(100, List.of("가".repeat(10000)));
        assertThat(GuidTableVo.of(1, 1, List.of(), full).getRows()).hasSize(100);
        this.reject(List.of("나"), full);
    }

    private void reject(List<String> header, List<List<String>> rows) {
        assertThatThrownBy(() -> GuidTableVo.of(1, 1, header, rows)).isInstanceOf(ApiException.class);
    }
}
