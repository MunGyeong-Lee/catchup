package com.moon.catchup.domain.guid;

import java.util.List;
import java.util.Map;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import lombok.Getter;

/** 저장한 표 값과 가이드 내 위치를 보관한다. */
@Getter
public final class GuidTableVo {
    private final Integer pageNumber;
    private final Integer blockId;
    private final List<String> header;
    private final List<List<String>> rows;

    /**
     * 검증한 값을 초기화한다.
     *
     * @param pageNumber 페이지 번호
     * @param blockId 블록 식별자
     * @param header 머리글 셀 목록. 없으면 빈 배열
     * @param rows 행별 셀 목록. 1~1000행, 1~30열, 머리글과 같은 열 수, 셀당 1만 자, 표 전체 100만 자 이하
     */
    private GuidTableVo(Integer pageNumber, Integer blockId, List<String> header, List<List<String>> rows) {
        this.pageNumber = pageNumber;
        this.blockId = blockId;
        this.header = header;
        this.rows = rows;
    }

    /**
     * 위치와 내용을 검증하고 불변 값으로 만든다.
     *
     * @param pageNumber 페이지 번호
     * @param blockId 블록 식별자
     * @param header 머리글 셀 목록. 없으면 빈 배열
     * @param rows 행별 셀 목록. 1~1000행, 1~30열, 머리글과 같은 열 수, 셀당 1만 자, 표 전체 100만 자 이하
     * @return 검증된 값
     * @throws ApiException 위치 또는 내용이 유효하지 않은 경우
     */
    public static GuidTableVo of(Integer pageNumber, Integer blockId, List<String> header, List<List<String>> rows) {
        if (pageNumber == null || pageNumber < 1 || blockId == null || blockId < 1
                || header == null || rows == null || rows.isEmpty() || rows.size() > 1000 || rows.getFirst() == null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED);
        }
        int columns = rows.getFirst().size();
        if (columns < 1 || columns > 30 || (!header.isEmpty() && header.size() != columns)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED);
        }
        int total = countCharacters(header);
        for (List<String> row : rows) {
            if (row == null || row.size() != columns) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED);
            }
            total += countCharacters(row);
            if (total > 1_000_000) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED);
            }
        }
        return new GuidTableVo(pageNumber, blockId, List.copyOf(header), rows.stream().map(List::copyOf).toList());
    }

    private static int countCharacters(List<String> cells) {
        int total = 0;
        for (String cell : cells) {
            if (cell == null || cell.indexOf(0) >= 0) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED);
            }
            int length = cell.codePointCount(0, cell.length());
            if (length > 10_000) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED);
            }
            total += length;
        }
        return total;
    }

    private static List<String> cells(Object stored) {
        return ((List<?>) stored).stream().map(String.class::cast).toList();
    }

    /**
     * 기존 가이드에서 생략된 목록은 빈 목록으로 복원한다.
     *
     * @param content 가이드 JSONB
     * @return 저장 순서의 목록
     */
    public static List<GuidTableVo> restoreList(Map<?, ?> content) {
        if (!content.containsKey("tables")) {
            return List.of();
        }
        return ((List<?>) content.get("tables")).stream().map(item -> restore((Map<?, ?>) item)).toList();
    }

    private static GuidTableVo restore(Map<?, ?> fields) {
        return of((Integer) fields.get("pageNumber"), (Integer) fields.get("blockId"),
                cells(fields.get("header")), ((List<?>) fields.get("rows")).stream().map(GuidTableVo::cells).toList());
    }

    /**
     * 위치와 내용을 JSONB 필드로 변환한다.
     *
     * @return 저장 필드
     */
    public Map<String, Object> toStoredFields() {
        return Map.of("pageNumber", this.pageNumber,
                "blockId", this.blockId,
                "header", this.header,
                "rows", this.rows);
    }
}
